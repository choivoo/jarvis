package com.itachi.mobile.cortex

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Finds a point in time inside a Korean (or simple English) sentence. */
object KoreanTime {
    data class Hit(val at: LocalDateTime, val range: IntRange, val hasClock: Boolean)

    private val nativeHours = linkedMapOf(
        "열두" to 12, "열한" to 11, "열" to 10, "아홉" to 9, "여덟" to 8, "일곱" to 7,
        "여섯" to 6, "다섯" to 5, "네" to 4, "세" to 3, "두" to 2, "한" to 1,
    )
    private const val H = "(\\d{1,2}|열두|열한|열|아홉|여덟|일곱|여섯|다섯|네|세|두|한)"
    private val relative = Regex("(?:$H\\s*시간\\s*(반)?\\s*)?(?:(\\d{1,3})\\s*분\\s*)?(?:(\\d{1,4})\\s*초\\s*)?(?:뒤|후|있다가|이따가)(?:에)?")
    private val daysAhead = Regex("(\\d{1,3})\\s*일\\s*(?:뒤|후)(?:에)?")
    private val date = Regex("(?:(\\d{1,2})\\s*월\\s*)(\\d{1,2})\\s*일(?:에)?")
    private val dayWord = Regex("오늘|내일모레|내일|모레|글피|tomorrow|today")
    private val weekday = Regex("(다음\\s*주\\s*|이번\\s*주\\s*)?([월화수목금토일])요일(?:에)?")
    private val clock = Regex("(?:(오전|오후|아침|점심|저녁|밤|새벽|낮)(?:에)?\\s*)?$H\\s*시(?!\\s*간)(?:\\s*(\\d{1,2})\\s*분|\\s*(반))?(?:에|쯤|까지)?")
    private val digital = Regex("(?:(오전|오후)\\s*)?(?<!\\d)(\\d{1,2}):(\\d{2})(?!\\d)(?:에|까지)?")

    fun find(text: String, now: LocalDateTime): Hit? {
        relative.find(text)?.let { m ->
            val (h, half, min, sec) = m.destructured
            if (h.isNotEmpty() || min.isNotEmpty() || sec.isNotEmpty()) {
                val d = Duration.ofHours(hour(h)?.toLong() ?: 0).plusMinutes((min.toLongOrNull() ?: 0) + if (half.isNotEmpty()) 30 else 0)
                    .plusSeconds(sec.toLongOrNull() ?: 0)
                return Hit(now.plus(d), m.range, true)
            }
        }

        var day: LocalDate? = null
        val used = mutableListOf<IntRange>()
        fun take(m: MatchResult) { used += m.range }

        daysAhead.find(text)?.let { day = now.toLocalDate().plusDays(it.groupValues[1].toLong()); take(it) }
        if (day == null) date.find(text)?.let { m ->
            val md = runCatching { LocalDate.of(now.year, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull() ?: return null
            day = if (md < now.toLocalDate()) md.plusYears(1) else md
            take(m)
        }
        if (day == null) dayWord.find(text)?.let { m ->
            day = now.toLocalDate().plusDays(when (m.value) { "내일", "tomorrow" -> 1L; "모레", "내일모레" -> 2L; "글피" -> 3L; else -> 0L })
            take(m)
        }
        if (day == null) weekday.find(text)?.let { m ->
            val target = DayOfWeek.of("월화수목금토일".indexOf(m.groupValues[2]) + 1)
            val monday = now.toLocalDate().with(DayOfWeek.MONDAY)
            day = when {
                m.groupValues[1].startsWith("다음") -> monday.plusWeeks(1).plusDays(target.value - 1L)
                m.groupValues[1].startsWith("이번") -> monday.plusDays(target.value - 1L)
                else -> generateSequence(now.toLocalDate()) { it.plusDays(1) }.first { it.dayOfWeek == target }
            }
            take(m)
        }

        var time: LocalTime? = null
        var ambiguous = false
        val dm = digital.find(text)
        val cm = if (dm == null) clock.find(text) else null
        val (part, h, min) = when {
            dm != null -> Triple(dm.groupValues[1], dm.groupValues[2].toInt(), dm.groupValues[3].toInt())
            cm != null -> Triple(cm.groupValues[1], hour(cm.groupValues[2])!!, cm.groupValues[3].toIntOrNull() ?: if (cm.groupValues[4].isNotEmpty()) 30 else 0)
            else -> Triple("", -1, 0)
        }
        if (h >= 0) {
            if (h > 24 || min > 59) return null
            take(dm ?: cm!!)
            val h24 = when {
                h == 24 -> 0
                part in setOf("오전", "아침", "새벽") -> h % 12 + if (h > 12) 12 else 0
                part in setOf("오후", "저녁", "낮", "점심") -> if (h < 12 && !(part in setOf("낮", "점심") && h >= 11)) h + 12 else h
                part == "밤" -> if (h == 12) 0 else if (h in 5..11) h + 12 else h
                h > 12 || h == 0 -> h
                else -> { ambiguous = true; h }
            }
            time = LocalTime.of(h24, min)
            // "밤 12시 / 밤 1시" belongs to the following calendar day.
            if (part == "밤" && h24 < 5) day = (day ?: now.toLocalDate()).plusDays(1)
        }
        if (day == null && time == null) return null

        val base = day ?: now.toLocalDate()
        var at = base.atTime(time ?: LocalTime.of(9, 0))
        if (ambiguous) {
            at = if (day == null || base == now.toLocalDate()) {
                // The next time the clock shows this hour.
                listOf(at.withHour(h % 12), at.withHour(h % 12 + 12)).firstOrNull { it > now } ?: at.withHour(h % 12).plusDays(1)
            } else at.withHour(if (h in 1..6 || h == 12) h % 12 + 12 else h)
        } else if (day == null && at <= now) at = at.plusDays(1)

        val range = used.minOf { it.first }..used.maxOf { it.last }
        return Hit(at, range, time != null)
    }

    private fun hour(s: String): Int? = s.toIntOrNull() ?: nativeHours[s]

    fun format(at: LocalDateTime, now: LocalDateTime): String {
        val day = when (at.toLocalDate()) {
            now.toLocalDate() -> "오늘"
            now.toLocalDate().plusDays(1) -> "내일"
            now.toLocalDate().plusDays(2) -> "모레"
            else -> "${at.monthValue}월 ${at.dayOfMonth}일"
        }
        val h12 = if (at.hour % 12 == 0) 12 else at.hour % 12
        return "$day ${if (at.hour < 12) "오전" else "오후"} ${h12}시" + if (at.minute > 0) " ${at.minute}분" else ""
    }
}
