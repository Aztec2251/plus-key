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
import com.pluskey.model.Store

/**
 * A soft accent-colored light that spreads from the Plus Key while it is held and fades when it is
 * let go. Drawn in an accessibility overlay: it never takes touches and needs no extra permission.
 */
class KeyGlow(private val ctx: Context) {
    companion object {
        /** Where the Plus Key sits on the OnePlus 15: left edge, about a fifth of the way down. */
        const val KEY_Y = 0.2f
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: GlowView? = null
    private var anim: ValueAnimator? = null
    private var level = 0f

    fun press() {
        val v = view ?: runCatching { add() }.getOrNull() ?: return
        v.color = Store.current.look.accent.toInt()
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
        var color = 0xFFFF5A3C.toInt()
        var level = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun a(c: Int, alpha: Float) = (c and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

        override fun onDraw(canvas: Canvas) {
            if (level <= 0.001f) return
            val cy = height * KEY_Y
            // Grows a little as it brightens, so it reads as light spilling out of the button.
            val r = width * (0.45f + 0.2f * level)
            paint.shader = RadialGradient(0f, cy, r,
                intArrayOf(a(color, 0.42f * level), a(color, 0.16f * level), a(color, 0f)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, cy, r, paint)
            // A thin bright sliver right at the edge, where the key is.
            paint.shader = RadialGradient(0f, cy, width * 0.09f,
                intArrayOf(a(0xFFFFFFFF.toInt(), 0.35f * level), a(color, 0.3f * level), a(color, 0f)),
                floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
            canvas.save(); canvas.scale(0.35f, 1f, 0f, cy)
            canvas.drawCircle(0f, cy, width * 0.09f, paint)
            canvas.restore()
        }
    }
}
