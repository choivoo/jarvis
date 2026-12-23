package com.itachi.mobile

import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itachi.mobile.avie.OverlayService
import com.itachi.mobile.control.DeviceTools
import com.itachi.mobile.control.ScreenService
import com.itachi.mobile.core.Confidence
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.data.SecretStore
import com.itachi.mobile.data.SettingsStore.K
import com.itachi.mobile.data.TaskEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the shipped app graph against real Android services. Uses only a debug install; it changes app data. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val app = ApplicationProvider.getApplicationContext<ItachiApp>()
    private val graph get() = app.graph
    private lateinit var ui: ActivityScenario<MainActivity>

    // Without this flag the test harness would switch off our accessibility service.
    private val automation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    private fun shell(c: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(c)).use { it.readBytes().decodeToString() }

    @Before fun start() = runBlocking<Unit> {
        DeviceTools.patience = InstrumentationRegistry.getArguments().getString("patience", "1").toLong()
        listOf("POST_NOTIFICATIONS", "READ_CALENDAR", "RECORD_AUDIO").forEach { shell("pm grant ${app.packageName} android.permission.$it") }
        graph.settings.set(K.onboarded, true); graph.settings.set(K.emergencyStop, false)
        ui = ActivityScenario.launch(MainActivity::class.java)
        withTimeout(WAIT) { graph.ready.first { it } }; Unit
    }

    @After fun stop() { OverlayService.hide(app); ui.close() }

    private suspend fun run(text: String): TaskEntity {
        val id = graph.cortex.submit(text, Origin.OWNER_TEXT)
        return withTimeout(WAIT) {
            while (true) {
                val t = graph.db.tasks().get(id)
                if (t?.status == TaskStatus.WAITING_FOR_APPROVAL) graph.cortex.approve(id)
                if (t != null && t.status.terminal) return@withTimeout t
                delay(100)
            }
            @Suppress("UNREACHABLE_CODE") error("")
        }
    }

    private fun accessibility(on: Boolean) = runBlocking {
        if (on) { shell("settings put secure enabled_accessibility_services ${app.packageName}/${ScreenService::class.java.name}"); shell("settings put secure accessibility_enabled 1") }
        else shell("settings delete secure enabled_accessibility_services")
        withTimeout(WAIT) { ScreenService.instance.first { (it != null) == on } }
    }

    @Test fun keystoreRoundTrip() {
        val s = SecretStore(app); s.put("t", "비밀-123"); assertEquals("비밀-123", s.get("t"))
        assertFalse(app.getSharedPreferences("secrets", 0).getString("t", "")!!.contains("123")); s.put("t", null); assertNull(s.get("t"))
    }

    @Test fun opensSettingsAndSaysHowItKnows() = runBlocking<Unit> {
        accessibility(false)
        val t = run("설정 열어 줘"); assertEquals(t.result, TaskStatus.SUCCEEDED, t.status); assertEquals(Confidence.INFERRED, t.confidence)
    }

    @Test fun multiStepWithScreenControl() = runBlocking<Unit> {
        // Settings would otherwise come back at the position an earlier run scrolled to.
        shell("am force-stop com.android.settings"); accessibility(true)
        val t = run("설정 열고 아래로 스크롤해 줘"); assertEquals(t.result, TaskStatus.SUCCEEDED, t.status); assertEquals(Confidence.CONFIRMED, t.confidence)
        val read = run("화면 읽어 줘"); assertEquals(read.result, TaskStatus.SUCCEEDED, read.status)
        // Settings may be read but never operated.
        assertEquals(TaskStatus.BLOCKED, run("Battery 눌러 줘").status)
        val home = run("홈으로 가 줘"); assertEquals(home.result, TaskStatus.SUCCEEDED, home.status)
        accessibility(false)
    }

    @Test fun memoryAndTodosAreStored() = runBlocking<Unit> {
        val tag = System.nanoTime().toString()
        assertEquals(TaskStatus.SUCCEEDED, run("시험 번호는 ${tag}라고 기억해 줘").status)
        assertTrue(graph.memory.search("시험 번호는 $tag").first().let { it.text.contains(tag) && it.kind == MemoryKind.FACT })
        assertTrue(run("시험 번호는 $tag 기억 지워 줘").status == TaskStatus.SUCCEEDED)
    }

    @Test fun reminderIsDelivered() = runBlocking<Unit> {
        val t = run("5초 뒤에 물 마시기 알려 줘"); assertEquals(t.result, TaskStatus.SUCCEEDED, t.status)
        val nm = app.getSystemService(NotificationManager::class.java)
        // setAndAllowWhileIdle is inexact; the system may deliver it late.
        withTimeout(WAIT) { while (nm.activeNotifications.none { it.notification.extras.getString("android.text")?.contains("물 마시기") == true }) delay(300) }
    }

    @Test fun deviceReadings() = runBlocking<Unit> {
        listOf("배터리 상태", "볼륨 50%로 해 줘", "오늘 일정 알려 줘", "오늘 브리핑", "지금 몇 시야").forEach { val t = run(it); assertEquals("$it: ${t.result}", TaskStatus.SUCCEEDED, t.status) }
    }

    @Test fun floatingCoreShowsAndHides() = runBlocking<Unit> {
        shell("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        app.startForegroundService(Intent(app, OverlayService::class.java)); withTimeout(WAIT) { OverlayService.visible.first { it } }
        OverlayService.hide(app); withTimeout(WAIT) { OverlayService.visible.first { !it } }; Unit
    }

    private companion object { const val WAIT = 180_000L }
}
