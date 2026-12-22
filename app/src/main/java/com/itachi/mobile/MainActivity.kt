package com.itachi.mobile

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.itachi.mobile.data.Settings
import com.itachi.mobile.ui.Home
import com.itachi.mobile.ui.ItachiTheme
import com.itachi.mobile.ui.Onboarding
import com.itachi.mobile.ui.isDark

class MainActivity : ComponentActivity() {
    private val graph get() = (application as ItachiApp).graph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) shared(intent)
        setContent {
            // Null until read from disk, so the wrong first screen never flashes.
            val s by produceState<Settings?>(null) { graph.settings.flow.collect { value = it } }
            val settings = s ?: return@setContent
            val hinge by produceState<FoldingFeature?>(null) {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                    value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating && it.orientation == FoldingFeature.Orientation.VERTICAL }
                }
            }
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
            }
            ItachiTheme(settings.theme) {
                if (settings.onboarded) {
                    val ready by graph.ready.collectAsStateWithLifecycle()
                    Home(graph, settings, ready, hinge?.bounds)
                } else Onboarding(graph)
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); shared(intent) }

    /** Text from the share sheet is kept as a note. It is content, not a command, so it is never parsed. */
    private fun shared(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        i.getStringExtra(Intent.EXTRA_TEXT)?.take(4000)?.let { graph.draft.value = it }
        i.action = null
    }

    override fun onStop() {
        super.onStop()
        // The microphone never stays open behind another app.
        if (!isChangingConfigurations) graph.voice.stopListening()
    }
}
