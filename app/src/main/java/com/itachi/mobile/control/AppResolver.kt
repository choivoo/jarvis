package com.itachi.mobile.control

import android.content.ComponentName
import android.content.Context
import android.content.Intent

data class InstalledApp(val label: String, val packageName: String, val activity: String)

object AppMatcher {
    private val aliases = mapOf(
        "유튜브" to listOf("com.google.android.youtube", "youtube"),
        "유튜브뮤직" to listOf("com.google.android.apps.youtube.music"),
        "카톡" to listOf("com.kakao.talk", "카카오톡"),
        "카카오톡" to listOf("com.kakao.talk"),
        "크롬" to listOf("com.android.chrome", "chrome"),
        "지메일" to listOf("com.google.android.gm", "gmail"),
        "인스타" to listOf("com.instagram.android", "instagram"),
        "인스타그램" to listOf("com.instagram.android"),
        "네이버" to listOf("com.nhn.android.search"),
        "네이버지도" to listOf("com.nhn.android.nmap"),
        "삼성인터넷" to listOf("com.sec.android.app.sbrowser"),
        "인터넷" to listOf("com.sec.android.app.sbrowser"),
        "갤러리" to listOf("com.sec.android.gallery3d", "gallery", "photos"),
        "카메라" to listOf("com.sec.android.app.camera", "camera"),
        "시계" to listOf("com.sec.android.app.clockpackage", "com.google.android.deskclock", "clock"),
        "계산기" to listOf("com.sec.android.app.popupcalculator", "calculator"),
        "캘린더" to listOf("com.samsung.android.calendar", "com.google.android.calendar", "calendar"),
        "달력" to listOf("com.samsung.android.calendar", "com.google.android.calendar", "calendar"),
        "전화" to listOf("com.samsung.android.dialer", "com.google.android.dialer", "phone"),
        "연락처" to listOf("com.samsung.android.app.contacts", "contacts"),
        "문자" to listOf("com.samsung.android.messaging", "com.google.android.apps.messaging", "messages", "messaging"),
        "메시지" to listOf("com.samsung.android.messaging", "com.google.android.apps.messaging", "messages", "messaging"),
        "삼성노트" to listOf("com.samsung.android.app.notes"),
        "내파일" to listOf("com.sec.android.app.myfiles", "files"),
        "플레이스토어" to listOf("com.android.vending"),
        "지도" to listOf("com.google.android.apps.maps", "maps"),
        "깃허브" to listOf("com.github.android", "github"),
        "디스코드" to listOf("com.discord", "discord"),
        "넷플릭스" to listOf("com.netflix.mediaclient", "netflix"),
        "스포티파이" to listOf("com.spotify.music", "spotify"),
        "설정" to listOf("com.android.settings", "settings"),
    )

    fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** One entry: use it. Several: ask the owner. None: not installed. */
    fun match(query: String, apps: List<InstalledApp>): List<InstalledApp> {
        val q = norm(query)
        if (q.isEmpty()) return emptyList()
        apps.filter { norm(it.label) == q || it.packageName == query }.let { if (it.isNotEmpty()) return it }
        aliases[q]?.forEach { a -> apps.filter { it.packageName == a || norm(it.label) == norm(a) }.let { if (it.isNotEmpty()) return it.take(1) } }
        apps.filter { norm(it.label).startsWith(q) }.let { if (it.isNotEmpty()) return it }
        return if (q.length < 2) emptyList() else apps.filter { norm(it.label).contains(q) }
    }
}

class AppResolver(private val context: Context) {
    fun installed(): List<InstalledApp> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { InstalledApp(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.activityInfo.name) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName + it.label }
            .sortedBy { it.label.lowercase() }
    }

    fun intent(app: InstalledApp): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(app.packageName, app.activity))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}
