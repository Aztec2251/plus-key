package com.pluskey.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.pluskey.model.Look
import com.pluskey.model.Store
import kotlin.math.pow

/**
 * A soft light that spreads from the Plus Key while it is held and fades when it is let go.
 * Drawn in an accessibility overlay: it never takes touches and needs no extra permission.
 * Its color, brightness, fade, size and position are set on the Look page.
 */
class KeyGlow(private val ctx: Context) {
    companion object {
        /** How far down the screen the Plus Key is, 0..1. */
        fun keyY(look: Look = Store.current.look) = look.lightPos.coerceIn(0, 100) / 100f

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun a(c: Int, alpha: Float) = (c and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

        /** Draws the light at [level] (0..1) on a w×h canvas. Shared by the overlay and the Look page preview. */
        fun paint(canvas: Canvas, w: Float, h: Float, level: Float, look: Look) {
            if (level <= 0.001f || look.lightIntensity <= 0) return
            val color = (if (look.lightAccent) look.accent else look.lightColor).toInt()
            val cy = h * keyY(look)
            val grow = 0.85f + 0.15f * level
            val rx = w * look.lightWidth.coerceIn(5, 150) / 100f * grow
            val ry = h * look.lightHeight.coerceIn(3, 80) / 100f * grow
            val peak = look.lightIntensity.coerceIn(0, 100) / 100f * 0.9f * level
            // Brightness falls off as (1 - t)^p: a higher fade gives a steeper drop away from the key.
            val p = 1f + look.lightFade.coerceIn(0, 100) / 100f * 5f
            val n = 10
            val stops = FloatArray(n) { it / (n - 1f) }
            val colors = IntArray(n) { a(color, peak * (1f - stops[it]).pow(p)) }
            canvas.save()
            canvas.scale(1f, ry / rx, 0f, cy)
            paint.shader = RadialGradient(0f, cy, rx, colors, stops, Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, cy, rx, paint)
            canvas.restore()
            // A thin bright sliver right at the edge, where the key is.
            val sr = w * 0.08f
            paint.shader = RadialGradient(0f, cy, sr,
                intArrayOf(a(0xFFFFFFFF.toInt(), 0.4f * peak), a(color, 0.35f * peak), a(color, 0f)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            canvas.save(); canvas.scale(0.35f, ry / rx * 1.2f, 0f, cy)
            canvas.drawCircle(0f, cy, sr, paint)
            canvas.restore()
        }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: GlowView? = null
    private var anim: ValueAnimator? = null
    private var level = 0f

    fun press() {
        if (!Store.current.look.lightOn) return
        val v = view ?: runCatching { add() }.getOrNull() ?: return
        v.invalidate()
        animateTo(1f, 140) {}
    }

    fun release() {
        if (view == null) return
        animateTo(0f, 420) { remove() }
    }

    private fun animateTo(target: Float, ms: Long, done: () -> Unit) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(level, target).apply {
            duration = ms
            interpolator = DecelerateInterpolator()
            addUpdateListener { level = it.animatedValue as Float; view?.level = level; view?.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) done() }
            })
            start()
        }
    }

    private fun add(): GlowView {
        val v = GlowView(ctx)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "PlusKey glow"
        }
        wm.addView(v, lp)
        view = v
        return v
    }

    fun remove() {
        anim?.cancel(); anim = null; level = 0f
        view?.let { runCatching { wm.removeView(it) } }
        view = null
    }

    private class GlowView(ctx: Context) : View(ctx) {
        var level = 0f
        override fun onDraw(canvas: Canvas) = paint(canvas, width.toFloat(), height.toFloat(), level, Store.current.look)
    }
}
