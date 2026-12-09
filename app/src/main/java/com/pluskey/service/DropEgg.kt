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
 * Hidden: Plus Key hold, hold, press. The key lights up, water gathers at its edge, a white ramp draws out,
 * the drop slides down it and off, falls to the bottom of the screen, splashes, and the splash gathers itself into the app's logo. Not a setting, and nothing can be mapped over it.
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
        const val SPLASH = 3300f
        const val END = 6050f
        const val TOP = 0xFF9AD2FF.toInt()
        const val MID = 0xFF2F86FF.toInt()
        const val DEEP = 0xFF1546C8.toInt()

        fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        fun easeOut(x: Float) = 1f - (1f - x).pow(3)
        fun easeIn(x: Float) = x * x
        fun eio(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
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
            // Bottom-centre of the screen, where the drop lands; the logo forms in the lower third.
            val bx = w / 2f; val by = h - r0 * 2.2f
            val lu = small * 0.42f / 44f; val lx = bx; val ly = h * 0.74f
            // The ramp: a curve from just under the key, out and down, flattening at its end so the drop launches off it.
            val px = floatArrayOf(0f, 0.10f * w, 0.13f * w, 0.32f * w)
            val py = floatArrayOf(keyY + r0, keyY + r0 + 0.015f * h, keyY + 0.15f * h, keyY + 0.19f * h)
            fun bez(u: Float, q: FloatArray): Float { val v = 1f - u; return v * v * v * q[0] + 3 * v * v * u * q[1] + 3 * v * u * u * q[2] + u * u * u * q[3] }
            fun tan(u: Float, q: FloatArray): Float { val v = 1f - u; return 3 * v * v * (q[1] - q[0]) + 6 * v * u * (q[2] - q[1]) + 3 * u * u * (q[3] - q[2]) }
            // Where the drop's centre sits on the ramp: one radius above the line.
            fun restX(u: Float): Float { val tx = tan(u, px); val ty = tan(u, py); return bez(u, px) + ty / kotlin.math.hypot(tx, ty) * r0 }
            fun restY(u: Float): Float { val tx = tan(u, px); val ty = tan(u, py); return bez(u, py) - tx / kotlin.math.hypot(tx, ty) * r0 }
            val ex = restX(1f); val ey = restY(1f)
            // Off the end of the ramp and down to the middle, speeding up.
            fun fx(p: Float) = ex + (bx - ex) * p
            fun fy(p: Float) = ey + (by - ey) * (0.15f * p + 0.85f * p * p)
            val tilt = -90f + 14f

            // 1. The key lights up, and stays lit while the water gathers.
            KeyGlow.paint(c, w, h, easeOut(seg(t, 0f, 500f)) * (1f - seg(t, 2000f, 2700f)), look)

            // 2. The ramp draws itself out from the key in glowing white, then fades once the drop has gone.
            ramp(c, eio(seg(t, 1100f, 1800f)), 1f - seg(t, 2700f, 3300f), r0, px, py, ::bez)

            // 3. Water gathers at the edge, slowly swelling and quivering, settling onto the ramp's start.
            if (t in 200f..2000f) {
                val p = easeOut(seg(t, 200f, 1900f))
                val r = r0 * (0.2f + 0.8f * p)
                val sway = sin(t / 55f) * 0.06f * p + sin(t / 23f) * 0.02f * p
                drop(c, r * (0.3f + 0.7f * p), keyY + (restY(0f) - keyY) * p, r, 1.2f + 0.8f * p,
                    -90f + 14f * seg(t, 1700f, 2000f), sway)
            }

            // 4. It slides down the ramp, picking up speed, tip trailing...
            if (t in 2000f..2650f) {
                val p = seg(t, 2000f, 2650f); val u = easeIn(p)
                val along = Math.toDegrees(atan2(-tan(u, px), tan(u, py)).toDouble()).toFloat()
                drop(c, restX(u), restY(u), r0, 2f + 0.6f * p, tilt + (along - tilt) * easeOut(seg(t, 2000f, 2250f)),
                    0.06f * sin((t - 2000f) / 40f))
            }

            // 5. ...and drops off the end, wobbling like real water, down to the middle.
            if (t in 2650f..SPLASH) {
                val p = seg(t, 2650f, SPLASH)
                val q = (p + 0.01f).coerceAtMost(1f)
                val ang = Math.toDegrees(atan2(-(fx(q) - fx(p)), fy(q) - fy(p)).toDouble()).toFloat()
                drop(c, fx(p), fy(p), r0, 2.4f + 0.4f * p, ang, 0.13f * sin((t - 2650f) / 38f) * (1f - p * 0.4f))
            }
            // Little droplets shaken off its tail, dropping away and fading.
            for (j in 0 until 7) {
                val te = 2700f + 80f * j; val age = t - te
                if (age < 0f || age > 450f || te > SPLASH - 50f) continue
                val p = (seg(te, 2650f, SPLASH) - 0.04f).coerceAtLeast(0f)
                val q = age / 450f
                fill.shader = null; fill.color = alpha(0xFF6EB4FF.toInt(), 1f - q)
                c.drawCircle(fx(p) + (rnd(j) - 0.5f) * r0 * 0.8f * q, fy(p) + r0 * 0.6f * q + r0 * 2f * q * q,
                    r0 * (0.22f - 0.1f * q) * (0.7f + 0.6f * rnd(j + 9)), fill)
            }

            val s = SPLASH
            // 6. It lands: a ripple spreads and the puddle sinks away...
            if (t in s..s + 750f) {
                val p = seg(t, s, s + 750f); val e = easeOut(p)
                stroke.shader = null; stroke.maskFilter = null; stroke.strokeWidth = small * 0.008f
                stroke.color = alpha(0xFF78BEFF.toInt(), 0.8f * (1f - p))
                oval.set(bx - r0 * (1f + 5f * e), by + r0 * 0.6f - r0 * (0.3f + 1.2f * e),
                    bx + r0 * (1f + 5f * e), by + r0 * 0.6f + r0 * (0.3f + 1.2f * e))
                c.drawOval(oval, stroke)
                val pu = 1f - easeOut(seg(t, s, s + 250f))
                if (pu > 0f) {
                    fill.shader = null; fill.color = alpha(MID, pu)
                    val ph = r0 * 0.45f * pu + 2f
                    oval.set(bx - r0 * 1.6f, by + r0 * 0.4f - ph, bx + r0 * 1.6f, by + r0 * 0.4f + ph)
                    c.drawOval(oval, fill)
                }
            }

            // 7. ...while the splash flies up, and each droplet is pulled into place along the logo's outline and plus.
            if (t in s..s + 1600f) {
                if (targets.isEmpty() || targetsFor != lu) buildTargets(lu)
                val fade = 1f - seg(t, s + 1300f, s + 1600f)
                val tt = minOf(t - s, 700f) / 1000f
                fill.shader = null
                for (i in 0 until targets.size / 2) {
                    val a = -Math.PI * (0.1 + 0.8 * rnd(i))
                    val sp = r0 * (10f + 12f * rnd(i + 50))
                    var x = bx + cos(a).toFloat() * sp * tt
                    var y = by + sin(a).toFloat() * sp * tt * 1.5f + r0 * 18f * tt * tt
                    val s0 = s + 300f + 400f * rnd(i + 99)
                    val m = eio(seg(t, s0, s0 + 650f))
                    x += (lx + targets[i * 2] - x) * m; y += (ly + targets[i * 2 + 1] - y) * m
                    val r = r0 * (0.16f + 0.12f * rnd(i + 7))
                    fill.color = alpha(0xFF3C8CFF.toInt(), 0.35f * fade); c.drawCircle(x, y, r * 2f, fill)
                    fill.color = alpha(android.graphics.Color.rgb((110 - 50 * m).toInt(), (180 - 30 * m).toInt(), 255), fade)
                    c.drawCircle(x, y, r, fill)
                }
            }

            // 8. The logo, in glowing blue water, pulses once, holds, then fades away.
            if (t >= s + 1100f) {
                val out = seg(t, s + 2250f, END)
                logo(c, lx, ly, lu, seg(t, s + 1100f, s + 1500f) * (1f - out), 1f + 0.6f * sin((t - s - 1450f) / 200f) * seg(t, s + 1450f, s + 1650f))
            }
        }

        /** The white ramp, drawn from its start up to [trim] (0..1) of its length: a soft glow, then a crisp line. */
        private fun ramp(c: Canvas, trim: Float, a: Float, r0: Float, px: FloatArray, py: FloatArray, bez: (Float, FloatArray) -> Float) {
            if (trim <= 0f || a <= 0f) return
            path.reset()
            for (i in 0..40) { val u = trim * i / 40f; if (i == 0) path.moveTo(bez(u, px), bez(u, py)) else path.lineTo(bez(u, px), bez(u, py)) }
            stroke.shader = null
            stroke.maskFilter = BlurMaskFilter(r0 * 0.6f, BlurMaskFilter.Blur.NORMAL)
            stroke.strokeWidth = r0 * 0.5f; stroke.color = alpha(0xFFDCEBFF.toInt(), 0.45f * a)
            c.drawPath(path, stroke)
            stroke.maskFilter = BlurMaskFilter(r0 * 0.12f, BlurMaskFilter.Blur.SOLID)
            stroke.strokeWidth = r0 * 0.16f; stroke.color = alpha(0xFFFFFFFF.toInt(), a)
            c.drawPath(path, stroke)
            stroke.maskFilter = null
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
