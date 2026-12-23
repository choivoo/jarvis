package com.itachi.mobile.guardian

/** Applied to anything written to the activity log. */
object Redactor {
    // No \b here: Android treats Hangul as word characters, so "1234번" has no boundary after the 4.
    private val rules = listOf(
        Regex("AIza[0-9A-Za-z_\\-]{20,}") to "[API 키]",
        Regex("(?<![0-9A-Za-z])(sk|ghp|gho|xox[bap])[-_][0-9A-Za-z_\\-]{10,}") to "[토큰]",
        Regex("(?i)bearer\\s+[0-9a-z._\\-]+") to "[토큰]",
        Regex("(?<!\\d)\\d{6}-?[1-8]\\d{6}(?!\\d)") to "[주민번호]",
        Regex("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)") to "[카드번호]",
        Regex("(?i)(비밀번호|비번|password|passcode|pin)(\\s*(는|은|이|가|:|=|is)?\\s*)\\S+") to "$1$2[비밀번호]",
    )

    fun clean(text: String): String = rules.fold(text) { acc, (r, sub) -> r.replace(acc, sub) }
}
