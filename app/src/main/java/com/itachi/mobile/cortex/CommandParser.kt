package com.itachi.mobile.cortex

import com.itachi.mobile.core.Command
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.NavTarget
import com.itachi.mobile.core.SettingsPage
import java.time.LocalDateTime
import java.time.ZoneId

/** Fast path: turns a sentence into a plan without a model. Anything it does not recognise becomes [Command.Ask]. */
class CommandParser(private val zone: () -> ZoneId = ZoneId::systemDefault) {

    fun parse(input: String, now: LocalDateTime = LocalDateTime.now(zone())): List<Command> {
        val text = input.trim().replace(Regex("\\s+"), " ")
            .replace(Regex("^(헤이 |야 )?(이타치|itachi)(야|아)?[,.! ]+", RegexOption.IGNORE_CASE), "")
            .trimEnd('.', '!', '~', ' ')
        if (text.isEmpty()) return listOf(Command.Help)
        // Sentences that carry free text are never split: "… 하고 …" may be part of what to remember.
        single(text, now)?.takeIf { carriesText(it) }?.let { return listOf(it) }
        val parts = splitSteps(text)
        if (parts.size > 1) {
            val steps = parts.map { single(it, now) }
            if (steps.all { it != null }) return steps.filterNotNull()
        }
        return listOf(single(text, now) ?: Command.Ask(text))
    }

    private fun carriesText(c: Command) = when (c) {
        is Command.Remember, is Command.Remind, is Command.AddTodo, is Command.ShareDraft, is Command.WebSearch, is Command.Forget, is Command.Copy -> true
        else -> false
    }

    private fun splitSteps(text: String): List<String> = text
        .replace(Regex("(열|켜|끄|누르|내리|올리|입력하|가|스크롤하|실행하)고( 나서)?[, ]+(그리고 |그다음(에)? )?"), "$1#")
        .replace(Regex("(켠|연|누른|입력한|실행한|간) (다음|뒤|후)(에)?[, ]+"), "$1#")
        .replace(Regex("[, ]+(그리고|그다음(에)?|and then|then) "), "#")
        .split("#").map { it.trim() }.filter { it.isNotEmpty() }

