package com.itachi.mobile.ui

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.itachi.mobile.ItachiApp
import com.itachi.mobile.MainActivity
import com.itachi.mobile.R
import com.itachi.mobile.avie.OpticalCore
import com.itachi.mobile.avie.coreState
import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.data.Settings
import com.itachi.mobile.voice.VoiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Bottom sheet over the current app, opened from the floating core, tile, widget or the assistant gesture. */
class QuickActivity : ComponentActivity() {
    private val graph get() = (application as ItachiApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val s by graph.settings.flow.collectAsStateWithLifecycle(Settings())
            val voice by graph.voice.state.collectAsStateWithLifecycle()
            val phase by graph.cortex.phase.collectAsStateWithLifecycle()
            val online by graph.online.collectAsStateWithLifecycle()
            var heard by remember { mutableStateOf<String?>(null) }
            var reply by remember { mutableStateOf<String?>(null) }
            var asking by remember { mutableStateOf(false) }
            val listen = {
                heard = null; reply = null; asking = false
                graph.talk { said ->
                    val plan = graph.cortex.parse(said)
                    if (plan.any(::needsOtherApp)) {
                        // Step aside first, so the command sees the app underneath and not this sheet.
                        finish()
                        graph.scope.launch { delay(600); graph.cortex.submit(said, Origin.OWNER_VOICE) }
                    } else {
                        heard = said
                        lifecycleScope.launch {
                            val id = java.util.concurrent.atomic.AtomicReference<String>()
                            launch {
                                val r = graph.cortex.replies.first { it.taskId == id.get() }
                                reply = r.text
                                if (r.status == TaskStatus.SUCCEEDED) { delay(6000); graph.voice.state.first { it !is VoiceState.Speaking }; if (!asking && reply == r.text) finish() }
                            }
                            launch { graph.db.tasks().observe().first { l -> l.any { it.id == id.get() && it.status == TaskStatus.WAITING_FOR_APPROVAL } }; asking = true }
                            kotlinx.coroutines.yield()
                            id.set(graph.cortex.submit(said, Origin.OWNER_VOICE))
                        }
                    }
                }
            }
            LaunchedEffect(Unit) { listen() }
            ItachiTheme(s.theme) {
                Box(Modifier.fillMaxSize().clickable(null, null, onClickLabel = "닫기") { finish() }, Alignment.BottomCenter) {
                    Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).clickable(null, null) { }, MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
                        Row(Modifier.padding(18.dp), Arrangement.spacedBy(16.dp)) {
                            OpticalCore(coreState(phase, voice, online), s.coreStyle, s.reducedMotion, Modifier.size(72.dp), (voice as? VoiceState.Listening)?.level ?: 0f)
                            Column(Modifier.weight(1f).heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                                when (val v = voice) {
                                    is VoiceState.Listening -> Text(v.partial.ifEmpty { "듣고 있습니다" }, style = MaterialTheme.typography.titleMedium)
                                    is VoiceState.Problem -> Text(v.message, color = MaterialTheme.colorScheme.error)
                                    else -> { heard?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }; reply?.let { Text(it) } }
                                }
                                if (asking && reply == null) Text("ITACHI에서 내용을 확인하고 승인해 주세요.", color = MaterialTheme.colorScheme.error)
                                if (voice !is VoiceState.Listening) Row(Modifier.padding(top = 8.dp)) {
                                    Button({ if (graph.voice.hasMicrophone() && !asking) listen() else { startActivity(Intent(this@QuickActivity, MainActivity::class.java)); finish() } }) { Text(if (asking) "확인하기" else if (graph.voice.hasMicrophone()) "다시 말하기" else "ITACHI 열기") }
                                    TextButton({ finish() }) { Text("닫기") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun needsOtherApp(c: Command) = when (c) {
        is Command.Navigate, is Command.Scroll, is Command.Tap, is Command.TypeText, is Command.Locate, Command.ReadScreen, Command.CaptureScreen -> true
        else -> false
    }

    override fun onStop() { super.onStop(); graph.voice.stopListening(); if (!isChangingConfigurations) finish() }
}

private fun quick(c: Context) = Intent(c, QuickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

class TalkTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() = unlockAndRun {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, quick(this), PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(quick(this))
    }
}

class TalkWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val v = RemoteViews(context.packageName, R.layout.widget)
        v.setOnClickPendingIntent(R.id.widget_talk, PendingIntent.getActivity(context, 3, quick(context), PendingIntent.FLAG_IMMUTABLE))
        v.setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(context, 4, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        manager.updateAppWidget(ids, v)
    }
}
