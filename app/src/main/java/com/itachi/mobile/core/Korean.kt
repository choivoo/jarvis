package com.itachi.mobile.core

/** Attaches the particle that fits the last sound: josa("알림", "을", "를") gives "알림을". */
fun josa(word: String, afterConsonant: String, afterVowel: String): String {
    val c = word.trimEnd('\'', '"', ')', ' ').lastOrNull() ?: return word
    val closed = when (c) {
        in '가'..'힣' -> (c - '가') % 28 != 0
        in '0'..'9' -> c in "013678"
        else -> return "$word$afterConsonant($afterVowel)"
    }
    return word + if (closed) afterConsonant else afterVowel
}
