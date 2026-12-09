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
 * After a ringer button action: a glass pill by the key with the three modes (sound, vibrate, silent) in the
 * ColorOS style, the blue circle sliding from the old mode to the new one. Not touchable; fades on its own.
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
        // Pressed again while showing: the circle carries on from where it is, the pill stays up.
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
            val cell = 62f * dp; val pad = 6f * dp
            val pwid = cell * 3 + pad * 2; val phgt = cell + pad * 2
            // Appears with a little spring, sliding out from the key; fades at the end.
            vis = appearFrom + (1f - appearFrom) * back(seg(t, 0f, 260f))
            val fade = 1f - seg(t, TOTAL - 250f, TOTAL)
            val gap = 14f * dp
            val slide = (1f - vis) * -24f * dp
            var cx = ax + nx * (gap + pwid / 2f + slide); var cy = ay + ny * (gap + phgt / 2f + slide)
            val m = 10f * dp
            cx = cx.coerceIn(pwid / 2f + m, w - pwid / 2f - m); cy = cy.coerceIn(phgt / 2f + m, h - phgt / 2f - m)
            val a = (vis.coerceIn(0f, 1f)) * fade
            if (a <= 0f) return
            val sc = 0.85f + 0.15f * vis
            c.save(); c.translate(cx, cy); c.scale(sc, sc)
            // Dark glass, a hairline edge.
            rect.set(-pwid / 2f, -phgt / 2f, pwid / 2f, phgt / 2f)
            fill.color = alpha(0xF02A2B31.toInt(), a)
            c.drawRoundRect(rect, phgt / 2f, phgt / 2f, fill)
            line.strokeWidth = 1f * dp; line.color = alpha(0x22FFFFFF, a)
            c.drawRoundRect(rect, phgt / 2f, phgt / 2f, line)
            // The blue circle slides to the new mode, overshooting a touch.
            pos = from + (to - from) * back(seg(t, 120f, 470f))
            val slotX = { i: Float -> -pwid / 2f + pad + cell / 2f + i * cell }
            fill.color = alpha(0xFF5D79F7.toInt(), a)
            c.drawCircle(slotX(pos), 0f, cell / 2f - 2f * dp, fill)
            for (i in 0..2) {
                // White when the circle is over it, grey otherwise.
                val near = (1f - kotlin.math.abs(pos - i) * 1.6f).coerceIn(0f, 1f)
                val col = android.graphics.Color.rgb((0x9A + (0xFF - 0x9A) * near).toInt(), (0x9B + (0xFF - 0x9B) * near).toInt(), (0xA0 + (0xFF - 0xA0) * near).toInt())
                icon(c, i, slotX(i.toFloat()), 0f, 26f * dp, alpha(col or 0xFF000000.toInt(), a))
            }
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
