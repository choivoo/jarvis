package com.itachi.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itachi.mobile.core.Command
import com.itachi.mobile.cortex.CommandParser
import com.itachi.mobile.cortex.KoreanTime
import com.itachi.mobile.guardian.Guardian
import com.itachi.mobile.guardian.Redactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** Android's regex engine treats Hangul differently from the JVM's, so text rules are checked here too. */
@RunWith(AndroidJUnit4::class)
class AndroidRegexTest {
    private val now = LocalDateTime.of(2026, 12, 22, 14, 10)

    @Test fun secretsNextToHangulAreHidden() {
        listOf("카드번호는 1234567890123456이야" to "456", "번호는 9001011234567라고" to "900101", "토큰은 ghp_abcdefghij0123이야" to "abcdef", "비밀번호는 hunter2야" to "hunter2")
            .forEach { (text, secret) -> assertFalse(text, Redactor.clean(text).contains(secret)) }
        assertEquals("내일 3시 회의", Redactor.clean("내일 3시 회의"))
    }

    @Test fun commandsParseTheSameAsOnTheJvm() {
        assertEquals(LocalDateTime.of(2026, 12, 22, 15, 30), KoreanTime.find("15:30에 회의", now)?.at)
        assertEquals(LocalDateTime.of(2026, 12, 23, 15, 0), KoreanTime.find("내일 오후 3시에", now)?.at)
        val p = CommandParser()
        mapOf(
            "유튜브 열어 줘" to Command.LaunchApp("유튜브"), "github.com 열어 줘" to Command.OpenUrl("https://github.com"), "차 번호 뭐였지?" to Command.Recall("차 번호"),
            "할 일에 썸네일 만들기 추가해 줘" to Command.AddTodo("썸네일 만들기"), "25분 집중 시작" to Command.Focus(25), "볼륨 30%로 해 줘" to Command.Volume(30),
            "구독 눌러 줘" to Command.Tap("구독"), "아침 7시 알람 맞춰 줘" to Command.SetAlarm(7, 0),
        ).forEach { (text, want) -> assertEquals(text, listOf(want), p.parse(text, now)) }
        assertTrue(Guardian.isConsequential("Send로 보내기")); assertFalse(Guardian.isConsequential("Books"))
    }
}