    private fun single(t: String, now: LocalDateTime): Command? {
        val l = t.lowercase()
        val c = l.replace(" ", "")

        if (c in setOf("도움말", "help", "뭐할수있어", "뭐할수있어?", "사용법", "명령어")) return Command.Help
        if (Regex("^(지금)?(몇시야|몇시|몇시지|시간알려줘|현재시각|현재시간|며칠이야|오늘며칠이야|오늘날짜)\\??$").matches(c)) return Command.Clock
        if (Regex("(배터리|저장공간|기기상태|폰상태|휴대폰상태|네트워크상태)").containsMatchIn(c) && !c.contains("설정")) return Command.DeviceStatus
        if (Regex("^(오늘|아침|데일리)?브리핑(해줘|시작)?$").matches(c)) return Command.Briefing
        if (Regex("(오늘|내)?(일정|캘린더)(뭐|알려|보여|확인|있)").containsMatchIn(c)) return Command.Agenda

        memory(t)?.let { return it }
        schedule(t, now)?.let { return it }

        when {
            Regex("^(손전등|플래시|후레쉬|플래쉬)(를|을)?(켜|켜줘|켜봐|on)$").matches(c) -> return Command.Torch(true)
            Regex("^(손전등|플래시|후레쉬|플래쉬)(를|을)?(꺼|꺼줘|끄기|끄|off)$").matches(c) -> return Command.Torch(false)
        }
        Regex("^(?:볼륨|소리|음량)(?:을|를)?(\\d{1,3})(?:%|퍼센트|프로)?(?:로|으로)?.*").matchEntire(c)?.let {
            return Command.Volume(percent = it.groupValues[1].toInt().coerceIn(0, 100))
        }
        if (Regex("^(볼륨|소리|음량).*(올려|키워|크게|높여|올리).*").matches(c)) return Command.Volume(delta = 1)
        if (Regex("^(볼륨|소리|음량).*(내려|줄여|작게|낮춰|내리).*").matches(c)) return Command.Volume(delta = -1)

        when {
            Regex("^(뒤로|뒤로가기|뒤로가|뒤로가줘|back)$").matches(c) -> return Command.Navigate(NavTarget.BACK)
            Regex("^(홈|홈으로|홈으로가|홈으로가줘|홈화면|홈화면으로|홈화면으로가줘|home)$").matches(c) -> return Command.Navigate(NavTarget.HOME)
            Regex("^(최근앱|멀티태스킹)(열어|열어줘|보여줘)?$").matches(c) -> return Command.Navigate(NavTarget.RECENTS)
            Regex("^(알림창|알림센터)(열어|열어줘|내려|내려줘|보여줘)?$").matches(c) -> return Command.Navigate(NavTarget.NOTIFICATIONS)
            Regex("^(화면(을)?)?((아래로|밑으로)(스크롤|내려|넘겨)?|스크롤(을)?(내려|해)|스크롤|내려)(해|줘|해줘)?$").matches(c) -> return Command.Scroll(true)
            Regex("^(화면(을)?)?((위로)(스크롤|올려|올라가)?|스크롤(을)?올려)(해|줘|해줘)?$").matches(c) -> return Command.Scroll(false)
            Regex("^(지금)?(이)?화면(을|에)?(좀)?(읽어|읽어줘|뭐있어|뭐라고써있어|요약|요약해줘|설명해줘)\\??$").matches(c) -> return Command.ReadScreen
            Regex("^(이)?화면(을)?(캡처|캡쳐|분석)(해|해줘)?$").matches(c) -> return Command.CaptureScreen
        }
        Regex("^(.+?)\\s*(?:버튼)?\\s*(?:이|가|은|는)?\\s*어디(?:에|에 있어|있어|야| 있어|에 있지)\\??$").matchEntire(t)?.let { return Command.Locate(unquote(it.groupValues[1])) }
        Regex("^(.+?)\\s*(?:버튼|항목|메뉴)?\\s*(?:을|를|좀)?\\s*(?:눌러|클릭해|탭해|선택해|누르기|누르)(?:\\s*줘|\\s*봐)?$").matchEntire(t)?.let { return Command.Tap(unquote(it.groupValues[1])) }
        Regex("^(.+?)\\s*(?:이라고|라고|을|를)?\\s*(?:입력해|타이핑해|써|입력하)(?:\\s*줘)?$").matchEntire(t)?.let { return Command.TypeText(unquote(it.groupValues[1])) }
        Regex("^(.+?)\\s*(?:을|를|라고)?\\s*복사해(?:\\s*줘)?$").matchEntire(t)?.let { return Command.Copy(unquote(it.groupValues[1])) }
        Regex("^(.+?)\\s*(?:이라고|라고|을|를)?\\s*(?:메시지|공유|문자)\\s*(?:초안)?\\s*(?:을|를)?\\s*(?:작성|준비|써|공유|만들어)?(?:해|줘|해줘|해 줘| 줘)$").matchEntire(t)?.let { return Command.ShareDraft(unquote(it.groupValues[1])) }

        Regex("(?i)^(https?://\\S+|(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/\\S*)?)\\s*(?:열어|들어가|접속해|열|open)?(?:\\s*줘)?$").matchEntire(t)?.let {
            val u = it.groupValues[1]
            return Command.OpenUrl(if (u.startsWith("http", true)) u else "https://$u")
        }
        Regex("^(?:구글에서|웹에서|인터넷에서|네이버에서)?\\s*(.+?)\\s*(?:을|를)?\\s*(?:검색해|검색|찾아봐|검색하)(?:\\s*줘)?$").matchEntire(t)?.let { return Command.WebSearch(unquote(it.groupValues[1])) }

        Regex("^(.*?)\\s*설정(?:을|창|화면)?\\s*(?:열어|켜|보여|들어가|열|open)?(?:\\s*줘)?$").matchEntire(t)?.let { m ->
            val page = when (m.groupValues[1].lowercase().replace(" ", "")) {
                "" -> SettingsPage.MAIN
                "와이파이", "wifi", "wi-fi" -> SettingsPage.WIFI
                "블루투스", "bluetooth" -> SettingsPage.BLUETOOTH
                "화면", "디스플레이" -> SettingsPage.DISPLAY
                "소리", "사운드" -> SettingsPage.SOUND
                "배터리" -> SettingsPage.BATTERY
                "접근성" -> SettingsPage.ACCESSIBILITY
                "저장공간" -> SettingsPage.STORAGE
                else -> null
            }
            if (page != null) return Command.OpenSettings(page)
        }
        Regex("^(.+?)\\s*(?:앱|어플)?\\s*(?:을|를|좀)?\\s*(?:열어|켜|실행해|실행시켜|틀어|열|켜고|실행하|실행|연|켠)(?:\\s*줘|\\s*봐)?$").matchEntire(t)?.let { return Command.LaunchApp(unquote(it.groupValues[1])) }
        Regex("(?i)^(?:open|launch|start) (.+)$").matchEntire(t)?.let { return Command.LaunchApp(it.groupValues[1]) }
        return null
    }

