package com.itachi.mobile

import com.itachi.mobile.avie.OpticalGeometry
import com.itachi.mobile.control.AppMatcher
import com.itachi.mobile.control.InstalledApp
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.guardian.Decision
import com.itachi.mobile.guardian.Guardian
import com.itachi.mobile.guardian.GuardianState
import com.itachi.mobile.guardian.Redactor
import com.itachi.mobile.memory.TextRank
import com.itachi.mobile.nexus.GeminiProvider
import com.itachi.mobile.predict.CalendarEvent
import com.itachi.mobile.predict.conflicts
import com.itachi.mobile.voice.Cue
import com.itachi.mobile.voice.Tones
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class GuardianTest {
    private val all = GuardianState(granted = Capability.entries.toSet(), cloudReady = true)
    private fun eval(c: Command, o: Origin = Origin.OWNER_TEXT, s: GuardianState = all) = Guardian.evaluate(listOf(c), o, s)

    @Test fun ownerCommands() {
        assertEquals(Decision.Allow, eval(Command.LaunchApp("유튜브")))
        assertTrue(eval(Command.Tap("구독")) is Decision.NeedsApproval)
        assertTrue(eval(Command.TypeText("x"), Origin.OWNER_VOICE) is Decision.NeedsApproval)
        assertTrue(eval(Command.Forget("x")) is Decision.NeedsApproval)
        assertEquals(Decision.Missing(Capability.ACCESSIBILITY), eval(Command.ReadScreen, s = GuardianState()))
    }

    @Test fun modelsAndContentCannotActAlone() {
        assertTrue(eval(Command.LaunchApp("유튜브"), Origin.MODEL) is Decision.NeedsApproval)
        assertTrue(eval(Command.Ask("x"), Origin.MODEL) is Decision.Deny)
        Command::class.sealedSubclassesSafe().forEach { assertTrue(eval(it, Origin.EXTERNAL_CONTENT) is Decision.Deny) }
    }
    private fun kotlin.reflect.KClass<Command>.sealedSubclassesSafe() = listOf(Command.Clock, Command.LaunchApp("a"), Command.Tap("a"), Command.Remember("a", com.itachi.mobile.core.MemoryKind.FACT))

    @Test fun stopAndPrivacy() {
        assertTrue(eval(Command.LaunchApp("a"), s = all.copy(emergencyStop = true)) is Decision.Deny)
        assertEquals(Decision.Allow, eval(Command.Recall("a"), s = all.copy(emergencyStop = true)))
        assertTrue(eval(Command.Ask("a"), s = all.copy(privacyMode = true)) is Decision.Deny)
        assertTrue(eval(Command.ReadScreen, s = all.copy(privacyMode = true)) is Decision.Deny)
    }

    @Test fun protectedSurfaces() {
        assertNotNull(Guardian.checkSurface("com.google.android.permissioncontroller", all, true))
        assertNotNull(Guardian.checkSurface("com.android.settings", all, true)); assertNull(Guardian.checkSurface("com.android.settings", all, false))
        assertNotNull(Guardian.checkSurface("com.bank", all.copy(excludedPackages = setOf("com.bank")), false)); assertNotNull(Guardian.checkSurface(null, all, false))
        assertTrue(Guardian.isConsequential("결제하기")); assertTrue(Guardian.isConsequential("Send")); assertFalse(Guardian.isConsequential("Books"))
    }

    @Test fun redaction() {
        val key = "AIza" + "SyA1234567890abcdefghijklmnop"
        assertFalse(Redactor.clean("키 $key").contains(key)); assertFalse(Redactor.clean("카드 1234-5678-9012-3456").contains("5678"))
        assertFalse(Redactor.clean("카드번호는 1234567890123456이야").contains("456")); assertFalse(Redactor.clean("토큰은 ghp_abcdefghij0123이야").contains("abcdef"))
        assertFalse(Redactor.clean("비밀번호는 hunter2").contains("hunter2")); assertEquals("내일 3시 회의", Redactor.clean("내일 3시 회의"))
    }

    @Test fun successNeedsVerification() {
        TaskStatus.entries.forEach { assertEquals(it == TaskStatus.VERIFYING, it.canMoveTo(TaskStatus.SUCCEEDED)) }
        TaskStatus.entries.filter { it.terminal }.forEach { t -> TaskStatus.entries.forEach { assertFalse(t.canMoveTo(it)) } }
    }

    @Test fun modelAnswer() {
        val (r, a) = GeminiProvider.parseAnswer("""```json
            {"reply":"열까요?","actions":[{"tool":"launch_app","name":"유튜브"},{"tool":"format_phone"},{"tool":"ask","text":"loop"},{"tool":"tap"}]}
            ```""")
        assertEquals("열까요?", r); assertEquals(listOf(Command.LaunchApp("유튜브")), a)
        assertEquals("그냥 글" to emptyList<Command>(), GeminiProvider.parseAnswer("그냥 글"))
    }

    @Test fun appMatching() {
        val apps = listOf(InstalledApp("YouTube", "com.google.android.youtube", "A"), InstalledApp("YouTube Music", "com.google.android.apps.youtube.music", "B"), InstalledApp("삼성 노트", "n", "C"), InstalledApp("삼성 헬스", "h", "D"))
        assertEquals(listOf("com.google.android.youtube"), AppMatcher.match("유튜브", apps).map { it.packageName })
        assertEquals("n", AppMatcher.match("삼성노트", apps).single().packageName); assertEquals(2, AppMatcher.match("삼성", apps).size); assertTrue(AppMatcher.match("없는앱", apps).isEmpty())
    }

    @Test fun ranking() {
        assertTrue(TextRank.score("차 번호", "내 차 번호는 1234") > 0.3); assertTrue(TextRank.score("엄마 생일", "어머니 생신은 5월") < 0.3)
        assertTrue(TextRank.score("생일", "민수 생일은 3월 2일") > TextRank.score("생일", "민수 전화는 010"))
    }

    @Test fun calendarOverlap() {
        fun e(n: String, a: Long, b: Long, d: Boolean = false) = CalendarEvent(n, a, b, d)
        assertEquals(1, conflicts(listOf(e("a", 0, 10), e("b", 9, 20), e("c", 20, 30), e("d", 0, 99, true))).size)
    }

    @Test fun geometryMorphsContinuouslyInsideTheIris() {
        for (original in listOf(false, true)) for (i in 0..2) {
            var prev = OpticalGeometry.mark(i, 3, 0f, original)
            for (s in 1..50) {
                val now = OpticalGeometry.mark(i, 3, s / 50f, original)
                assertEquals(prev.size, now.size)
                now.indices.forEach { assertTrue(now[it].isFinite()); assertTrue("jump", abs(now[it] - prev[it]) < 0.06f) }
                for (k in 0 until now.size / 2) assertTrue(hypot(now[k * 2], now[k * 2 + 1]) < 1.0f)
                prev = now
            }
        }
    }

    @Test fun tonesAreShortAndQuiet() = Cue.entries.forEach { val p = Tones.render(it); assertTrue(p.size < 22_050 / 2); assertTrue(p.maxOf { s -> abs(s.toInt()) } < Short.MAX_VALUE * 0.25) }
}
