package com.pluskey.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import com.pluskey.model.Store
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Hidden: Plus Key hold, hold, press. The key lights up, a drop of light swells out of it, falls to the
 * bottom of the screen, splashes, and the splash gathers itself into the app's logo. Not a setting, and nothing can be mapped over it.
 */
class DropEgg(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var view: EggView? = null
    private var anim: ValueAnimator? = null

    fun play() {
        if (view != null) return
        val v = EggView(ctx)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "PlusKey drop"
        }
        if (runCatching { wm.addView(v, lp) }.isFailure) return
        view = v
        anim = ValueAnimator.ofFloat(0f, END).apply {
            duration = END.toLong()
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
        const val END = 4400f
        const val TOP = 0xFF9AD2FF.toInt()
        const val MID = 0xFF2F86FF.toInt()
        const val DEEP = 0xFF1546C8.toInt()

        fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        fun easeOut(x: Float) = 1f - (1f - x).pow(3)
        fun easeIn(x: Float) = x * x
        fun easeInOut(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
                fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
    }

    private class EggView(ctx: Context) : View(ctx) {
        var t = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val path = Path()
        private val oval = RectF()
        /** The edge light, in the drop's blue whatever the user's light color, and on even if their light is off. */
        private val look = Store.current.look.let {
            it.copy(lightAccent = false, lightColor = 0xFF3D8BFFL, lightIntensity = it.lightIntensity.coerceAtLeast(70),
                lightReach = it.lightReach.coerceIn(25, 60))
        }

        override fun onDraw(canvas: Canvas) {
            // Drawn in the phone's upright coordinates so the drop leaves the key's edge however the screen is turned.
            val w = width.toFloat(); val h = height.toFloat()
            when (display?.rotation ?: android.view.Surface.ROTATION_0) {
                android.view.Surface.ROTATION_90 -> { canvas.translate(0f, h); canvas.rotate(-90f); scene(canvas, h, w) }
                android.view.Surface.ROTATION_270 -> { canvas.translate(w, 0f); canvas.rotate(90f); scene(canvas, h, w) }
                android.view.Surface.ROTATION_180 -> { canvas.translate(w, h); canvas.rotate(180f); scene(canvas, w, h) }
                else -> scene(canvas, w, h)
            }
        }

        /** Pseudo-random but fixed per index, so every frame agrees on where each droplet goes. */
        private fun rnd(i: Int): Float { val x = sin(i * 127.1 + 3.7) * 43758.5453; return (x - kotlin.math.floor(x)).toFloat() }

        private fun scene(c: Canvas, w: Float, h: Float) {
            val keyY = h * KeyGlow.keyY()
            val small = minOf(w, h)
            val r0 = small * 0.055f
            // Bottom-centre of the screen, where the drop lands; the logo forms above it.
            val bx = w / 2f; val by = h - r0 * 2.2f
            val lu = small * 0.42f / 44f; val lx = bx; val ly = h * 0.45f
            val x0 = r0 * 2f
            // The fall: out from the edge, swaying a little as it goes, speeding up downward.
            fun fx(p: Float) = x0 + (bx - x0) * easeOut(p) + sin(p * 9f) * r0 * 0.25f * (1f - p)
            fun fy(p: Float) = keyY + (by - keyY) * easeIn(p)

            // 1. The key lights up, and stays lit while the drop forms.
            KeyGlow.paint(c, w, h, easeOut(seg(t, 0f, 450f)) * (1f - seg(t, 1000f, 1600f)), look)

            // 2. A drop swells out of the edge, tip still touching the key, quivering as it fills.
            if (t in 250f..1000f) {
                val p = easeInOut(seg(t, 250f, 1000f))
                val r = r0 * (0.25f + 0.75f * p)
                drop(c, r * (0.4f + 1.6f * p), keyY, r, 1.2f + 1.4f * p, -90f, 0.08f * sin(t / 40f) * p)
            }

            // 3. It lets go and falls, wobbling like real water, tip trailing behind.
            if (t in 1000f..1650f) {
                val p = seg(t, 1000f, 1650f)
                val q = (p + 0.01f).coerceAtMost(1f)
                val ang = Math.toDegrees(atan2(-(fx(q) - fx(p)), fy(q) - fy(p)).toDouble()).toFloat()
                drop(c, fx(p), fy(p), r0, 2f + 0.8f * p, ang, 0.13f * sin((t - 1000f) / 38f) * (1f - p * 0.4f))
            }
            // Little droplets shaken off its tail, dropping away and fading.
            for (j in 0 until 7) {
                val te = 1080f + 80f * j; val age = t - te
                if (age < 0f || age > 450f) continue
                val p = (seg(te, 1000f, 1650f) - 0.04f).coerceAtLeast(0f)
                val q = age / 450f
                fill.shader = null; fill.color = alpha(0xFF6EB4FF.toInt(), 1f - q)
                c.drawCircle(fx(p) + (rnd(j) - 0.5f) * r0 * 0.8f * q, fy(p) + r0 * 0.6f * q + r0 * 2f * q * q,
                    r0 * (0.22f - 0.1f * q) * (0.7f + 0.6f * rnd(j + 9)), fill)
            }

            // 4. It lands: a ripple spreads and the puddle sinks away...
            if (t in 1650f..2400f) {
                val p = seg(t, 1650f, 2400f); val e = easeOut(p)
                stroke.shader = null; stroke.maskFilter = null; stroke.strokeWidth = small * 0.008f
                stroke.color = alpha(0xFF78BEFF.toInt(), 0.8f * (1f - p))
                oval.set(bx - r0 * (1f + 5f * e), by + r0 * 0.6f - r0 * (0.3f + 1.2f * e),
                    bx + r0 * (1f + 5f * e), by + r0 * 0.6f + r0 * (0.3f + 1.2f * e))
                c.drawOval(oval, stroke)
                val pu = 1f - easeOut(seg(t, 1650f, 1900f))
                if (pu > 0f) {
                    fill.shader = null; fill.color = alpha(MID, pu)
                    val ph = r0 * 0.45f * pu + 2f
                    oval.set(bx - r0 * 1.6f, by + r0 * 0.4f - ph, bx + r0 * 1.6f, by + r0 * 0.4f + ph)
                    c.drawOval(oval, fill)
                }
            }

            // 5. ...while the splash flies up, and each droplet is pulled into place along the logo's outline and plus.
            if (t in 1650f..3250f) {
                if (targets.isEmpty() || targetsFor != lu) buildTargets(lu)
                val fade = 1f - seg(t, 2950f, 3250f)
                val tt = minOf(t - 1650f, 700f) / 1000f
                fill.shader = null
                for (i in 0 until targets.size / 2) {
                    val a = -Math.PI * (0.1 + 0.8 * rnd(i))
                    val sp = r0 * (10f + 12f * rnd(i + 50))
                    var x = bx + cos(a).toFloat() * sp * tt
                    var y = by + sin(a).toFloat() * sp * tt * 1.5f + r0 * 18f * tt * tt
                    val s0 = 1950f + 400f * rnd(i + 99)
                    val m = easeInOut(seg(t, s0, s0 + 650f))
                    x += (lx + targets[i * 2] - x) * m; y += (ly + targets[i * 2 + 1] - y) * m
                    val r = r0 * (0.16f + 0.12f * rnd(i + 7))
                    fill.color = alpha(0xFF3C8CFF.toInt(), 0.35f * fade); c.drawCircle(x, y, r * 2f, fill)
                    fill.color = alpha(android.graphics.Color.rgb((110 - 50 * m).toInt(), (180 - 30 * m).toInt(), 255), fade)
                    c.drawCircle(x, y, r, fill)
                }
            }

            // 6. The logo, in glowing blue water, pulses once, holds, then fades away.
            if (t >= 2750f) {
                val out = seg(t, 3900f, END)
                logo(c, lx, ly, lu, seg(t, 2750f, 3150f) * (1f - out), 1f + 0.6f * sin((t - 3100f) / 200f) * seg(t, 3100f, 3300f))
            }
        }

        /** Points along the logo (relative to its centre): its rounded outline, then the plus. */
        private var targets = FloatArray(0)
        private var targetsFor = 0f
        private fun buildTargets(u: Float) {
            val pts = ArrayList<Float>()
            val pw = 24f * u; val ph = 44f * u; val rr = pw / 2f; val str = ph - pw
            val per = 2f * str + 2f * Math.PI.toFloat() * rr
            val n = 56
            for (i in 0 until n) {
                var d = per * i / n
                val x: Float; val y: Float
                if (d < str) { x = rr; y = -str / 2f + d }
                else if (run { d -= str; d } < Math.PI.toFloat() * rr) { val a = d / rr; x = rr * cos(a); y = str / 2f + rr * sin(a) }
                else if (run { d -= Math.PI.toFloat() * rr; d } < str) { x = -rr; y = str / 2f - d }
                else { d -= str; val a = Math.PI.toFloat() + d / rr; x = rr * cos(a); y = -str / 2f + rr * sin(a) }
                pts += x; pts += y
            }
            for (i in 0 until 9) {
                val v = (-5.5f + 11f * i / 8f) * u
                pts += 0f; pts += v
                if (i != 4) { pts += v; pts += 0f }
            }
            targets = pts.toFloatArray(); targetsFor = u
        }

        /** A drop of radius [r] centred at ([cx],[cy]); its tip is [k]·r from the centre, pointing [deg] clockwise from up. */
        private fun drop(c: Canvas, cx: Float, cy: Float, r: Float, k: Float, deg: Float, wobble: Float) {
            if (r <= 0.5f) return
            val a = 1f
            c.save(); c.translate(cx, cy); c.rotate(deg); c.scale(1f + wobble, 1f - wobble)
            path.reset()
            path.moveTo(0f, -k * r)
            path.cubicTo(r * 0.35f, -k * r * 0.72f, r, -r * 0.75f, r, 0f)
            oval.set(-r, -r, r, r); path.arcTo(oval, 0f, 180f, false)
            path.cubicTo(-r, -r * 0.75f, -r * 0.35f, -k * r * 0.72f, 0f, -k * r)
            path.close()
            // Soft blue light around it.
            fill.shader = null; fill.color = alpha(0xFF3C8CFF.toInt(), 0.55f * a)
            fill.maskFilter = BlurMaskFilter(r * 0.8f, BlurMaskFilter.Blur.OUTER)
            c.drawPath(path, fill)
            fill.maskFilter = null
            fill.shader = LinearGradient(-r, -k * r, r, r, intArrayOf(alpha(TOP, a), alpha(MID, a), alpha(DEEP, a)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, fill)
            fill.shader = null
            // A glint on its upper left.
            fill.color = alpha(0xFFFFFFFF.toInt(), 0.55f * a)
            c.save(); c.translate(-r * 0.38f, -r * 0.25f); c.rotate(-28f)
            oval.set(-r * 0.18f, -r * 0.34f, r * 0.18f, r * 0.34f); c.drawOval(oval, fill)
            c.restore()
            c.restore()
        }

        /** The app's logo (the key's rounded outline with a plus inside) in glowing blue; [u] is one icon unit. */
        private fun logo(c: Canvas, cx: Float, cy: Float, u: Float, a: Float, glow: Float) {
            if (a <= 0f) return
            val pw = 24f * u; val ph = 44f * u
            c.save(); c.translate(cx, cy)
            oval.set(-pw / 2f, -ph / 2f, pw / 2f, ph / 2f)
            stroke.shader = LinearGradient(0f, -ph / 2f, 0f, ph / 2f, intArrayOf(alpha(TOP, a), alpha(0xFF3D8BFF.toInt(), a), alpha(0xFF1E5EE8.toInt(), a)),
                null, Shader.TileMode.CLAMP)
            // A soft glow underneath, then the crisp line.
            for (pass in 0..1) {
                stroke.maskFilter = if (pass == 0) BlurMaskFilter((10f * glow + 3f) * u, BlurMaskFilter.Blur.NORMAL) else null
                stroke.alpha = ((if (pass == 0) 0.9f else 1f) * a * 255).toInt()
                stroke.strokeWidth = 5.5f * u * (if (pass == 0) 1.4f else 1f)
                c.drawRoundRect(oval, pw / 2f, pw / 2f, stroke)
                stroke.strokeWidth = 3.2f * u * (if (pass == 0) 1.4f else 1f)
                c.drawLine(0f, -5.5f * u, 0f, 5.5f * u, stroke)
                c.drawLine(-5.5f * u, 0f, 5.5f * u, 0f, stroke)
            }
            stroke.maskFilter = null; stroke.shader = null
            c.restore()
        }
    }
}
