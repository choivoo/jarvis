package com.itachi.mobile.avie

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A mark is a curved spine with a width at every point. The two forms share that description, so
 * changing form bends and reshapes one outline; nothing is cross-faded. Radii are relative to the iris.
 */
object OpticalGeometry {
    const val SAMPLES = 40
    private class Spine(val r: Double, val a: Double, val w: Double)

    /** Comma-shaped mark riding a ring: round head, tail thinning along the ring. */
    private fun comma(t: Double): Spine {
        val head = 0.3
        val w = if (t < head) 0.135 * sqrt(1 - ((t - head) / head).pow(2)) else 0.135 * (0.5 + 0.5 * cos(PI * (t - head) / (1 - head))).pow(0.85)
        return Spine(0.6 + 0.10 * t * t, Math.toRadians(-13.0 + 75.0 * t), w)
    }

    /** Pinwheel blade: from near the pupil out to the rim, broad in the middle, pointed at the end. */
    private fun blade(t: Double): Spine =
        Spine(0.14 + 0.80 * t, Math.toRadians(-20.0 + 88.0 * t.pow(1.35)), 0.215 * sin(PI * t.pow(0.72)).coerceAtLeast(0.0))

    /** Original identity: a thin aperture leaf lying across the iris. */
    private fun leaf(t: Double): Spine =
        Spine(0.88 - 0.42 * t, Math.toRadians(-10.0 + 96.0 * t), 0.075 * sin(PI * t).coerceAtLeast(0.0) + 0.012)

    /**
     * Closed outline as x,y pairs.
     * @param advanced 0 standard form, 1 advanced form
     */
    fun mark(index: Int, count: Int, advanced: Float, original: Boolean): FloatArray {
        val m = advanced.toDouble().coerceIn(0.0, 1.0)
        val turn = 2 * PI * index / count - PI / 2
        val out = FloatArray(SAMPLES * 4)
        val pts = Array(SAMPLES) { i ->
            val t = i / (SAMPLES - 1.0)
            val a = if (original) leaf(t) else comma(t)
            val b = blade(t)
            val r = a.r + (b.r - a.r) * m; val ang = turn + a.a + (b.a - a.a) * m
            Triple(r * cos(ang), r * sin(ang), a.w + (b.w - a.w) * m)
        }
        for (i in 0 until SAMPLES) {
            val p = pts[(i - 1).coerceAtLeast(0)]; val n = pts[(i + 1).coerceAtMost(SAMPLES - 1)]
            val dx = n.first - p.first; val dy = n.second - p.second; val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-6)
            val nx = -dy / len; val ny = dx / len; val (x, y, w) = pts[i]
            val j = SAMPLES * 2 - 1 - i
            out[i * 2] = (x + nx * w).toFloat(); out[i * 2 + 1] = (y + ny * w).toFloat()
            out[j * 2] = (x - nx * w).toFloat(); out[j * 2 + 1] = (y - ny * w).toFloat()
        }
        return out
    }
}
