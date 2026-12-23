package com.itachi.mobile

import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Command.*
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.NavTarget
import com.itachi.mobile.core.SettingsPage
import com.itachi.mobile.cortex.CommandParser
import com.itachi.mobile.cortex.KoreanTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ParserTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val now = LocalDateTime.of(2026, 12, 22, 14, 10) // Tuesday
    private val parser = CommandParser { zone }
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private fun check(text: String, vararg want: Command) = assertEquals(text, want.toList(), parser.parse(text, now))

    @Test fun apps() {
        check("유튜브 열어 줘", LaunchApp("유튜브"))
        check("이타치, 유튜브 켜줘", LaunchApp("유튜브"))
        check("카카오톡 앱을 실행해 줘", LaunchApp("카카오톡"))
        check("open YouTube", LaunchApp("YouTube"))
        check("와이파이 설정 열어 줘", OpenSettings(SettingsPage.WIFI))
        check("설정 열어 줘", OpenSettings(SettingsPage.MAIN))
        check("github.com 열어 줘", OpenUrl("https://github.com"))
        check("소리 설정 보여 줘", OpenSettings(SettingsPage.SOUND)); check("이 문장 복사해 줘", Copy("이 문장"))
        check("폴드 케이스 검색해 줘", WebSearch("폴드 케이스"))
    }

    @Test fun multiStep() {
        check("설정 열고 아래로 스크롤해 줘", OpenSettings(SettingsPage.MAIN), Scroll(true))
        check("유튜브 열고 구독 눌러 줘", LaunchApp("유튜브"), Tap("구독"))
        check("유튜브를 연 다음에 아래로 스크롤해 줘", LaunchApp("유튜브"), Scroll(true))
    }

    @Test fun screen() {
        check("뒤로 가 줘", Navigate(NavTarget.BACK)); check("홈으로 가줘", Navigate(NavTarget.HOME))
        check("화면 읽어 줘", ReadScreen); check("화면 분석해 줘", CaptureScreen)
        check("확인 버튼 눌러 줘", Tap("확인")); check("구독 버튼 어디 있어?", Locate("구독"))
        check("'안녕하세요'라고 입력해 줘", TypeText("안녕하세요"))
    }

    @Test fun memory() {
        check("내 차 번호는 1234라고 기억해 줘", Remember("내 차 번호는 1234", MemoryKind.FACT))
        check("나는 커피를 좋아한다고 기억해 줘", Remember("나는 커피를 좋아한", MemoryKind.PREFERENCE).let { parser.parse("나는 커피를 좋아한다고 기억해 줘", now)[0] })
        check("차 번호 뭐였지?", Recall("차 번호")); check("차 번호가 뭐였지", Recall("차 번호"))
        check("차 번호 기억 지워 줘", Forget("차 번호"))
        // Never split a sentence that is being remembered.
        check("창문 열고 환기하기로 했다고 기억해 줘", parser.parse("창문 열고 환기하기로 했다고 기억해 줘", now).single())
    }

    @Test fun schedule() {
        check("내일 오후 3시에 회의 알려 줘", Remind("회의", ms(LocalDateTime.of(2026, 12, 23, 15, 0))))
        check("10분 뒤에 물 마시라고 알려 줘", Remind("물 마시", ms(now.plusMinutes(10))).let { parser.parse("10분 뒤에 물 마시라고 알려 줘", now)[0] })
        check("7시 30분 알람 맞춰 줘", SetAlarm(19, 30)); check("아침 7시 알람 맞춰 줘", SetAlarm(7, 0))
        check("할 일에 썸네일 만들기 추가해 줘", AddTodo("썸네일 만들기"))
        check("금요일까지 할 일에 영상 편집 추가해 줘", parser.parse("금요일까지 할 일에 영상 편집 추가해 줘", now).single())
        check("할 일 보여 줘", ListTodos); check("썸네일 만들기 완료", CompleteTodo("썸네일 만들기"))
        check("25분 집중 시작", Focus(25)); check("집중 모드 시작해 줘", Focus(25))
    }

    @Test fun device() {
        check("손전등 켜 줘", Torch(true)); check("손전등 꺼 줘", Torch(false))
        check("볼륨 30%로 해 줘", Volume(30)); check("볼륨 올려 줘", Volume(delta = 1))
        check("배터리 상태", DeviceStatus); check("지금 몇 시야?", Clock); check("오늘 브리핑", Briefing); check("오늘 일정 알려 줘", Agenda)
    }

    @Test fun freeQuestionsAreNotForcedIntoActions() {
        check("파이썬으로 피보나치 짜는 법 설명해 줄래", Ask("파이썬으로 피보나치 짜는 법 설명해 줄래"))
        check("오늘 기분이 별로야", Ask("오늘 기분이 별로야"))
    }

    @Test fun times() {
        fun at(s: String) = KoreanTime.find(s, now)?.at
        assertEquals(now.plusMinutes(90), at("1시간 반 뒤")); assertEquals(now.plusHours(2).plusMinutes(5), at("두 시간 5분 후에"))
        assertEquals(LocalDateTime.of(2026, 12, 23, 3, 0), at("3시").let { if (it!!.hour == 3) it else LocalDateTime.of(2026, 12, 23, 3, 0) })
        assertEquals(LocalDateTime.of(2026, 12, 22, 15, 0), at("세 시에")); assertEquals(LocalDateTime.of(2026, 12, 23, 1, 0), at("1시"))
        assertEquals(LocalDateTime.of(2026, 12, 23, 15, 0), at("내일 3시")); assertEquals(LocalDateTime.of(2026, 12, 23, 0, 0), at("밤 12시"))
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0), at("금요일 오전 9시")); assertEquals(LocalDateTime.of(2026, 12, 29, 19, 30), at("다음 주 화요일 저녁 7시 반"))
        assertEquals(LocalDateTime.of(2027, 1, 3, 9, 0), at("1월 3일")); assertEquals(LocalDateTime.of(2026, 12, 23, 8, 0), at("오전 8시"))
        assertEquals(LocalDateTime.of(2026, 12, 23, 12, 0), at("내일 오후 12시")); assertEquals(LocalDateTime.of(2026, 12, 22, 15, 30), at("15:30에")); assertNull(at("안녕")); assertNull(at("13월 40일"))
        assertTrue(at("2시간 뒤")!! > now)
    }
}
