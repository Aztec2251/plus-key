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
class KeyGlow(
    private val ctx: Context,
    /** An accessibility overlay from the service; an app overlay (needs "display over other apps") without it. */
    private val windowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
) {
    /** Where a light sits: [right] edge or left, middle [pos] and length [size] in tenths of a % of the height. */
    data class Spot(val right: Boolean, val pos: Int, val size: Int)

    companion object {
        /** The Plus Key's light, from the Look page. */
        fun plusSpot(look: Look = Store.current.look) = Spot(look.lightRight, look.lightPosK, look.lightKey)

        /** A button's light, or null when it's switched off. */
        fun spotFor(key: com.pluskey.model.KeyConfig): Spot? {
            val c = Store.current
            if (key.id == c.plusKeyId) return if (c.look.lightOn) plusSpot(c.look) else null
            return if (key.light.on) Spot(key.light.right, key.light.pos, key.light.size) else null
        }

        /** Unsaved spot shown while a button's light is being adjusted. */
        @Volatile var draftSpot: Spot? = null

        /** How far down the screen the Plus Key is, 0..1. */
        fun keyY(look: Look = Store.current.look) = look.lightPosK.coerceIn(0, 1000) / 1000f

        /** Unsaved settings shown while a slider is being dragged on the Look page. */
        @Volatile var draft: Look? = null
        /** The running overlay, so the Look page can show the light on the real edge while adjusting it. */
        @Volatile var active: KeyGlow? = null

        /** Redraws the light if it is showing (after [draft] changes). */
        fun refresh() { active?.view?.invalidate() }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var shader: Any? = null
        private val shaderWorks: Boolean by lazy {
            android.os.Build.VERSION.SDK_INT >= 33 && runCatching { android.graphics.RuntimeShader(SRC) }.isSuccess
        }
        private const val SRC = """
uniform float2 key;
uniform float halfLen;
uniform float reach;
uniform float peak;
uniform float fall;
uniform float core;
layout(color) uniform half4 tint;

half4 main(float2 xy) {
    // Distance from a strip the length of the key, so the light is even along it...
    float t = abs(xy.y - key.y);
    float dy = max(t - halfLen, 0.0);
    float d = length(float2(xy.x - key.x, dy)) / reach;
    if (d >= 1.0) return half4(0.0);
    // ...easing off slightly toward its ends, so the ends never read brighter than the middle.
    float g = 1.0 - 0.25 * pow(min(t, halfLen) / max(halfLen, 1.0), 2.0);
    float f = pow(1.0 - d, fall) * g;
    // Soft saturation: no flat, hard-edged plateau at high intensity.
    float a = 1.0 - exp(-peak * 1.3 * f);
    float w = clamp(core * pow(1.0 - d, fall * 3.0) * g, 0.0, 1.0);
    half3 rgb = mix(tint.rgb, half3(1.0), half(w));
    return half4(rgb * half(a), half(a));
}
"""
        private fun a(c: Int, alpha: Float) = (c and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24)

        /** Draws the light at [level] (0..1) on a w×h canvas. Shared by the overlay and the Look page preview. */
        fun paint(canvas: Canvas, w: Float, h: Float, level: Float, look: Look, spot: Spot = plusSpot(look)) {
            if (level <= 0.001f || look.lightIntensity <= 0) return
            if (spot.right) {
                // Right edge: draw the left-edge light mirrored (still in the phone's upright coordinates).
                canvas.save(); canvas.translate(w, 0f); canvas.scale(-1f, 1f)
                paint(canvas, w, h, level, look, spot.copy(right = false))
                canvas.restore(); return
            }
            val color = (if (look.lightAccent) look.accent else look.lightColor).toInt()
            val cy = h * spot.pos.coerceIn(0, 1000) / 1000f
            // The source is a strip along the edge as long as the key, lit evenly along its length;
            // the light falls off with the distance from that strip, so it reads as the key glowing.
            val half = h * spot.size.coerceIn(5, 400) / 1000f / 2f
            val reach = w * look.lightReach.coerceIn(3, 150) / 100f * (0.85f + 0.15f * level)
            val peak = look.lightIntensity.coerceIn(0, 100) / 100f * 0.9f * level
            // Brightness falls off as (1 - d)^p: a higher fade gives a steeper drop away from the key.
            val p = 1f + look.lightFade.coerceIn(0, 100) / 100f * 5f
            val n = 10
            val stops = FloatArray(n) { it / (n - 1f) }
            val colors = IntArray(n) { a(color, peak * (1f - stops[it]).pow(p)) }
            val top = cy - half; val bottom = cy + half
            if (android.os.Build.VERSION.SDK_INT >= 33 && shaderWorks) {
                // One smooth shader: no seams between the strip and its rounded ends.
                val r = android.graphics.Color.red(color) / 255f; val g = android.graphics.Color.green(color) / 255f
                val b = android.graphics.Color.blue(color) / 255f
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sh = (shader as? android.graphics.RuntimeShader) ?: android.graphics.RuntimeShader(SRC).also { shader = it }
                sh.setFloatUniform("key", 0f, cy)
                sh.setFloatUniform("halfLen", half)
                sh.setFloatUniform("reach", reach)
                // Colored light reads dimmer than white at the same strength, so darker colors get a boost.
                sh.setFloatUniform("peak", peak * (1f + 0.8f * (1f - lum)))
                sh.setFloatUniform("fall", p)
                // A white-hot core right at the key, like a real colored light.
                sh.setFloatUniform("core", 0.45f * (1f - lum))
                sh.setColorUniform("tint", color or 0xFF000000.toInt())
                paint.shader = sh
                canvas.drawRect(0f, top - reach, reach, bottom + reach, paint)
                return
            }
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
    /** The light being shown (the last button pressed, or the one being adjusted). */
    @Volatile private var spot: Spot = plusSpot()

    init { active = this }

    /** Keeps the light on (Look page "Show on the edge") until called with false. */
    fun hold(on: Boolean, at: Spot? = null) {
        held = on
        if (on) spot = at ?: plusSpot()
        if (on) { val v = view ?: runCatching { add() }.getOrNull() ?: return; v.invalidate(); animateTo(1f, Store.current.look.lightInMs.coerceIn(0, 3000).toLong()) {} }
        else release()
    }
    private var anim: ValueAnimator? = null
    private var level = 0f

    fun press(at: Spot) {
        spot = at
        val v = view ?: runCatching { add() }.getOrNull() ?: return
        v.invalidate()
        animateTo(1f, Store.current.look.lightInMs.coerceIn(0, 3000).toLong()) {}
    }

    fun release() {
        if (view == null || held) return
        val ms = Store.current.look.lightOutMs.coerceIn(0, 5000).toLong()
        animateTo(0f, ms) { remove() }
        // Belt and braces: a faded-out overlay left on screen would still count as PlusKey being on screen
        // (to the refresh rate, for one), so it goes even if the fade never finishes.
        safety.removeCallbacks(sweep); safety.postDelayed(sweep, ms + 1500)
    }
    private val safety = android.os.Handler(android.os.Looper.getMainLooper())
    private val sweep = Runnable { if (!held && level < 0.02f && anim?.isRunning != true) remove() }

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
        val v = GlowView(ctx) { spot }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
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

    private class GlowView(ctx: Context, val spotNow: () -> Spot) : View(ctx) {
        var level = 0f
        override fun onDraw(canvas: Canvas) {
            // A drawing error must never take the app down (that would stop the accessibility service too).
            runCatching { drawLight(canvas) }.onFailure { com.pluskey.CrashLog.caught(context, "button light", it) }
        }

        private fun drawLight(canvas: Canvas) {
            // The key is on the phone's edge, not the screen's: when the screen is turned, turn the drawing back
            // so the light stays on the same physical edge (drawn in the phone's upright coordinates).
            val w = width.toFloat(); val h = height.toFloat()
            val look = draft ?: Store.current.look
            // While the Plus Key's light is being adjusted on the Look page, follow the unsaved sliders.
            val sp = draftSpot ?: draft?.let { d -> spotNow().takeIf { it == plusSpot() }?.let { plusSpot(d) } } ?: spotNow()
            when (display?.rotation ?: android.view.Surface.ROTATION_0) {
                android.view.Surface.ROTATION_90 -> { canvas.translate(0f, h); canvas.rotate(-90f); paint(canvas, h, w, level, look, sp) }
                android.view.Surface.ROTATION_270 -> { canvas.translate(w, 0f); canvas.rotate(90f); paint(canvas, h, w, level, look, sp) }
                android.view.Surface.ROTATION_180 -> { canvas.translate(w, h); canvas.rotate(180f); paint(canvas, w, h, level, look, sp) }
                else -> paint(canvas, w, h, level, look, sp)
            }
        }

        override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
            super.onConfigurationChanged(newConfig)
            invalidate()
        }
    }
}