    private fun memory(t: String): Command? {
        Regex("^(.+?)(?:\\s*(?:을|를|이라고|라고|다고|고))?\\s*(?:꼭 |좀 )?기억해(?:\\s*줘|\\s*둬|\\s*놔)?$").matchEntire(t)?.let { return Command.Remember(unquote(it.groupValues[1]), kindOf(it.groupValues[1])) }
        Regex("^(?:기억해(?:\\s*줘|\\s*둬)?|메모(?:해)?(?:\\s*줘)?|remember)[:,]?\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(t)?.let { return Command.Remember(unquote(it.groupValues[1]), kindOf(it.groupValues[1])) }
        Regex("^(.+?)(?:\\s*(?:을|를|이라고|라고))?\\s*메모(?:해)?(?:\\s*줘|\\s*둬)?$").matchEntire(t)?.let { return Command.Remember(unquote(it.groupValues[1]), MemoryKind.NOTE) }
        Regex("^(.+?)(?:에 대한| 관련)?\\s*(?:기억|메모)?(?:을|를|은|는)?\\s*(?:잊어|잊어버려|지워|삭제해)(?:\\s*줘)?$").matchEntire(t)?.let {
            if (t.contains("기억") || t.contains("메모") || t.contains("잊어")) return Command.Forget(unquote(it.groupValues[1]))
        }
        Regex("^(.+?)(?:이|가|은|는)?\\s*(?:뭐였지|뭐였더라|언제였지|어디였지|누구였지|기억나|기억해|뭐라고 했지)\\?$|^(.+?)(?:이|가|은|는)?\\s*(?:뭐였지|뭐였더라|언제였지|어디였지|누구였지|기억나|뭐라고 했지)$").matchEntire(t)?.let {
            return Command.Recall(it.groupValues[1].ifEmpty { it.groupValues[2] })
        }
        Regex("^(.+?)\\s*(?:에 대해|에 대한|관련)?\\s*(?:기억|메모)\\s*(?:찾아|보여|알려)(?:\\s*줘)?$").matchEntire(t)?.let { return Command.Recall(it.groupValues[1]) }
        return null
    }

    private fun kindOf(text: String) = when {
        Regex("(좋아|싫어|선호|취향)").containsMatchIn(text) -> MemoryKind.PREFERENCE
        Regex("(아마|것 같|추정|쯤 될)").containsMatchIn(text) -> MemoryKind.ESTIMATE
        Regex("(하기로 했|약속)").containsMatchIn(text) -> MemoryKind.COMMITMENT
        else -> MemoryKind.FACT
    }

    private fun schedule(t: String, now: LocalDateTime): Command? {
        val c = t.replace(" ", "")
        Regex("^(?:(\\d{1,3})분)?집중(?:모드|타이머)?(?:을)?(?:(\\d{1,3})분)?(?:시작|시작해|시작해줘|해줘|할게|켜줘)?$").matchEntire(c)?.let {
            val m = (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull() ?: 25
            if (m in 1..240) return Command.Focus(m)
        }
        if (Regex("^(할일|투두|todo)(목록|리스트)?(을|를|이|가)?(보여줘|알려줘|뭐있어|뭐야|확인)?\\??$", RegexOption.IGNORE_CASE).matches(c)) return Command.ListTodos
        Regex("^(.+?)\\s*(?:을|를)?\\s*(?:끝냈어|다 했어|완료했어|완료 처리해 줘|완료 처리해줘|완료|완료해줘)$").matchEntire(t)?.let { return Command.CompleteTodo(unquote(it.groupValues[1].removePrefix("할 일").trim())) }

        val hit = KoreanTime.find(t, now)
        val millis = hit?.at?.atZone(zone())?.toInstant()?.toEpochMilli()
        fun rest(): String = hit?.let { t.removeRange(it.range) } ?: t

        val todo = Regex("^(?:할\\s?일(?:에|로)?)[:,]?\\s*(.+?)\\s*(?:을|를)?\\s*(?:추가|등록|넣어)(?:해|해줘|해 줘|\\s*줘)?$|^(?:할\\s?일(?:에|로)?\\s*(?:추가|등록)(?:해줘)?)[:,]?\\s*(.+)$|^(.+?)\\s*(?:을|를)?\\s*할\\s?일(?:에|로)?\\s*(?:추가|등록|넣어)(?:해|해줘|해 줘|\\s*줘)?$")
        todo.matchEntire(rest().trim())?.let { m ->
            return Command.AddTodo(unquote(m.groupValues.drop(1).first { it.isNotEmpty() }.trim()), millis)
        }
        if (hit == null || millis == null) return null
        if (Regex("알람(을|를)?\\s*(맞춰|설정|울려|켜)?").containsMatchIn(t) && hit.hasClock && !Regex("(뒤|후)").containsMatchIn(t.substring(hit.range)) && !Regex("내일모레|모레|요일|월").containsMatchIn(t))
            return Command.SetAlarm(hit.at.hour, hit.at.minute)
        if (Regex("(알려|리마인드|알림|깨워|말해|타이머|알람|remind)").containsMatchIn(t)) {
            val body = rest()
                .replace(Regex("\\s*(?:이라고|라고|하라고|을|를|에)?\\s*(?:알려|리마인드|알림|깨워|말해|타이머|알람)(?:해|\\s*맞춰|\\s*설정해|\\s*예약해)?(?:\\s*줘)?$"), "")
                .trim(' ', ',', '에')
            return Command.Remind(unquote(body).ifEmpty { "예약한 시간이 됐습니다" }, millis)
        }
        return null
    }

    private fun unquote(s: String) = s.trim().trim('"', '\'', '“', '”', '‘', '’').trim()
}
