package com.itachi.mobile.avie

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import com.itachi.mobile.MainActivity
import com.itachi.mobile.core.TaskStatus
import kotlinx.coroutines.delay
import kotlin.math.hypot
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.itachi.mobile.ItachiApp
import com.itachi.mobile.R
import com.itachi.mobile.core.Origin
import com.itachi.mobile.data.Settings as AppSettings
import com.itachi.mobile.predict.Notify
import com.itachi.mobile.ui.ItachiTheme
import com.itachi.mobile.ui.QuickActivity
import com.itachi.mobile.vision.ScreenCapture
import com.itachi.mobile.voice.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The floating core. Drag to move, tap for choices. Hide from the menu, the notification or the app. */
class OverlayService : LifecycleService(), SavedStateRegistryOwner {
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    private var view: ComposeView? = null

    override fun onCreate() { saved.performAttach(); saved.performRestore(Bundle()); super.onCreate() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val hide = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(HIDE), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, Notify.SERVICE).setSmallIcon(R.drawable.ic_core).setContentTitle("ITACHI가 화면 위에 떠 있습니다")
            .setContentText("듣고 있지 않습니다. 누를 때만 동작합니다.").setOngoing(true).addAction(0, "숨기기", hide).build()
        startForeground(42, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        if (intent?.action == HIDE || !Settings.canDrawOverlays(this)) stopSelf() else if (view == null) show()
        return START_NOT_STICKY
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun show() {
        val wm = getSystemService(WindowManager::class.java)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = resources.displayMetrics.heightPixels / 3 }
        val graph = (application as ItachiApp).graph
        val v = ComposeView(this).apply { setViewTreeLifecycleOwner(this@OverlayService); setViewTreeSavedStateRegistryOwner(this@OverlayService) }
        v.setContent {
            val s by graph.settings.flow.collectAsStateWithLifecycle(AppSettings())
            val phase by graph.cortex.phase.collectAsStateWithLifecycle()
            val voice by graph.voice.state.collectAsStateWithLifecycle()
            val seeing by ScreenCapture.active.collectAsStateWithLifecycle()
            val answer by graph.outside.collectAsStateWithLifecycle()
            var open by remember { mutableStateOf(false) }
            val grab = remember { FloatArray(4) }
            var dragging by remember { mutableStateOf(false) }
            val slop = remember { ViewConfiguration.get(this).scaledTouchSlop }
            val state = coreState(phase, voice, true)
            LaunchedEffect(answer) { if (answer != null && answer?.status != TaskStatus.WAITING_FOR_APPROVAL) { delay(12_000); graph.outside.value = null } }
            ItachiTheme(s.theme) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(60.dp)
                            .semantics { onClick("ITACHI 메뉴 열기") { open = !open; true } }
                            // Screen coordinates: the window moves under the finger, so local ones would jitter.
                            .pointerInteropFilter { e ->
                                when (e.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> { grab[0] = e.rawX - lp.x; grab[1] = e.rawY - lp.y; grab[2] = e.rawX; grab[3] = e.rawY; dragging = false }
                                    MotionEvent.ACTION_MOVE -> {
                                        if (hypot(e.rawX - grab[2], e.rawY - grab[3]) > slop) dragging = true
                                        if (dragging && v.isAttachedToWindow) {
                                            val m = resources.displayMetrics
                                            lp.x = (e.rawX - grab[0]).toInt().coerceIn(0, (m.widthPixels - v.width).coerceAtLeast(0))
                                            lp.y = (e.rawY - grab[1]).toInt().coerceIn(0, (m.heightPixels - v.height).coerceAtLeast(0))
                                            wm.updateViewLayout(v, lp)
                                        }
                                    }
                                    MotionEvent.ACTION_UP -> if (!dragging) open = !open
                                }
                                true
                            }
                    ) {
                        OpticalCore(state, s.coreStyle, s.reducedMotion, Modifier.size(60.dp), (voice as? VoiceState.Listening)?.level ?: 0f)
                        if (seeing) Text("화면 보는 중", Modifier.align(Alignment.BottomCenter).background(Color(0xFFC4122F), RoundedCornerShape(4.dp)).padding(2.dp), Color.White)
                    }
                    answer?.takeIf { !open }?.let { a ->
                        Column(Modifier.widthIn(max = 260.dp).background(Color(0xF2171113), RoundedCornerShape(16.dp)).padding(12.dp)) {
                            Text(a.text, Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), Color(0xFFF1E9E2), style = MaterialTheme.typography.bodyMedium)
                            Row {
                                if (a.status == TaskStatus.WAITING_FOR_APPROVAL) TextButton({
                                    graph.outside.value = null
                                    startActivity(Intent(this@OverlayService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }) { Text("확인하기") }
                                TextButton({ graph.outside.value = null }) { Text("닫기") }
                            }
                        }
                    }
                    if (open) Row(Modifier.background(Color(0xF2171113), RoundedCornerShape(24.dp)).padding(horizontal = 4.dp)) {
                        fun act(f: () -> Unit) = { open = false; f() }
                        TextButton(act { startActivity(Intent(this@OverlayService, QuickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("말하기", color = Color(0xFFF1E9E2)) }
                        TextButton(act { graph.cortex.submit("화면 읽어 줘", Origin.OWNER_TEXT) }) { Text("읽기", color = Color(0xFFF1E9E2)) }
                        TextButton(act { stopSelf() }) { Text("숨기기", color = Color(0xFFF1E9E2)) }
                    }
                }
            }
        }
        wm.addView(v, lp); view = v; showing.value = true
    }

    override fun onDestroy() {
        view?.let { getSystemService(WindowManager::class.java).removeViewImmediate(it) }; view = null; showing.value = false
        super.onDestroy()
    }

    companion object {
        private const val HIDE = "hide"
        private val showing = MutableStateFlow(false)
        val visible: StateFlow<Boolean> = showing
        fun show(c: Context) = c.startForegroundService(Intent(c, OverlayService::class.java))
        fun hide(c: Context) = c.stopService(Intent(c, OverlayService::class.java))
    }
}
