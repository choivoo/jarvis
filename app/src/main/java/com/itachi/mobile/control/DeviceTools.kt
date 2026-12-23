package com.itachi.mobile.control

import android.app.AlarmManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import androidx.core.net.toUri
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Confidence
import com.itachi.mobile.core.NavTarget
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.SettingsPage
import com.itachi.mobile.core.StepResult
import com.itachi.mobile.core.josa
import com.itachi.mobile.core.StepResult.Blocked
import com.itachi.mobile.core.StepResult.Failed
import com.itachi.mobile.core.StepResult.Verified
import com.itachi.mobile.cortex.KoreanTime
import com.itachi.mobile.cortex.ToolRunner
import com.itachi.mobile.data.AgendaDao
import com.itachi.mobile.data.TodoEntity
import com.itachi.mobile.guardian.Guardian
import com.itachi.mobile.guardian.GuardianState
import com.itachi.mobile.memory.MemoryStore
import com.itachi.mobile.memory.TextRank
import com.itachi.mobile.nexus.AiProvider
import com.itachi.mobile.predict.CalendarEvent
import com.itachi.mobile.predict.Reminders
import com.itachi.mobile.predict.conflicts
import com.itachi.mobile.vision.ScreenCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Carries out one step and reports what was observed afterwards. */
class DeviceTools(
    private val context: Context,
    private val apps: AppResolver,
    private val memory: MemoryStore,
    private val agenda: AgendaDao,
    private val reminders: Reminders,
    private val ai: AiProvider,
    private val capture: ScreenCapture,
    private val ownUiVisible: StateFlow<Boolean>,
    private val guardian: suspend () -> GuardianState,
) : ToolRunner {

    override suspend fun run(command: Command, origin: Origin): StepResult = when (command) {
        is Command.LaunchApp -> launchApp(command.name)
        is Command.OpenSettings -> open(settingsIntent(command.page), command.page.label)
        is Command.OpenUrl -> openWeb(command.url, command.url)
        is Command.WebSearch -> openWeb("https://www.google.com/search?q=" + java.net.URLEncoder.encode(command.query, "UTF-8"), "'${command.query}' 검색 결과")
        is Command.Navigate -> navigate(command.target)
        is Command.Scroll -> onScreen(input = false) { s ->
            val area = appear { s.scrollArea(command.down) }
            val before = s.fingerprint()
            when {
                area == null || !s.scroll(area, command.down) -> Failed("이 화면에는 그 방향으로 더 스크롤할 곳이 없습니다.")
                s.changedFrom(before, 2500 * patience) -> Verified(if (command.down) "아래로 내렸습니다." else "위로 올렸습니다.", "스크롤 뒤 화면 내용이 바뀐 것을 확인")
                else -> Failed("스크롤했지만 화면이 바뀌지 않았습니다. 끝에 도달했을 수 있습니다.")
            }
        }
        is Command.Tap -> tap(command.label)
        is Command.TypeText -> onScreen(input = true) { s ->
            when (s.type(command.text)) {
                ScreenService.TypeOutcome.Ok -> Verified("입력했습니다. 전송은 직접 확인해 주세요.", "입력칸에서 ${command.text.length}자를 다시 읽어 확인")
                ScreenService.TypeOutcome.NoField -> Blocked("입력칸을 찾지 못했습니다. 입력할 곳을 한 번 누른 뒤 다시 말해 주세요.")
                ScreenService.TypeOutcome.Password -> Blocked("비밀번호 칸에는 입력하지 않습니다. 직접 입력해 주세요.")
                ScreenService.TypeOutcome.Unconfirmed -> Failed("입력한 글자를 확인하지 못했습니다. 다시 시도하기 전에 입력칸을 확인해 주세요.")
            }
        }
        is Command.Locate -> onScreen(input = false) { s ->
            when (val f = lookFor(s, command.label)) {
                is ScreenService.Find.One -> { s.highlight(f.target.bounds, 3500); Verified("화면에 '${command.label}' 위치를 표시했습니다.", "화면 요소 1개와 일치") }
                is ScreenService.Find.Many -> Blocked("'${command.label}'에 해당하는 항목이 ${f.count}개 있습니다. 더 구체적으로 말해 주세요.")
                ScreenService.Find.None -> Failed("지금 화면에서 ${josa("'${command.label}'", "을", "를")} 찾지 못했습니다.")
            }
        }
        Command.ReadScreen -> onScreen(input = false) { s ->
            val pkg = s.foregroundPackage()
            if (pkg == context.packageName) return@onScreen Blocked("지금은 ITACHI 화면입니다. 다른 앱 위에서 떠 있는 아이콘이나 빠른 설정 타일로 요청해 주세요.")
            val text = appear { s.visibleText().ifEmpty { null } }.orEmpty()
            if (text.isEmpty()) Failed("이 화면에서는 읽을 수 있는 글자를 찾지 못했습니다. '화면 분석해 줘'로 캡처 인식을 써 보세요.")
            else Verified("${labelOf(pkg)} 화면에서 읽은 내용입니다.\n" + text.joinToString("\n").take(1500), "화면 요소에서 글자 ${text.size}개를 읽음")
        }
        Command.CaptureScreen -> captureScreen()
        is Command.Copy -> withContext(Dispatchers.Main) {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("ITACHI", command.text))
            // Android only lets the focused app read the clipboard back.
            if (cm.primaryClip?.getItemAt(0)?.text == command.text) Verified("복사했습니다.", "클립보드 내용을 다시 읽어 확인")
            else Failed("복사를 요청했지만 클립보드를 확인할 수 없습니다. 붙여넣기로 확인해 주세요.")
        }
        is Command.ShareDraft -> open(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, command.text), "보낼 앱 선택"),
            "공유 초안", "초안을 열었습니다. 받는 사람과 전송은 직접 확인해 주세요.",
        )
        is Command.Remember -> memory.remember(command.text, command.kind, if (origin == Origin.MODEL) "AI 제안, 승인됨" else "직접 말함")
            ?.let { Verified("기억했습니다: ${it.text}", "저장된 기억 #${it.id} 다시 읽어 확인") } ?: Failed("기억을 저장하지 못했습니다.")
        is Command.Recall -> memory.search(command.query).let { found ->
            if (found.isEmpty()) Verified("'${command.query}'에 대한 기억이 없습니다.", "저장된 기억 전체 검색, 일치 0개")
            else Verified(found.joinToString("\n") { if (it.kind.name in setOf("FACT", "PREFERENCE", "COMMITMENT", "NOTE")) it.text else "${it.text} (${it.kind.label})" }, "기억 #${found.joinToString(", #") { it.id.toString() }}")
        }
        is Command.Forget -> forget(command.query)
        is Command.AddTodo -> agenda.todo(agenda.insertTodo(TodoEntity(title = command.title, dueAt = command.dueAt, createdAt = System.currentTimeMillis())))
            ?.let { Verified("할 일에 추가했습니다: ${it.title}" + (it.dueAt?.let { d -> " (${time(d)})" } ?: ""), "저장된 할 일 #${it.id} 다시 읽어 확인") } ?: Failed("할 일을 저장하지 못했습니다.")
        Command.ListTodos -> agenda.openTodos().let { l ->
            Verified(if (l.isEmpty()) "남은 할 일이 없습니다." else "남은 할 일 ${l.size}개입니다.\n" + l.joinToString("\n") { t -> "· ${t.title}" + (t.dueAt?.let { " (${time(it)})" } ?: "") }, "할 일 ${l.size}개 조회")
        }
        is Command.CompleteTodo -> completeTodo(command.query)
        is Command.Remind -> remind(command.text, command.at, focus = false)
        is Command.Focus -> remind("${command.minutes}분 집중이 끝났습니다", System.currentTimeMillis() + command.minutes * 60_000L, focus = true)
        is Command.SetAlarm -> setAlarm(command.hour, command.minute)
        Command.Agenda -> agendaToday()
        Command.Briefing -> Verified(briefing(), "로컬 할 일·알림·캘린더에서 작성")
        Command.DeviceStatus -> deviceStatus()
        Command.Clock -> LocalDateTime.now().let { Verified(it.format(DateTimeFormatter.ofPattern("M월 d일 EEEE a h시 m분", Locale.KOREAN)) + "입니다.", "기기 시계 (${ZoneId.systemDefault()})") }
        is Command.Torch -> torch(command.on)
        is Command.Volume -> volume(command)
        Command.Help -> Verified(HELP, "내장 도움말")
        is Command.Ask -> ai.ask(command.text)
    }

    // --- Opening apps and pages -------------------------------------------------------------

    private suspend fun launchApp(name: String): StepResult {
        val found = AppMatcher.match(name, apps.installed())
        return when {
            found.isEmpty() -> Blocked("'$name' 앱을 찾지 못했습니다. 설치되어 있는지 확인해 주세요.")
            found.size > 1 -> Blocked("비슷한 앱이 여러 개입니다: ${found.take(5).joinToString { it.label }}. 정확한 이름으로 말해 주세요.")
            else -> open(apps.intent(found[0]), found[0].label)
        }
    }

    private suspend fun openWeb(url: String, name: String): StepResult {
        val uri = url.toUri()
        if (uri.scheme?.lowercase() !in setOf("https", "http") || uri.host.isNullOrBlank()) return Blocked("웹 주소만 열 수 있습니다.")
        return open(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE), name)
    }

    /** Starts an activity, then looks for proof that it is really in front. */
    private suspend fun open(intent: Intent, name: String, reply: String = "$name 열었습니다."): StepResult {
        val target = intent.component ?: intent.resolveActivity(context.packageManager) ?: return Blocked("$name 화면을 열 수 있는 앱이 없습니다.")
        val wasVisible = ownUiVisible.value
        val before = ScreenService.instance.value?.visiblePackages().orEmpty()
        try {
            withContext(Dispatchers.Main) { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } catch (e: Exception) {
            return Failed("$name 열기를 시스템이 거부했습니다 (${e.javaClass.simpleName}).")
        }
        // The system's own resolver and chooser run under these names and lead on to the app the owner picks.
        val handsOver = target.packageName == "android" || target.packageName.contains("intentresolver")
        val seen = withTimeoutOrNull(OPEN_TIMEOUT * patience) {
            while (true) {
                val visible = ScreenService.instance.value?.visiblePackages().orEmpty()
                if (target.packageName in visible) return@withTimeoutOrNull Confidence.CONFIRMED to "화면에 보이는 앱: ${target.packageName}"
                if (handsOver && (visible - before - context.packageName).isNotEmpty()) return@withTimeoutOrNull Confidence.CONFIRMED to "새 화면: ${(visible - before).first()}"
                if (ScreenService.instance.value == null && wasVisible && !ownUiVisible.value)
                    return@withTimeoutOrNull Confidence.INFERRED to "${target.packageName} 실행 요청 직후 ITACHI가 뒤로 이동 (접근성이 꺼져 있어 앱 이름은 직접 보지 못함)"
                delay(100)
            }
            @Suppress("UNREACHABLE_CODE") null
        }
        return seen?.let { Verified(reply, it.second, it.first) }
            ?: Failed("$name 실행을 요청했지만 열린 것을 확인하지 못했습니다. 화면을 확인해 주세요.")
    }

    private fun settingsIntent(p: SettingsPage) = Intent(
        when (p) {
            SettingsPage.MAIN -> Settings.ACTION_SETTINGS
            SettingsPage.WIFI -> Settings.ACTION_WIFI_SETTINGS
            SettingsPage.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingsPage.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingsPage.SOUND -> Settings.ACTION_SOUND_SETTINGS
            SettingsPage.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
            SettingsPage.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            SettingsPage.STORAGE -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        }
    )

    // --- Working on another app's screen ----------------------------------------------------

    private suspend fun onScreen(input: Boolean, block: suspend (ScreenService) -> StepResult): StepResult {
        val s = ScreenService.instance.value ?: return Blocked("화면 제어(접근성)가 꺼져 있습니다.", Capability.ACCESSIBILITY)
        Guardian.checkSurface(s.foregroundPackage(), guardian(), input)?.let { return Blocked(it) }
        return block(s)
    }

    /** An app that was opened a moment ago may still be loading, so give the target time to show up. */
    private suspend fun <T : Any> appear(look: () -> T?): T? = withTimeoutOrNull(3000 * patience) {
        var found = look()
        while (found == null) { delay(200); found = look() }
        found
    }

    private suspend fun lookFor(s: ScreenService, label: String): ScreenService.Find =
        appear { s.find(label).takeIf { it != ScreenService.Find.None } } ?: ScreenService.Find.None

    private suspend fun tap(label: String): StepResult = onScreen(input = true) { s ->
        val first = when (val f = lookFor(s, label)) {
            is ScreenService.Find.Many -> return@onScreen Blocked("'$label'에 해당하는 항목이 ${f.count}개라서 누르지 않았습니다. 더 구체적으로 말해 주세요.")
            ScreenService.Find.None -> return@onScreen Failed("지금 화면에서 ${josa("'$label'", "을", "를")} 찾지 못했습니다.")
            is ScreenService.Find.One -> f.target
        }
        val pkg = s.foregroundPackage()
        s.highlight(first.bounds, 700)
        // Look again: the screen may have changed while the target was being shown.
        val now = (s.find(label) as? ScreenService.Find.One)?.target
        if (now == null || now.bounds != first.bounds || s.foregroundPackage() != pkg) return@onScreen Blocked("누르기 직전에 화면이 바뀌어 멈췄습니다.")
        Guardian.checkSurface(pkg, guardian(), input = true)?.let { return@onScreen Blocked(it) }
        val before = s.fingerprint()
        if (!s.tap(now)) return@onScreen Failed("${josa("'$label'", "이", "가")} 누르기를 받아들이지 않았습니다.")
        if (s.changedFrom(before, 2500 * patience)) Verified("${josa("'$label'", "을", "를")} 눌렀습니다.", "누른 뒤 화면이 바뀐 것을 확인 ($pkg)")
        else Failed("${josa("'$label'", "을", "를")} 눌렀지만 화면 변화를 확인하지 못했습니다. 중복을 막기 위해 다시 누르지 않았습니다.")
    }

    private suspend fun navigate(t: NavTarget): StepResult {
        val s = ScreenService.instance.value ?: return Blocked("화면 제어(접근성)가 꺼져 있습니다.", Capability.ACCESSIBILITY)
        val before = s.fingerprint(); val windows = s.windows.map { it.id }.toSet()
        val ok = s.performGlobalAction(
            when (t) {
                NavTarget.BACK -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                NavTarget.HOME -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                NavTarget.RECENTS -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                NavTarget.NOTIFICATIONS -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            }
        )
        if (!ok) return Failed("시스템이 ${t.label} 동작을 받아들이지 않았습니다.")
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).resolveActivity(context.packageManager)?.packageName
        repeat(25 * patience.toInt()) {
            delay(120)
            if (t == NavTarget.HOME) { if (home != null && home in s.visiblePackages()) return Verified("홈 화면으로 이동했습니다.", "화면에 보이는 앱: $home") }
            else if (s.fingerprint() != before || s.windows.map { it.id }.toSet() != windows) return Verified("${t.label} 완료했습니다.", "동작 뒤 화면이 바뀐 것을 확인")
        }
        return Failed("${t.label} 동작 뒤 화면 변화를 확인하지 못했습니다.")
    }

    private suspend fun captureScreen(): StepResult {
        val pkg = ScreenService.instance.value?.foregroundPackage()
        if (pkg != null && pkg in guardian().excludedPackages) return Blocked("제외 목록에 있는 앱이라 화면을 캡처하지 않습니다.")
        return when (val r = capture.captureText()) {
            is ScreenCapture.Result.Text -> if (r.text.isBlank()) Failed("캡처한 화면에서 글자를 찾지 못했습니다. 보호된 화면은 검게 나옵니다.")
            else Verified("캡처에서 인식한 글자입니다.\n" + r.text.take(1500), "${r.width}×${r.height} 화면 1장을 기기에서 인식 후 폐기")
            ScreenCapture.Result.Denied -> Blocked("화면 캡처를 허용하지 않아 중단했습니다.")
            is ScreenCapture.Result.Error -> Failed("화면 캡처에 실패했습니다: ${r.reason}")
        }
    }

    // --- Memory, tasks, time ----------------------------------------------------------------

    private suspend fun forget(query: String): StepResult {
        val found = memory.search(query, 6)
        if (found.isEmpty()) return Blocked("'$query'에 해당하는 기억이 없어 아무것도 지우지 않았습니다.")
        val exact = found.filter { it.text == query }
        val pick = exact.singleOrNull() ?: found.singleOrNull()
            ?: return Blocked("해당하는 기억이 ${found.size}개라서 지우지 않았습니다. 기억 탭에서 골라 지워 주세요.\n" + found.joinToString("\n") { "· ${it.text}" })
        memory.delete(pick.id)
        return if (memory.exists(pick.id)) Failed("기억을 지우지 못했습니다.") else Verified("잊었습니다: ${pick.text}", "기억 #${pick.id} 삭제됨을 다시 조회해 확인")
    }

    private suspend fun completeTodo(query: String): StepResult {
        val open = agenda.openTodos()
        val hits = open.filter { it.title == query }.ifEmpty { open.filter { TextRank.score(query, it.title) >= 0.5 } }
        val t = hits.singleOrNull() ?: return Blocked(if (hits.isEmpty()) "'$query' 할 일을 찾지 못했습니다." else "비슷한 할 일이 ${hits.size}개입니다. 작업 탭에서 골라 주세요.")
        agenda.updateTodo(t.copy(done = true, doneAt = System.currentTimeMillis()))
        return if (agenda.todo(t.id)?.done == true) Verified("완료했습니다: ${t.title}", "할 일 #${t.id} 완료 상태를 다시 읽어 확인") else Failed("완료 처리하지 못했습니다.")
    }

    private suspend fun remind(text: String, at: Long, focus: Boolean): StepResult {
        if (at <= System.currentTimeMillis()) return Blocked("이미 지난 시각입니다. 시각을 다시 말해 주세요.")
        val r = reminders.schedule(text, at, focus) ?: return Failed("알림을 예약하지 못했습니다.")
        val rough = if (r.exact) "" else " 절전 상태에서는 몇 분 늦을 수 있습니다."
        val reply = if (focus) "집중을 시작합니다. ${time(at)}에 끝납니다.$rough" else "${time(at)}에 알려드리겠습니다: $text.$rough"
        return Verified(reply, "저장된 알림 #${r.id} 및 시스템 예약 확인 (${if (r.exact) "정확한 시각" else "대략적인 시각"})")
    }

    private suspend fun setAlarm(h: Int, m: Int): StepResult {
        val am = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "ITACHI").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (intent.resolveActivity(context.packageManager) == null) return Blocked("알람을 받을 수 있는 시계 앱이 없습니다.")
        val previous = am.nextAlarmClock?.triggerTime
        try { withContext(Dispatchers.Main) { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        catch (e: Exception) { return Failed("시계 앱이 알람 요청을 거부했습니다 (${e.javaClass.simpleName}).") }
        val name = "%02d:%02d".format(h, m)
        repeat(25 * patience.toInt()) {
            delay(120)
            val next = am.nextAlarmClock?.triggerTime?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
            if (next?.hour == h && next.minute == m) return Verified("$name 알람을 맞췄습니다.", "시스템의 다음 알람이 $name")
        }
        return Failed(if (previous != null) "$name 알람을 요청했습니다. 더 이른 알람이 있어 자동으로 확인할 수 없으니 시계 앱에서 확인해 주세요." else "$name 알람을 요청했지만 설정된 것을 확인하지 못했습니다. 시계 앱에서 확인해 주세요.")
    }

    private fun events(): List<CalendarEvent> {
        val zone = ZoneId.systemDefault()
        val from = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli(); val to = LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath("$from").appendPath("$to").build()
        val cols = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)
        return context.contentResolver.query(uri, cols, null, null, CalendarContract.Instances.BEGIN)?.use { c ->
            buildList { while (c.moveToNext()) add(CalendarEvent(c.getString(0) ?: "(제목 없음)", c.getLong(1), c.getLong(2), c.getInt(3) == 1)) }
        }.orEmpty()
    }

    private suspend fun agendaToday(): StepResult = withContext(Dispatchers.IO) {
        val e = try { events() } catch (_: SecurityException) { return@withContext Blocked("캘린더 권한이 꺼져 있습니다.", Capability.CALENDAR) }
        val clash = conflicts(e)
        Verified(agendaText(e, clash), "캘린더에서 오늘 일정 ${e.size}개 조회, 겹침 ${clash.size}건")
    }

    private fun agendaText(e: List<CalendarEvent>, clash: List<Pair<CalendarEvent, CalendarEvent>>) =
        (if (e.isEmpty()) "오늘 등록된 일정이 없습니다." else "오늘 일정 ${e.size}개입니다.\n" + e.joinToString("\n") { "· ${if (it.allDay) "하루 종일" else time(it.begin)} ${it.title}" }) +
            clash.joinToString("") { "\n겹침: ${it.first.title}, ${it.second.title}" }

    suspend fun briefing(): String {
        val now = System.currentTimeMillis()
        val todos = agenda.openTodos()
        val late = todos.filter { (it.dueAt ?: Long.MAX_VALUE) < now }
        val next = agenda.pendingReminders().firstOrNull()
        val e = withContext(Dispatchers.IO) { runCatching { events() }.getOrNull() }
        return buildList {
            if (e != null) add(agendaText(e, conflicts(e)))
            if (late.isNotEmpty()) add("기한이 지난 할 일: " + late.joinToString { it.title })
            val rest = todos - late.toSet()
            add(if (todos.isEmpty()) "남은 할 일이 없습니다." else if (rest.isEmpty()) "그 밖의 할 일은 없습니다." else "다음 할 일: " + rest.take(3).joinToString { t -> t.title + (t.dueAt?.let { " (${time(it)})" } ?: "") })
            next?.let { add("다음 알림: ${time(it.at)} ${it.text}") }
        }.joinToString("\n")
    }

    // --- Device -----------------------------------------------------------------------------

    private fun deviceStatus(): StepResult {
        val bm = context.getSystemService(BatteryManager::class.java)
        val fs = StatFs(Environment.getDataDirectory().path)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "오프라인"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "모바일 데이터"
            else -> "연결됨"
        }
        val gb = 1e9
        return Verified(
            "배터리 ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%${if (bm.isCharging) " (충전 중)" else ""}, " +
                "저장공간 %.0fGB 중 %.1fGB 남음, 네트워크 %s입니다.".format(fs.totalBytes / gb, fs.availableBytes / gb, net),
            "Android 시스템 API에서 조회 (${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE})",
        )
    }

    private suspend fun torch(on: Boolean): StepResult = withContext(Dispatchers.Main) {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = runCatching { cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull()
            ?: return@withContext Blocked("이 기기에는 사용할 수 있는 손전등이 없습니다.")
        val seen = withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { cont ->
                val cb = object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId == id && enabled == on && cont.isActive) { cm.unregisterTorchCallback(this); cont.resume(true) }
                    }
                }
                cont.invokeOnCancellation { cm.unregisterTorchCallback(cb) }
                cm.registerTorchCallback(cb, null)
                try { cm.setTorchMode(id, on) } catch (_: Exception) { if (cont.isActive) { cm.unregisterTorchCallback(cb); cont.resume(false) } }
            }
        }
        if (seen == true) Verified(if (on) "손전등을 켰습니다." else "손전등을 껐습니다.", "카메라 서비스가 손전등 상태를 보고")
        else Failed("손전등 상태를 바꾸지 못했습니다. 카메라가 사용 중일 수 있습니다.")
    }

    private fun volume(c: Command.Volume): StepResult {
        val am = context.getSystemService(AudioManager::class.java); val s = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s); val now = am.getStreamVolume(s)
        val want = (c.percent?.let { (it / 100f * max).roundToInt() } ?: (now + c.delta * (max / 8).coerceAtLeast(1))).coerceIn(am.getStreamMinVolume(s), max)
        am.setStreamVolume(s, want, 0)
        val got = am.getStreamVolume(s)
        return if (got == want) Verified("미디어 볼륨을 ${got * 100 / max}%로 맞췄습니다.", "볼륨 $now → $got (최대 $max)") else Failed("볼륨이 $got/${max}에서 바뀌지 않았습니다. 시스템이 제한했을 수 있습니다.")
    }

    private fun labelOf(pkg: String?): String = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg!!, 0)).toString() } }.getOrDefault(pkg ?: "현재")
    private fun time(ms: Long) = KoreanTime.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()), LocalDateTime.now())

    companion object {
        /** How much longer to look for proof. Only the on-device test raises it, for emulators without acceleration. */
        @Volatile var patience = 1L
        private const val OPEN_TIMEOUT = 6000L
        const val HELP = "이렇게 말해 보세요.\n· 유튜브 열어 줘\n· 내 차 번호는 1234라고 기억해 줘\n· 차 번호 뭐였지?\n· 내일 오후 3시에 회의 알려 줘\n· 할 일에 썸네일 만들기 추가해 줘\n· 25분 집중 시작\n· 오늘 브리핑\n· 배터리 상태\n· 화면 읽어 줘 (접근성 필요)\n· 설정 열고 아래로 스크롤해 줘 (접근성 필요)"
    }
}
