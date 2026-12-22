package com.itachi.mobile.avie

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.itachi.mobile.cortex.Phase
import com.itachi.mobile.data.CoreStyle
import com.itachi.mobile.voice.VoiceState

enum class CoreState(val label: String, val degPerSec: Float) {
    IDLE("대기 중", 0f), LISTENING("듣는 중", 20f), THINKING("생각하는 중", 90f), ADVANCED("AI에게 묻는 중", 150f),
    SPEAKING("말하는 중", 12f), EXECUTING("실행 중", 60f), WAITING("승인을 기다리는 중", 0f), DONE("확인 완료", 0f),
    ERROR("확인이 필요함", 0f), OFFLINE("오프라인 대기", 0f),
}

fun coreState(phase: Phase, voice: VoiceState, online: Boolean): CoreState = when {
    voice is VoiceState.Listening -> CoreState.LISTENING
    phase == Phase.THINKING -> CoreState.THINKING
    phase == Phase.ADVANCED -> CoreState.ADVANCED
    phase == Phase.EXECUTING -> CoreState.EXECUTING
    voice is VoiceState.Speaking -> CoreState.SPEAKING
    phase == Phase.WAITING -> CoreState.WAITING
    phase == Phase.ERROR || voice is VoiceState.Problem -> CoreState.ERROR
    phase == Phase.DONE -> CoreState.DONE
    !online -> CoreState.OFFLINE
    else -> CoreState.IDLE
}

/** The advanced form appears only while a cloud model request is really in flight ([CoreState.ADVANCED]). */
@Composable
fun OpticalCore(state: CoreState, style: CoreStyle, reducedMotion: Boolean, modifier: Modifier = Modifier, level: Float = 0f) {
    val advanced by animateFloatAsState(if (state == CoreState.ADVANCED) 1f else 0f, if (reducedMotion) snap() else tween(700, easing = FastOutSlowInEasing), label = "form")
    val open by animateFloatAsState(
        when (state) { CoreState.LISTENING -> 1.12f + level * 0.25f; CoreState.OFFLINE -> 0.8f; CoreState.THINKING, CoreState.ADVANCED -> 0.85f; else -> 1f },
        if (reducedMotion) snap() else tween(140), label = "pupil",
    )
    val iris by animateColorAsState(if (state == CoreState.OFFLINE) Color(0xFF6B6167) else Color(0xFFC4122F), tween(if (reducedMotion) 0 else 400), label = "iris")

    var angle by remember { mutableFloatStateOf(0f) }
    // No frames are requested while the core is still.
    if (!reducedMotion && state.degPerSec > 0f) LaunchedEffect(state) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now -> angle = (angle + state.degPerSec * (now - last) / 1e9f) % 360f; last = now }
    }

    val path = remember { Path() }
    Canvas(modifier.semantics { contentDescription = "ITACHI, ${state.label}" }) { drawCore(path, state, style, iris, advanced, open, angle, level) }
}

private fun DrawScope.drawCore(path: Path, state: CoreState, style: CoreStyle, iris: Color, advanced: Float, open: Float, angle: Float, level: Float) {
    val r = size.minDimension / 2 * 0.86f
    val ink = Color(0xFF0D0809)
    drawCircle(Brush.radialGradient(0f to lerp(iris, Color.White, 0.10f), 0.55f to iris, 1f to lerp(iris, ink, 0.55f), center = center, radius = r), r)
    drawCircle(ink, r, style = Stroke(r * 0.07f))
    val original = style == CoreStyle.ORIGINAL
    if (!original) drawCircle(ink.copy(alpha = 0.55f * (1 - advanced)), r * 0.6f, style = Stroke(r * 0.018f))
    val count = if (original) 6 else 3
    rotate(angle) {
        for (i in 0 until count) {
            val p = OpticalGeometry.mark(i, count, if (original) advanced * 0.45f else advanced, original)
            path.rewind()
            path.moveTo(center.x + p[0] * r, center.y + p[1] * r)
            for (k in 1 until p.size / 2) path.lineTo(center.x + p[k * 2] * r, center.y + p[k * 2 + 1] * r)
            path.close()
            drawPath(path, ink)
        }
    }
    drawCircle(ink, r * 0.2f * open)
    if (advanced > 0f) drawCircle(iris, r * 0.085f * advanced)

    val rim = r * 1.09f; val w = r * 0.035f
    val box = Offset(center.x - rim, center.y - rim); val sz = androidx.compose.ui.geometry.Size(rim * 2, rim * 2)
    when (state) {
        CoreState.LISTENING -> drawCircle(iris.copy(alpha = 0.35f + 0.6f * level), rim, style = Stroke(w * (0.6f + level)))
        CoreState.EXECUTING, CoreState.THINKING, CoreState.ADVANCED -> drawArc(iris, angle * 1.5f, 80f, false, box, sz, style = Stroke(w, cap = StrokeCap.Round))
        CoreState.WAITING -> for (i in 0 until 12) drawArc(Color(0xFFD9A441), i * 30f, 14f, false, box, sz, style = Stroke(w, cap = StrokeCap.Round))
        CoreState.DONE -> drawCircle(Color(0xFF5FA287), rim, style = Stroke(w))
        CoreState.ERROR -> drawArc(Color(0xFFD9A441), 120f, 300f, false, box, sz, style = Stroke(w, cap = StrokeCap.Round))
        else -> Unit
    }
}

private fun lerp(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)
