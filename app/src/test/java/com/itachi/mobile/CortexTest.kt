package com.itachi.mobile

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itachi.mobile.core.*
import com.itachi.mobile.cortex.CommandParser
import com.itachi.mobile.cortex.Cortex
import com.itachi.mobile.cortex.ToolRunner
import com.itachi.mobile.data.*
import com.itachi.mobile.guardian.GuardianState
import com.itachi.mobile.memory.MemoryStore
import com.itachi.mobile.nexus.GeminiProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Runs the real database and orchestrator; only the device tools are replaced. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class CortexTest {
    private lateinit var db: ItachiDb
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ran = CopyOnWriteArrayList<Command>()
    private var guard = GuardianState(granted = Capability.entries.toSet(), cloudReady = true)
    private var now = 1_000_000L
    private var tool = ToolRunner { c, _ -> ran += c; StepResult.Verified("됨", "근거") }
    private var proposal = emptyList<Command>()

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ItachiDb::class.java).build() }
    @After fun close() { scope.cancel(); db.close() }

    private fun cortex() = Cortex(scope, db.tasks(), db.messages(), CommandParser(), { c, o -> tool.run(c, o) }, { guard }, { proposal.also { proposal = emptyList() } }, { now })
    private suspend fun until(id: String, want: (TaskEntity) -> Boolean) = withTimeout(5000) { while (true) { db.tasks().get(id)?.takeIf(want)?.let { return@withTimeout it }; delay(10) }; @Suppress("UNREACHABLE_CODE") error("") }
    private suspend fun done(id: String) = until(id) { it.status.terminal }

    @Test fun successPassesThroughVerification() = runBlocking {
        val t = done(cortex().submit("유튜브 열어 줘", Origin.OWNER_TEXT))
        assertEquals(TaskStatus.SUCCEEDED, t.status); assertEquals("근거", t.evidence)
        assertEquals(listOf("PLANNED", "RUNNING", "VERIFYING", "SUCCEEDED"), db.tasks().events(t.id).map { it.status.name })
    }

    @Test fun failedStepStopsThePlan() = runBlocking {
        tool = ToolRunner { c, _ -> ran += c; StepResult.Failed("아니오") }
        assertEquals(TaskStatus.FAILED, done(cortex().submit("설정 열고 아래로 스크롤해 줘", Origin.OWNER_TEXT)).status); assertEquals(1, ran.size)
    }

    @Test fun approvalRunsExactlyOnce() = runBlocking {
        val c = cortex(); val id = c.submit("구독 눌러 줘", Origin.OWNER_VOICE)
        until(id) { it.status == TaskStatus.WAITING_FOR_APPROVAL }; delay(50); assertTrue(ran.isEmpty())
        repeat(5) { c.approve(id) }
        assertEquals(TaskStatus.SUCCEEDED, done(id).status); c.approve(id); delay(100); assertEquals(1, ran.size)
    }

    @Test fun approvalExpiresAndIsRechecked() = runBlocking {
        val c = cortex(); val a = c.submit("구독 눌러 줘", Origin.OWNER_TEXT); until(a) { it.status == TaskStatus.WAITING_FOR_APPROVAL }; delay(50)
        now += Cortex.APPROVAL_TTL + 1; c.approve(a); assertEquals(TaskStatus.BLOCKED, done(a).status)
        val b = c.submit("구독 눌러 줘", Origin.OWNER_TEXT); until(b) { it.status == TaskStatus.WAITING_FOR_APPROVAL }; delay(50)
        guard = guard.copy(emergencyStop = true); c.approve(b); assertEquals(TaskStatus.BLOCKED, done(b).status); assertTrue(ran.isEmpty())
    }

    @Test fun interruptedEffectIsNeverRepeated() = runBlocking {
        db.tasks().insert(TaskEntity("x", "r", "o", Origin.OWNER_TEXT, """[{"tool":"launch_app","name":"a"}]""", status = TaskStatus.RUNNING, createdAt = now))
        db.tasks().claimEffect(EffectEntity("x:0", now))
        val c = cortex(); c.recover()
        assertEquals(TaskStatus.BLOCKED, db.tasks().get("x")!!.status); c.approve("x"); delay(100); assertTrue(ran.isEmpty())
        assertEquals(-1L, db.tasks().claimEffect(EffectEntity("x:0", now)))
    }

    @Test fun pendingApprovalSurvivesRestart() = runBlocking {
        val id = cortex().submit("구독 눌러 줘", Origin.OWNER_TEXT); until(id) { it.status == TaskStatus.WAITING_FOR_APPROVAL }; delay(50)
        val restarted = cortex(); restarted.recover(); assertEquals(TaskStatus.WAITING_FOR_APPROVAL, db.tasks().get(id)!!.status)
        restarted.approve(id); assertEquals(TaskStatus.SUCCEEDED, done(id).status)
    }

    @Test fun cancelStopsARunningTask() = runBlocking {
        tool = ToolRunner { c, _ -> ran += c; delay(60_000); StepResult.Verified("", "") }
        val c = cortex(); val id = c.submit("유튜브 열어 줘", Origin.OWNER_TEXT); until(id) { it.status == TaskStatus.RUNNING }; delay(50); c.cancel(id)
        assertEquals(TaskStatus.CANCELLED, done(id).status)
    }

    @Test fun modelProposalWaitsForTheOwner() = runBlocking {
        proposal = listOf(Command.LaunchApp("유튜브"))
        val c = cortex(); val id = c.submit("볼만한 것 좀 추천해 볼래", Origin.OWNER_TEXT); done(id)
        val next = withTimeout(3000) { db.tasks().observe().first { l -> l.any { it.origin == Origin.MODEL && it.status == TaskStatus.WAITING_FOR_APPROVAL } } }
        assertEquals(2, next.size); assertEquals(listOf<Command>(Command.Ask("볼만한 것 좀 추천해 볼래")), ran.toList())
    }

    @Test fun privacyModeLeavesNothingBehind() = runBlocking {
        guard = guard.copy(privacyMode = true); val c = cortex(); c.submit("유튜브 열어 줘", Origin.OWNER_TEXT)
        withTimeout(3000) { while (c.messages.first().size < 2) delay(10) }
        assertTrue(db.messages().recent(10).isEmpty()); assertTrue(db.tasks().observe().first().isEmpty())
    }

    @Test fun memorySurvivesReopenCorrectionAndBackup() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>(); ctx.deleteDatabase("itachi.db")
        var d = ItachiDb.open(ctx); MemoryStore(d.memories(), d.agenda()).remember("내 차 번호는 1234", MemoryKind.FACT, "t"); d.close()
        d = ItachiDb.open(ctx); var m = MemoryStore(d.memories(), d.agenda())
        val hit = m.search("차 번호").single(); m.correct(hit.id, "내 차 번호는 5678", MemoryKind.FACT); assertEquals("내 차 번호는 5678", m.search("차 번호").single().text)
        d.agenda().insertTodo(TodoEntity(title = "편집", createdAt = 1)); val file = m.export(); withContext(Dispatchers.IO) { d.clearAllTables() }
        assertEquals(2, m.import(file)); assertEquals(0, m.import(file)); assertEquals("내 차 번호는 5678", m.search("차 번호").single().text)
        m.delete(m.search("차 번호").single().id); assertTrue(m.search("차 번호").isEmpty()); d.close()
    }

    @Test fun geminiProtocol() = runBlocking {
        var code = 200; var seenKey: String? = null; var body = ""; var path = ""
        val server = com.sun.net.httpserver.HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                seenKey = x.requestHeaders.getFirst("x-goog-api-key"); path = x.requestURI.toString(); body = x.requestBody.readBytes().decodeToString()
                val out = if (x.requestMethod == "GET") """{"models":[{"name":"models/a","supportedGenerationMethods":["generateContent"]},{"name":"models/b","supportedGenerationMethods":["embedContent"]}]}"""
                else """{"candidates":[{"content":{"parts":[{"text":"{\"reply\":\"네\",\"actions\":[{\"tool\":\"focus\",\"minutes\":10}]}"}]}}]}"""
                x.sendResponseHeaders(code, out.toByteArray().size.toLong()); x.responseBody.use { it.write(out.toByteArray()) }
            }; start()
        }
        var quota = 3
        val g = GeminiProvider({ "KEY" }, { "a" }, { quota-- > 0 }, "http://127.0.0.1:${server.address.port}")
        assertEquals(listOf("a"), g.listModels())
        assertEquals("네", (g.ask("안녕") as StepResult.Verified).reply); assertEquals(listOf<Command>(Command.Focus(10)), g.takeProposal()); assertTrue(g.takeProposal().isEmpty())
        assertEquals("KEY", seenKey); assertFalse(path.contains("KEY")); assertTrue(body.contains("안녕"))
        code = 429; assertTrue((g.ask("x") as StepResult.Failed).reason.contains("한도"))
        server.stop(0); assertTrue((g.ask("x") as StepResult.Failed).reason.contains("네트워크"))
        assertTrue(g.ask("x") is StepResult.Blocked)
    }
}
