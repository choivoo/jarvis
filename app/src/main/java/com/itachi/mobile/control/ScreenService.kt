package com.itachi.mobile.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Screen help the owner switches on in system settings. It never reacts to events by itself:
 * the tree is read only while a command that needs it is running.
 */
class ScreenService : AccessibilityService() {
    data class Target(val label: String, val rank: Int, val node: AccessibilityNodeInfo, val click: AccessibilityNodeInfo?) {
        val bounds: Rect get() = Rect().also { (click ?: node).getBoundsInScreen(it) }
    }

    sealed interface Find {
        data class One(val target: Target) : Find
        data class Many(val count: Int) : Find
        data object None : Find
    }

    override fun onServiceConnected() { live.value = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { live.value = null; return super.onUnbind(intent) }
    override fun onDestroy() { live.value = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** The app window the owner is looking at. With ITACHI in split screen, that is the other app. */
    fun surface(): AccessibilityNodeInfo? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { w -> w.root?.let { w to it } }
        val others = apps.filter { it.second.packageName != packageName }
        val pool = others.ifEmpty { apps }
        return (pool.find { it.first.isFocused } ?: pool.find { it.first.isActive } ?: pool.firstOrNull())?.second ?: rootInActiveWindow
    }

    fun foregroundPackage(): String? = surface()?.packageName?.toString()

    /** Packages of all visible app windows, for checking launches in split screen. */
    fun visiblePackages(): Set<String> =
        windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root?.packageName?.toString() }.toSet()

    private fun nodes(root: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        root?.let { stack.add(it) }
        var n = 0
        while (stack.isNotEmpty() && n++ < 3000) {
            val node = stack.removeLast()
            if (!node.isVisibleToUser) continue
            yield(node)
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.add(it) }
        }
    }

    fun visibleText(limit: Int = 4000): List<String> {
        val out = LinkedHashSet<String>()
        var size = 0
        for (n in nodes(surface())) {
            if (n.isPassword) continue
            val t = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && out.add(t)) { size += t.length; if (size > limit) break }
        }
        return out.toList()
    }

    /** Changes whenever text, position or checked state on the surface changes. */
    fun fingerprint(): Int {
        var h = 17
        val r = Rect()
        for (n in nodes(surface())) {
            n.getBoundsInScreen(r)
            h = 31 * h + r.hashCode()
            h = 31 * h + (n.text?.toString().hashCode())
            h = 31 * h + (n.contentDescription?.toString().hashCode())
            @Suppress("DEPRECATION")
            h = 31 * h + (if (n.isChecked) 1 else 0) + (if (n.isSelected) 2 else 0)
        }
        return h
    }

    suspend fun changedFrom(before: Int, timeoutMs: Long = 2500): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { delay(120); if (fingerprint() != before) return true }
        return false
    }

    fun find(label: String): Find {
        val want = norm(label)
        val hits = nodes(surface()).mapNotNull { n ->
            if (n.isPassword) return@mapNotNull null
            val text = norm((n.text ?: "").toString()); val desc = norm((n.contentDescription ?: "").toString())
            val rank = maxOf(rank(text, want), rank(desc, want))
            if (rank == 0) null else Target(label, rank, n, generateSequence(n) { it.parent }.take(6).firstOrNull { it.isClickable && it.isEnabled })
        }.toList()
        val best = hits.maxOfOrNull { it.rank } ?: return Find.None
        val top = hits.filter { it.rank == best }.distinctBy { it.bounds.toShortString() }
        return if (top.size == 1) Find.One(top[0]) else Find.Many(top.size)
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun rank(have: String, want: String) = when {
        want.isEmpty() || have.isEmpty() -> 0
        have == want -> 3
        have.startsWith(want) -> 2
        have.contains(want) && have.length <= want.length * 4 -> 1
        else -> 0
    }

    /** One attempt only. A click that cannot be confirmed is reported, never repeated. */
    suspend fun tap(t: Target): Boolean {
        t.click?.let { return it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        val b = t.bounds
        val path = Path().apply { moveTo(b.exactCenterX(), b.exactCenterY()) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        return suspendCancellableCoroutine { cont ->
            val sent = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
            if (!sent && cont.isActive) cont.resume(false)
        }
    }

    /** The largest area that can still move that way. Null at the end of a list or while a screen is loading. */
    fun scrollArea(down: Boolean): AccessibilityNodeInfo? {
        val action = if (down) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD
        return nodes(surface()).filter { action in it.actionList }.maxByOrNull { n -> Rect().also(n::getBoundsInScreen).let { it.width() * it.height() } }
    }

    fun scroll(area: AccessibilityNodeInfo, down: Boolean): Boolean =
        area.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    sealed interface TypeOutcome { data object Ok : TypeOutcome; data object NoField : TypeOutcome; data object Password : TypeOutcome; data object Unconfirmed : TypeOutcome }

    suspend fun type(text: String): TypeOutcome {
        val field = surface()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: nodes(surface()).filter { it.isEditable }.toList().singleOrNull() ?: return TypeOutcome.NoField
        if (field.isPassword) return TypeOutcome.Password
        val existing = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val wanted = existing + text
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, wanted) })
        repeat(10) { delay(120); field.refresh(); if (field.text?.toString()?.contains(text) == true) return TypeOutcome.Ok }
        return TypeOutcome.Unconfirmed
    }

    /** Draws a ring around an observed control. Uses the accessibility overlay layer and never takes touches. */
    suspend fun highlight(bounds: Rect, ms: Long) {
        val wm = getSystemService(WindowManager::class.java)
        val view = RingView(this, bounds)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        wm.addView(view, lp)
        try { delay(ms) } finally { wm.removeViewImmediate(view) }
    }

    @SuppressLint("ViewConstructor")
    private class RingView(context: Context, private val target: Rect) : View(context) {
        private val d = resources.displayMetrics.density
        private val dim = Paint().apply { color = 0x66000000 }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = 0xFFE0243F.toInt() }
        private val hole = Path()
        override fun onDraw(canvas: Canvas) {
            val at = IntArray(2).also(::getLocationOnScreen)
            val l = target.left - at[0] - 6 * d; val t = target.top - at[1] - 6 * d
            val r = target.right - at[0] + 6 * d; val b = target.bottom - at[1] + 6 * d
            hole.reset(); hole.addRoundRect(l, t, r, b, 12 * d, 12 * d, Path.Direction.CW)
            canvas.save(); canvas.clipOutPath(hole); canvas.drawPaint(dim); canvas.restore()
            canvas.drawPath(hole, ring)
        }
    }

    companion object {
        private val live = MutableStateFlow<ScreenService?>(null)
        val instance: StateFlow<ScreenService?> = live
    }
}
