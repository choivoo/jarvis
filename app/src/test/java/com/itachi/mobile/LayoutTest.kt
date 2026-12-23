package com.itachi.mobile

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itachi.mobile.avie.CoreState
import com.itachi.mobile.avie.OpticalCore
import com.itachi.mobile.core.*
import com.itachi.mobile.data.*
import com.itachi.mobile.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders real screens at cover, unfolded, landscape and large-font sizes. Pictures land in build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LayoutTest {
    @get:Rule val rule = createComposeRule()
    private val graph get() = ApplicationProvider.getApplicationContext<ItachiApp>().graph

    private fun shot(name: String) {
        val f = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        rule.onRoot().captureToImage().asAndroidBitmap().let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun seed() = runBlocking {
        val now = System.currentTimeMillis()
        graph.db.messages().insert(MessageEntity(fromOwner = true, text = "내 차 번호는 1234라고 기억해 줘", at = now))
        graph.db.tasks().insert(TaskEntity("a", "내 차 번호는 1234라고 기억해 줘", "기억", Origin.OWNER_TEXT, """[{"tool":"clock"}]""", status = TaskStatus.SUCCEEDED, createdAt = now, evidence = "저장된 기억 #1을(를) 다시 읽어 확인", confidence = Confidence.CONFIRMED))
        graph.db.messages().insert(MessageEntity(fromOwner = false, text = "기억했습니다: 내 차 번호는 1234", at = now + 1, taskId = "a"))
        graph.db.messages().insert(MessageEntity(fromOwner = true, text = "유튜브 열고 구독 눌러 줘", at = now + 2))
        graph.db.tasks().insert(TaskEntity("b", "유튜브 열고 구독 눌러 줘", "앱", Origin.OWNER_TEXT, """[{"tool":"launch_app","name":"유튜브"},{"tool":"tap","label":"구독"}]""", status = TaskStatus.WAITING_FOR_APPROVAL, createdAt = now + 2, approvalReason = "다른 앱의 버튼을 대신 누릅니다.", approvalExpiresAt = now + 99999))
    }

    private fun home(mode: ThemeMode, seeded: Boolean, name: String) {
        if (seeded) seed()
        rule.setContent { ItachiTheme(mode) { Home(graph, Settings(onboarded = true, reducedMotion = true), true, null) } }
        rule.waitUntil(8000) { if (seeded) rule.onAllNodesWithText("이대로 실행할까요?").fetchSemanticsNodes().isNotEmpty() else rule.onAllNodesWithText("대기 중", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("말하기").assertIsDisplayed()
        shot(name)
    }

    @Test @Config(qualifiers = "w384dp-h920dp-xhdpi") fun coverEmpty() = home(ThemeMode.DARK, false, "cover_empty")
    @Test @Config(qualifiers = "w384dp-h920dp-xhdpi") fun coverApproval() = home(ThemeMode.DARK, true, "cover_approval")
    @Test @Config(qualifiers = "w780dp-h860dp-xhdpi") fun unfoldedApproval() = home(ThemeMode.DARK, true, "unfolded_approval")
    @Test @Config(qualifiers = "w780dp-h860dp-xhdpi") fun unfoldedLight() = home(ThemeMode.LIGHT, false, "unfolded_light")
    @Test @Config(qualifiers = "w920dp-h384dp-xhdpi", fontScale = 1.3f) fun landscapeLargeFont() = home(ThemeMode.DARK, true, "landscape")
    @Test @Config(qualifiers = "w384dp-h920dp-xhdpi", fontScale = 1.6f) fun coverLargeFont() = home(ThemeMode.LIGHT, true, "cover_large_font")

    @Test @Config(qualifiers = "w384dp-h920dp-xhdpi") fun control() {
        rule.setContent { ItachiTheme(ThemeMode.DARK) { Home(graph, Settings(onboarded = true), true, null) } }
        rule.onNodeWithText("제어").performClick(); rule.waitForIdle(); rule.onNodeWithText("지금 모두 멈추기").assertIsDisplayed(); shot("control")
        rule.onNodeWithText("작업").performClick(); rule.waitForIdle(); shot("tasks"); rule.onNodeWithText("기억").performClick(); rule.waitForIdle(); shot("memory")
    }

    @Test @Config(qualifiers = "w384dp-h920dp-xhdpi") fun onboarding() {
        rule.setContent { ItachiTheme(ThemeMode.LIGHT) { Onboarding(graph) } }; rule.onNodeWithText("시작하기").assertExists(); shot("onboarding")
    }

    @Test @Config(qualifiers = "w900dp-h400dp-xhdpi") fun coreStates() {
        rule.setContent { ItachiTheme(ThemeMode.DARK) { Surface { androidx.compose.foundation.layout.Column {
            CoreStyle.entries.forEach { st -> Row { listOf(CoreState.IDLE, CoreState.LISTENING, CoreState.ADVANCED, CoreState.WAITING, CoreState.DONE).forEach { OpticalCore(it, st, true, Modifier.size(170.dp), 0.5f) } } }
        } } } }
        shot("core")
    }
}
