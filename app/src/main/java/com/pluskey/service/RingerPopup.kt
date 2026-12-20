package com.pluskey.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.core.graphics.PathParser
import kotlin.math.pow

/**
 * After a ringer button action: the new mode's ColorOS-style icon (sound, vibrate, silent) in a blue circle by
 * the key, swapping from the old one. Not touchable; goes back into the key on its own.
 */
class RingerPopup(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: PopView? = null
    private var anim: ValueAnimator? = null

    /** [from] and [to] are slots: 0 sound, 1 vibrate, 2 silent. Safe to call from any thread. */
    fun show(from: Int, to: Int) = android.os.Handler(android.os.Looper.getMainLooper()).post { showNow(from, to) }

    private fun showNow(from: Int, to: Int) {
        val v = view ?: PopView(ctx).also { nv ->
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                title = "PlusKey ringer"
            }
            if (runCatching { wm.addView(nv, lp) }.isFailure) return
            view = nv
        }
        // Pressed again while showing: it stays up and swaps from the icon it shows now.
        val already = anim?.isRunning == true
        v.from = if (already) v.pos else from.toFloat()
        v.to = to.toFloat()
        v.appearFrom = if (already) v.vis else 0f
        anim?.let { it.removeAllListeners(); it.cancel() }
        anim = ValueAnimator.ofFloat(0f, TOTAL).apply {
            duration = TOTAL.toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { v.t = it.animatedValue as Float; v.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { remove() }
            })
            start()
        }
    }

    fun remove() {
        anim?.let { it.removeAllListeners(); it.cancel() }; anim = null
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    private companion object {
        const val TOTAL = 1950f

        fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        fun easeOut(x: Float) = 1f - (1f - x).pow(3)
        fun back(x: Float): Float { val c1 = 1.4f; val c3 = c1 + 1f; return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2) }
        fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or (((c ushr 24) * a.coerceIn(0f, 1f)).toInt() shl 24)

        // ColorOS-style icons on a 24-unit grid: a rounded bell, and a phone with its camera dot and bar cut out.
        const val BELL = "M12,2.5c0.83,0 1.5,0.67 1.5,1.5v0.6c2.87,0.68 5,3.25 5,6.32v4.58l1.46,1.83c0.39,0.49 0.04,1.17 -0.58,1.17H4.62" +
            "c-0.62,0 -0.97,-0.68 -0.58,-1.17L5.5,15.5v-4.58c0,-3.07 2.13,-5.64 5,-6.32V4c0,-0.83 0.67,-1.5 1.5,-1.5z" +
            "M9.8,19.9h4.4c0,1.2 -0.98,2.1 -2.2,2.1s-2.2,-0.9 -2.2,-2.1z"
        const val PHONE = "M9.2,3h5.6c1.22,0 2.2,0.98 2.2,2.2v13.6c0,1.22 -0.98,2.2 -2.2,2.2H9.2C7.98,21 7,20.02 7,18.8V5.2C7,3.98 7.98,3 9.2,3z" +
            "M12,4.6a0.75,0.75 0,1 0,0.01 0z" +
            "M10.8,17.9h2.4a0.45,0.45 0,0 1,0 0.9h-2.4a0.45,0.45 0,0 1,0 -0.9z"
        const val BUZZ = "M4.6,8.2l-1.6,1.9l1.6,1.9l-1.6,1.9l1.6,1.9M19.4,8.2l1.6,1.9l-1.6,1.9l1.6,1.9l-1.6,1.9"
    }

    private class PopView(ctx: Context) : View(ctx) {
        var t = 0f
        var from = 0f; var to = 0f; var appearFrom = 0f
        var pos = 0f; var vis = 0f
        private val dp = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val bell: Path = PathParser.createPathFromPathData(BELL)
        private val phone: Path = PathParser.createPathFromPathData(PHONE).apply { fillType = Path.FillType.EVEN_ODD }
        private val buzz: Path = PathParser.createPathFromPathData(BUZZ)
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // Where the key is on screen, and which way is "into the screen" from it (the key stays on the same
            // physical edge when the screen turns; the pill itself always stays upright).
            val k = KeyGlow.keyY()
            val ax: Float; val ay: Float; val nx: Float; val ny: Float
            when (display?.rotation ?: android.view.Surface.ROTATION_0) {
                android.view.Surface.ROTATION_90 -> { ax = w * k; ay = h; nx = 0f; ny = -1f }
                android.view.Surface.ROTATION_270 -> { ax = w - w * k; ay = 0f; nx = 0f; ny = 1f }
                android.view.Surface.ROTATION_180 -> { ax = w; ay = h - h * k; nx = -1f; ny = 0f }
                else -> { ax = 0f; ay = h * k; nx = 1f; ny = 0f }
            }
            val r = 28f * dp
            // Grows out of the key with a spring, popping out to just beside it; at the end it shrinks back in.
            vis = appearFrom + (1f - appearFrom) * back(seg(t, 0f, 380f))
            val shrink = (seg(t, TOTAL - 320f, TOTAL)).let { it * it }
            val grow = vis * (1f - shrink)
            val gap = 14f * dp
            var cx = ax + nx * (gap + r) * grow; var cy = ay + ny * (gap + r) * grow
            val m = 10f * dp
            cx = cx.coerceIn(r + m, w - r - m); cy = cy.coerceIn(r + m, h - r - m)
            val a = (grow * 3f).coerceIn(0f, 1f)
            if (grow <= 0.001f) return
            c.save(); c.translate(cx, cy); c.scale(grow, grow)
            // Just the mode: a blue circle with its white icon. On a change the old icon shrinks away as the new one pops in.
            fill.color = alpha(0x55000000, a); c.drawCircle(0f, 1.5f * dp, r + 1.5f * dp, fill)
            fill.color = alpha(0xFF5D79F7.toInt(), a); c.drawCircle(0f, 0f, r, fill)
            val swap = seg(t, 60f, 360f)
            pos = if (swap >= 0.5f) to else from
            val oldK = 1f - easeOut((swap * 2f).coerceAtMost(1f))
            val newK = if (from == to) 1f else back(((swap - 0.5f) * 2f).coerceIn(0f, 1f))
            if (from != to && oldK > 0f) icon(c, from.toInt(), 0f, 0f, 26f * dp * oldK, alpha(0xFFFFFFFF.toInt(), a * oldK))
            if (newK > 0f) icon(c, to.toInt(), 0f, 0f, 26f * dp * newK, alpha(0xFFFFFFFF.toInt(), a))
            c.restore()
        }

        private fun icon(c: Canvas, which: Int, x: Float, y: Float, size: Float, color: Int) {
            c.save(); c.translate(x - size / 2f, y - size / 2f); c.scale(size / 24f, size / 24f)
            fill.color = color; line.color = color
            when (which) {
                0 -> c.drawPath(bell, fill)
                1 -> { c.drawPath(phone, fill); line.strokeWidth = 1.5f; c.drawPath(buzz, line) }
                else -> {
                    // Bell with a slash, a clear gap cut either side of the slash.
                    val l = c.saveLayer(-2f, -2f, 26f, 26f, null)
                    c.drawPath(bell, fill)
                    clear.strokeWidth = 4.2f; c.drawLine(4.2f, 3.6f, 19.8f, 20.4f, clear)
                    line.strokeWidth = 1.6f; c.drawLine(4.2f, 3.6f, 19.8f, 20.4f, line)
                    c.restoreToCount(l)
                }
            }
            c.restore()
        }
    }
}
