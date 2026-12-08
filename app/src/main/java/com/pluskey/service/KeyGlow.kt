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
        fun keyY(look: Look = Store.current.look) = look.lightPosK.coerceIn(0, 1000) / 1000f

        /** Unsaved settings shown while a slider is being dragged on the Look page. */
        @Volatile var draft: Look? = null
        /** The running overlay, so the Look page can show the light on the real edge while adjusting it. */
        @Volatile var active: KeyGlow? = null

        /** Redraws the light if it is showing (after [draft] changes). */
        fun refresh() { active?.view?.invalidate() }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun a(c: Int, alpha: Float) = (c and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

        /** Draws the light at [level] (0..1) on a w×h canvas. Shared by the overlay and the Look page preview. */
        fun paint(canvas: Canvas, w: Float, h: Float, level: Float, look: Look) {
            if (level <= 0.001f || look.lightIntensity <= 0) return
            val color = (if (look.lightAccent) look.accent else look.lightColor).toInt()
            val cy = h * keyY(look)
            // The source is a strip along the edge as long as the key, lit evenly along its length;
            // the light falls off with the distance from that strip, so it reads as the key glowing.
            val half = h * look.lightKey.coerceIn(5, 400) / 1000f / 2f
            val reach = w * look.lightReach.coerceIn(3, 150) / 100f * (0.85f + 0.15f * level)
            val peak = look.lightIntensity.coerceIn(0, 100) / 100f * 0.9f * level
            // Brightness falls off as (1 - d)^p: a higher fade gives a steeper drop away from the key.
            val p = 1f + look.lightFade.coerceIn(0, 100) / 100f * 5f
            val n = 10
            val stops = FloatArray(n) { it / (n - 1f) }
            val colors = IntArray(n) { a(color, peak * (1f - stops[it]).pow(p)) }
            val top = cy - half; val bottom = cy + half
            // Along the strip: straight out from the edge.
            paint.shader = android.graphics.LinearGradient(0f, 0f, reach, 0f, colors, stops, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, top, reach, bottom, paint)
            // Past each end: rounded, the same falloff measured from the end of the strip.
            paint.shader = RadialGradient(0f, top, reach, colors, stops, Shader.TileMode.CLAMP)
            canvas.save(); canvas.clipRect(0f, top - reach, reach, top); canvas.drawCircle(0f, top, reach, paint); canvas.restore()
            paint.shader = RadialGradient(0f, bottom, reach, colors, stops, Shader.TileMode.CLAMP)
            canvas.save(); canvas.clipRect(0f, bottom, reach, bottom + reach); canvas.drawCircle(0f, bottom, reach, paint); canvas.restore()
            // A thin bright line right on the edge, the length of the key.
            val line = w * 0.012f
            paint.shader = android.graphics.LinearGradient(0f, 0f, line, 0f,
                intArrayOf(a(0xFFFFFFFF.toInt(), 0.45f * peak), a(color, 0f)), null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(-line, top, line, bottom, line, line, paint)
        }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: GlowView? = null
    private var held = false

    init { active = this }

    /** Keeps the light on (Look page "Show on the edge") until called with false. */
    fun hold(on: Boolean) {
        held = on
        if (on) { val v = view ?: runCatching { add() }.getOrNull() ?: return; v.invalidate(); animateTo(1f, 140) {} }
        else release()
    }
    private var anim: ValueAnimator? = null
    private var level = 0f

    fun press() {
        if (!Store.current.look.lightOn) return
        val v = view ?: runCatching { add() }.getOrNull() ?: return
        v.invalidate()
        animateTo(1f, 140) {}
    }

    fun release() {
        if (view == null || held) return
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
        override fun onDraw(canvas: Canvas) = paint(canvas, width.toFloat(), height.toFloat(), level, draft ?: Store.current.look)
    }
}
