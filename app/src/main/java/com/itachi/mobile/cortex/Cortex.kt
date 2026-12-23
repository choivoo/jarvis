package com.itachi.mobile.cortex

import com.itachi.mobile.control.DeviceTools
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Confidence
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.PlanJson
import com.itachi.mobile.core.StepResult
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.core.describe
import com.itachi.mobile.data.EffectEntity
import com.itachi.mobile.data.MessageDao
import com.itachi.mobile.data.MessageEntity
import com.itachi.mobile.data.TaskDao
import com.itachi.mobile.data.TaskEntity
import com.itachi.mobile.guardian.Decision
import com.itachi.mobile.guardian.Guardian
import com.itachi.mobile.guardian.GuardianState
import com.itachi.mobile.guardian.Redactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

fun interface ToolRunner {
    suspend fun run(command: Command, origin: Origin): StepResult
}

enum class Phase { IDLE, THINKING, ADVANCED, EXECUTING, WAITING, DONE, ERROR }
data class Reply(val taskId: String, val text: String, val origin: Origin, val status: TaskStatus)

/** OBSERVE → UNDERSTAND → PLAN → AUTHORIZE → ACT → VERIFY. Owns every task from request to outcome. */
class Cortex(
    private val scope: CoroutineScope,
    private val tasks: TaskDao,
    private val messageDao: MessageDao,
    private val parser: CommandParser,
    private val runner: ToolRunner,
    private val guardian: suspend () -> GuardianState,
    private val proposals: () -> List<Command> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val plans = ListSerializer(Command.serializer())
    private val jobs = ConcurrentHashMap<String, Job>()
    /** Device steps never interleave. Questions to a model may run beside them. */
    private val device = Mutex()
    private val unsaved = MutableStateFlow<List<MessageEntity>>(emptyList())
    private val privateTasks = ConcurrentHashMap.newKeySet<String>()

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase
    private val _replies = MutableSharedFlow<Reply>(extraBufferCapacity = 16)
    val replies: SharedFlow<Reply> = _replies
    /** Saved conversation plus messages from privacy mode, which exist in memory only. */
    val messages = combine(messageDao.observe(), unsaved) { saved, temp -> (saved + temp).sortedBy { it.at } }

    fun plan(t: TaskEntity): List<Command> = runCatching { PlanJson.decodeFromString(plans, t.plan) }.getOrDefault(emptyList())
    fun parse(text: String): List<Command> = parser.parse(text)

    fun submit(text: String, origin: Origin): String {
        val id = UUID.randomUUID().toString()
        launchTask(id) {
            say(true, text, null)
            _phase.value = Phase.THINKING
            begin(id, text, parser.parse(text), origin)
        }
        return id
    }

    private suspend fun begin(id: String, request: String, plan: List<Command>, origin: Origin) {
        val now = clock()
        if (guardian().privacyMode) privateTasks += id
        val deep = plan.any { it is Command.Ask }
        var t = TaskEntity(
            id = id, request = Redactor.clean(request), objective = plan.joinToString(" → ") { Redactor.clean(it.describe()) }, origin = origin,
            plan = PlanJson.encodeToString(plans, plan), createdAt = now,
            // Capture waits for the owner to answer the system dialog.
            timeoutMs = if (plan.any { it is Command.CaptureScreen }) 90_000 else 45_000,
        )
        tasks.insert(t)
        t = move(t, TaskStatus.PLANNED, "${plan.size}단계 계획" + if (deep) " (심층 경로)" else "")
        when (val d = Guardian.evaluate(plan, origin, guardian())) {
            is Decision.Deny -> finish(t, TaskStatus.BLOCKED, d.why)
            is Decision.Missing -> missing(t, d.capability)
            is Decision.NeedsApproval -> {
                move(t.copy(approvalReason = d.why, approvalExpiresAt = now + APPROVAL_TTL), TaskStatus.WAITING_FOR_APPROVAL, d.why)
                _phase.value = Phase.WAITING
                _replies.emit(Reply(id, "승인이 필요합니다. " + t.objective, origin, TaskStatus.WAITING_FOR_APPROVAL))
            }
            Decision.Allow -> execute(t, plan, deep)
        }
    }

    /** Only the approval card calls this. Voice and models have no path to it. */
    fun approve(id: String) = launchTask(id) {
        val t = tasks.get(id) ?: return@launchTask
        if (t.status != TaskStatus.WAITING_FOR_APPROVAL) return@launchTask
        val now = clock()
        if (now > (t.approvalExpiresAt ?: 0)) return@launchTask finish(t, TaskStatus.BLOCKED, "승인 시간이 지났습니다. 다시 요청해 주세요.")
        val plan = plan(t)
        // Permissions and the emergency stop may have changed since the card appeared.
        when (val d = Guardian.evaluate(plan, t.origin, guardian())) {
            is Decision.Deny -> return@launchTask finish(t, TaskStatus.BLOCKED, d.why)
            is Decision.Missing -> return@launchTask missing(t, d.capability)
            else -> Unit
        }
        execute(t.copy(approvedAt = now), plan, false)
    }

    private suspend fun execute(start: TaskEntity, plan: List<Command>, deep: Boolean) {
        var t = start
        val answers = mutableListOf<StepResult.Verified>()
        val work: suspend () -> Unit = work@{
            for (i in t.stepIndex until plan.size) {
                val step = plan[i]
                t = move(t.copy(stepIndex = i), TaskStatus.RUNNING, "${i + 1}/${plan.size} ${step.describe()}")
                _phase.value = if (deep) Phase.ADVANCED else Phase.EXECUTING
                val key = "${t.id}:$i"
                val effect = Guardian.hasEffect(step)
                if (effect && tasks.claimEffect(EffectEntity(key, clock())) == -1L) {
                    return@work finish(t, TaskStatus.BLOCKED, "이 단계는 이미 한 번 시작되어 다시 실행하지 않았습니다. 결과를 직접 확인해 주세요.")
                }
                val r = try {
                    withTimeout(t.timeoutMs * DeviceTools.patience) { runner.run(step, t.origin) }
                } catch (_: TimeoutCancellationException) {
                    StepResult.Failed("${t.timeoutMs / 1000}초 안에 끝나지 않아 중단했습니다.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    StepResult.Failed("예상하지 못한 오류입니다 (${e.javaClass.simpleName}).")
                }
                if (effect) tasks.finishEffect(key, clock())
                val prefix = if (plan.size > 1) "${i + 1}단계 '${step.describe()}': " else ""
                when (r) {
                    is StepResult.Verified -> { t = move(t, TaskStatus.VERIFYING, r.evidence); answers += r }
                    is StepResult.Failed -> return@work finish(t, TaskStatus.FAILED, prefix + r.reason)
                    is StepResult.Blocked -> return@work if (r.needs != null) missing(t, r.needs) else finish(t, TaskStatus.BLOCKED, prefix + r.reason)
                }
            }
            val weakest = if (answers.any { it.confidence == Confidence.INFERRED }) Confidence.INFERRED else Confidence.CONFIRMED
            finish(
                t.copy(evidence = answers.joinToString("\n") { it.evidence }, confidence = weakest),
                TaskStatus.SUCCEEDED, answers.joinToString("\n") { it.reply },
            )
            val next = proposals()
            if (deep && next.isNotEmpty()) UUID.randomUUID().toString().let { id -> launchTask(id) { begin(id, start.request, next, Origin.MODEL) } }
        }
        if (deep) work() else device.withLock { work() }
    }

    fun cancel(id: String) {
        val running = jobs[id]
        if (running != null) running.cancel()
        else scope.launch { tasks.get(id)?.takeIf { !it.status.terminal }?.let { finish(it, TaskStatus.CANCELLED, "취소했습니다.") } }
    }

    fun cancelAll() { jobs.keys.toList().forEach(::cancel) }

    /** After process death, nothing is resumed on its own: the outcome of a started step is unknown. */
    suspend fun recover() {
        tasks.open().filter { !jobs.containsKey(it.id) }.forEach { t ->
            when (t.status) {
                TaskStatus.WAITING_FOR_APPROVAL -> if (clock() > (t.approvalExpiresAt ?: 0)) finish(t, TaskStatus.BLOCKED, "승인 시간이 지났습니다. 다시 요청해 주세요.", quiet = true)
                else -> {
                    val e = tasks.effect("${t.id}:${t.stepIndex}")
                    val why = if (e != null) "실행 도중 앱이 종료되어 ${t.stepIndex + 1}단계의 결과를 알 수 없습니다. 중복을 막기 위해 다시 실행하지 않았습니다."
                    else "시작하기 전에 앱이 종료되었습니다. 필요하면 다시 요청해 주세요."
                    finish(t, TaskStatus.BLOCKED, why, quiet = true)
                }
            }
        }
        _phase.value = if (tasks.open().any { it.status == TaskStatus.WAITING_FOR_APPROVAL }) Phase.WAITING else Phase.IDLE
    }

    fun settle() { if (_phase.value == Phase.DONE || _phase.value == Phase.ERROR) _phase.value = Phase.IDLE }
    suspend fun clearConversation() { messageDao.clear(); unsaved.value = emptyList() }

    private fun launchTask(id: String, block: suspend () -> Unit): Job {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    tasks.get(id)?.takeIf { !it.status.terminal }?.let {
                        val began = tasks.effect("${it.id}:${it.stepIndex}") != null
                        finish(it, TaskStatus.CANCELLED, if (began) "취소했습니다. 이미 시작된 단계는 되돌리지 않습니다." else "취소했습니다.")
                    } ?: run { _phase.value = Phase.IDLE }
                }
                throw e
            }
        }
        // A second approve tap finds the first job here and does nothing.
        val previous = jobs.putIfAbsent(id, job)
        if (previous != null) { job.cancel(); return previous }
        job.invokeOnCompletion { jobs.remove(id, job) }
        job.start()
        return job
    }

    private suspend fun missing(t: TaskEntity, c: Capability) = finish(
        t.copy(neededCapability = c.name), TaskStatus.BLOCKED,
        if (c == Capability.CLOUD) "아직 이 문장은 기기 안에서 처리할 수 없습니다. '도움말'이라고 하면 할 수 있는 일을 보여드립니다. 자유로운 질문은 AI 연결이 필요합니다."
        else "${c.label} 권한이 필요합니다.",
    )

    private suspend fun move(t: TaskEntity, to: TaskStatus, detail: String): TaskEntity {
        check(t.status.canMoveTo(to)) { "${t.status} → $to" }
        return tasks.move(t.copy(status = to, updatedAt = clock()), Redactor.clean(detail))
    }

    private suspend fun finish(t: TaskEntity, status: TaskStatus, text: String, quiet: Boolean = false) = withContext(NonCancellable) {
        val recovery = when (status) {
            TaskStatus.SUCCEEDED -> null
            TaskStatus.BLOCKED -> t.neededCapability?.let { "권한을 켠 뒤 다시 요청하세요." } ?: "안내를 확인한 뒤 다시 요청하세요."
            else -> "현재 화면과 결과를 확인한 뒤 다시 요청하세요."
        }
        move(t.copy(result = Redactor.clean(text).take(400), recovery = recovery), status, Redactor.clean(text).take(200))
        if (privateTasks.remove(t.id)) tasks.delete(t.id)
        if (!quiet) {
            say(false, text, t.id)
            _phase.value = when (status) { TaskStatus.SUCCEEDED -> Phase.DONE; TaskStatus.CANCELLED -> Phase.IDLE; else -> Phase.ERROR }
            _replies.emit(Reply(t.id, text, t.origin, status))
        }
    }

    private suspend fun say(owner: Boolean, text: String, taskId: String?) {
        val m = MessageEntity(fromOwner = owner, text = text, at = clock(), taskId = taskId)
        if (guardian().privacyMode) unsaved.update { (it + m.copy(id = -(it.size + 1L))).takeLast(50) } else messageDao.insert(m)
    }

    companion object { const val APPROVAL_TTL = 10 * 60_000L }
}
