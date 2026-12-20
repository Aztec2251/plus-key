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
 * Hidden: Plus Key hold, hold, press. The key lights up, a glowing white ramp draws out of it, the app's pill
 * pops out of the edge, tumbles end over end down the ramp like a football, flies off the end, bounces, and
 * stands up in place as the logo. Not a setting, and nothing can be mapped over it.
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
        const val POP = 1200f      // pill starts popping out of the edge
        const val OUT_END = 3000f  // fully out of the edge, starts dropping
        const val ON_RAMP = 3350f  // lands on the ramp
        const val ROLL = 3550f     // starts rolling down the ramp
        const val FLY = 5550f      // leaves the end of the ramp
        const val LAND = 6350f     // hits the floor
        const val SETTLE = 7450f   // standing upright
        const val END = 9650f
        /** Steps along the ramp for measuring distance on it. */
        const val N = 200
        /** How much bigger the pill is once it has finished bouncing. */
        const val GROW = 1.75f

        fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
        fun easeOut(x: Float) = 1f - (1f - x).pow(3)
        fun easeIn(x: Float) = x * x
        fun eio(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
        /** Overshoots past 1 and settles back: the pop. */
        fun back(x: Float): Float { val c1 = 1.7f; val c3 = c1 + 1f; return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2) }
        fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
        fun rnd(i: Int): Float { val x = sin(i * 127.1 + 3.7) * 43758.5453; return (x - kotlin.math.floor(x)).toFloat() }
    }

    private class EggView(ctx: Context) : View(ctx) {
        var t = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val path = Path()
        private val oval = RectF()
        /** The edge light, in blue whatever the user's light color, and on even if their light is off. */
        private val look = Store.current.look.let {
            it.copy(lightAccent = false, lightColor = 0xFF3D8BFFL, lightIntensity = it.lightIntensity.coerceAtLeast(70),
                lightReach = it.lightReach.coerceIn(25, 60))
        }

        override fun onDraw(canvas: Canvas) {
            // Drawn in the phone's upright coordinates so it starts at the key's edge however the screen is turned.
            val w = width.toFloat(); val h = height.toFloat()
            when (display?.rotation ?: android.view.Surface.ROTATION_0) {
                android.view.Surface.ROTATION_90 -> { canvas.translate(0f, h); canvas.rotate(-90f); scene(canvas, h, w) }
                android.view.Surface.ROTATION_270 -> { canvas.translate(w, 0f); canvas.rotate(90f); scene(canvas, h, w) }
                android.view.Surface.ROTATION_180 -> { canvas.translate(w, h); canvas.rotate(180f); scene(canvas, w, h) }
                else -> scene(canvas, w, h)
            }
        }

        // Geometry, worked out once per screen size.
        private var forW = 0f; private var forH = 0f
        private var u = 1f; private var ru = 1f; private var pw = 0f; private var ph = 0f; private var rr = 0f; private var half = 0f
        private var keyY = 0f; private var lx = 0f; private var floor = 0f
        private val px = FloatArray(4); private val py = FloatArray(4)
        private val arc = FloatArray(N + 1)
        /** The pill's roll angle on the ramp for each millisecond of [ROLL]..[FLY], from a small physics run. */
        private var rollTab = FloatArray(0)

        private fun setup(w: Float, h: Float) {
            if (w == forW && h == forH) return
            forW = w; forH = h
            // The pill is the logo: 24 × 44 icon units, outline 5.5, plus 11 wide.
            // Small while it rolls (so it turns over several times on the ramp); grows to full logo size as it bounces.
            u = minOf(w, h) * 0.16f / 44f
            ru = minOf(w, h) * 0.28f / 44f
            pw = 24f * u; ph = 44f * u; rr = pw / 2f; half = (ph - pw) / 2f
            keyY = h * KeyGlow.keyY()
            // It comes to rest standing up, centred, in the lower third.
            lx = w / 2f; floor = h * 0.74f + ph * GROW / 2f
            // The ramp: out from just under the key, steeply down, then flattening so the pill launches off the end.
            px[0] = 0f; py[0] = keyY + 0.075f * h
            px[1] = 0.16f * w; py[1] = keyY + 0.085f * h
            px[2] = 0.20f * w; py[2] = keyY + 0.20f * h
            px[3] = 0.40f * w; py[3] = keyY + 0.25f * h
            arc[0] = 0f
            for (i in 1..N) arc[i] = arc[i - 1] + kotlin.math.hypot(bez(i.toFloat() / N, px) - bez((i - 1f) / N, px), bez(i.toFloat() / N, py) - bez((i - 1f) / N, py))
            // Roll it with gravity (tuned so the ride takes FLY - ROLL), then stretch the run to exactly that long.
            val want = (FLY - ROLL).toInt()
            val g = (sim(1f).size.toFloat() / want).pow(2)
            val run = sim(g)
            rollTab = FloatArray(want + 1) { i -> run[minOf(run.size - 1, (i.toLong() * (run.size - 1) / want).toInt())] }
        }

        /**
         * Rolls the pill down the ramp a millisecond at a time. Its speed comes from how far it has dropped
         * (gravity), so it speeds up down the steep part; within each turn it slows as it stands up on an end
         * and quickens as it falls flat again, like a tumbling football. Returns the roll angle per millisecond.
         */
        private fun sim(g: Float): FloatArray {
            val out = ArrayList<Float>(4000)
            var th = 0f
            pose(0f)
            val y0 = contactY
            val v0 = kotlin.math.sqrt(g) * 8f
            // Ground covered per radian, averaged over a turn: round ends plus the jump across the flat side.
            val perRad = rr + 2f * half / Math.PI.toFloat()
            while (out.size < 20000) {
                pose(th)
                if (contactS >= arc[N] - 0.01f) break
                out += th
                val v = kotlin.math.sqrt(v0 * v0 + 2f * g * maxOf(0f, contactY - y0))
                th += v / perRad * (1f + 0.3f * cos(2f * poseAl))
            }
            if (out.isEmpty()) out += 0f
            return out.toFloatArray()
        }

        private fun bez(u: Float, q: FloatArray): Float { val v = 1f - u; return v * v * v * q[0] + 3 * v * v * u * q[1] + 3 * v * u * u * q[2] + u * u * u * q[3] }
        private fun tan(u: Float, q: FloatArray): Float { val v = 1f - u; return 3 * v * v * (q[1] - q[0]) + 6 * v * u * (q[2] - q[1]) + 3 * u * u * (q[3] - q[2]) }

        /** Position along the ramp curve (0..1) for a distance along it. */
        private fun uAt(dist: Float): Float {
            val d = dist.coerceIn(0f, arc[N])
            var lo = 0; var hi = N
            while (hi - lo > 1) { val m = (lo + hi) / 2; if (arc[m] < d) lo = m else hi = m }
            val span = arc[hi] - arc[lo]
            return (lo + if (span > 0f) (d - arc[lo]) / span else 0f) / N
        }

        // The pose worked out by [pose].
        private var poseX = 0f; private var poseY = 0f; private var poseTh = 0f; private var poseAl = 0f
        private var contactS = 0f; private var contactY = 0f

        /**
         * Where the pill is after rolling [roll] radians: a capsule tips over one round end at a time. Each half
         * turn it pivots on its front end (the touching point moving along the ramp with it), lands flat, and
         * the next pivot is on the other end, a body-length further on. Sets [poseX], [poseY], [poseTh] (drawing angle).
         */
        private fun pose(roll: Float) {
            val k = kotlin.math.floor(roll / Math.PI).toFloat()
            val al = roll - k * Math.PI.toFloat()
            val s = 2f * half + rr + rr * roll + 2f * half * k
            val v = uAt(s)
            val tx0 = tan(v, px); val ty0 = tan(v, py); val l = kotlin.math.hypot(tx0, ty0)
            val tx = tx0 / l; val ty = ty0 / l
            // The end it is pivoting on sits one radius above the touching point.
            val cx = bez(v, px) + ty * rr; val cy = bez(v, py) - tx * rr
            // Its centre is half a body behind that end, swung forward by how far this half turn has gone.
            val vx = -tx * half; val vy = -ty * half
            val ca = cos(al); val sa = sin(al)
            poseX = cx + vx * ca - vy * sa; poseY = cy + vx * sa + vy * ca
            poseTh = atan2(tx, -ty) + roll
            poseAl = al; contactS = s; contactY = bez(v, py)
        }

        /** How far the pill reaches from its centre in direction (nx, ny) when turned [th]: what it rests on. */
        private fun reach(th: Float, nx: Float, ny: Float) = rr + half * kotlin.math.abs(sin(th) * nx - cos(th) * ny)

        private fun rollAt(t: Float) = rollTab[(t - ROLL).toInt().coerceIn(0, rollTab.size - 1)]

        /** Turning speed (radians per ms) as it leaves the ramp, carried on through the air. */
        private fun spin(): Float { pose(rollTab.last()); val a = poseTh; pose(rollTab[rollTab.size - 11]); return (a - poseTh) / 10f }

        /** The pill's drawing angle at time [t]: rolling, spinning through the air, then righting itself as it bounces. */
        private fun theta(t: Float): Float {
            if (t < ROLL) { pose(0f); return Math.PI.toFloat() / 2f + (poseTh - Math.PI.toFloat() / 2f) * easeOut(seg(t, OUT_END, ON_RAMP)) }
            if (t < FLY) { pose(rollAt(t)); return poseTh }
            val w = spin()
            pose(rollTab.last())
            val thE = poseTh
            // A little air drag on the spin.
            fun air(dt: Float) = w * dt * (1f - 0.25f * dt / (LAND - FLY))
            if (t < LAND) return thE + air(t - FLY)
            val thL = thE + air(LAND - FLY)
            // Upright either way up (the logo looks the same turned half round), the next one along its spin.
            val upright = kotlin.math.ceil(thL / Math.PI + 0.5).toFloat() * Math.PI.toFloat()
            return thL + (upright - thL) * easeOut(seg(t, LAND, SETTLE))
        }

        private fun scene(c: Canvas, w: Float, h: Float) {
            setup(w, h)

            // The key lights up, and stays lit until the pill is on its way.
            KeyGlow.paint(c, w, h, easeOut(seg(t, 0f, 700f)) * (1f - seg(t, 3300f, 4100f)), look)
            // The ramp draws itself out from the key in glowing white, and fades once the pill has landed.
            ramp(c, eio(seg(t, 700f, 1700f)), 1f - seg(t, 6450f, 7250f))
            if (t < POP) return

            val th = theta(t)
            var x: Float; var y: Float; var scale = 1f
            when {
                t < ROLL -> {
                    // Slides straight out of the edge where the light is, lying flat; then drops onto the ramp
                    // below, tipping to its slope, with a small bounce, before it starts to roll.
                    pose(0f)
                    val out = eio(seg(t, POP, OUT_END)) // a slow, steady slide
                    x = -ph / 2f + (poseX + ph / 2f) * out
                    val drop = easeIn(seg(t, OUT_END, ON_RAMP))
                    val bounce = sin(seg(t, ON_RAMP, ROLL) * Math.PI.toFloat()) * rr * 0.35f
                    y = keyY + (poseY - keyY) * drop - bounce
                }
                t < FLY -> { pose(rollAt(t)); x = poseX; y = poseY }
                t < LAND -> {
                    // Off the end and down, speeding up, still spinning.
                    val p = seg(t, FLY, LAND)
                    pose(rollTab.last())
                    val ex = poseX; val ey = poseY
                    val yl = floor - reach(theta(LAND), 0f, -1f)
                    x = ex + (lx - ex) * p; y = ey + (yl - ey) * (0.2f * p + 0.8f * p * p)
                }
                else -> {
                    // Two bounces, smaller each time, while it rights itself and comes to stand.
                    val q = t - LAND
                    val hop = when {
                        q < 550f -> h * 0.07f * 4f * (q / 550f) * (1f - q / 550f)
                        q < 850f -> { val r = (q - 550f) / 300f; h * 0.02f * 4f * r * (1f - r) }
                        else -> 0f
                    }
                    // Growing slowly to full size with each bounce.
                    scale = 1f + (GROW - 1f) * eio(seg(t, LAND, SETTLE + 400f))
                    x = lx; y = floor - reach(th, 0f, -1f) * scale - hop
                    // Sparks thrown up where it hits.
                    if (q < 500f) {
                        fill.shader = null; fill.color = alpha(0xFF6EB4FF.toInt(), 1f - q / 500f)
                        val tt = q / 1000f
                        for (i in 0 until 10) {
                            val a = -Math.PI * (0.1 + 0.8 * rnd(i)); val sp = ru * (60f + 60f * rnd(i + 5))
                            c.drawCircle(lx + cos(a).toFloat() * sp * tt, floor + sin(a).toFloat() * sp * tt + ru * 300f * tt * tt, ru * 2.2f, fill)
                        }
                    }
                }
            }
            val out = seg(t, END - 600f, END)
            // Its glow on the floor, tighter and brighter the closer it gets.
            if (t > FLY - 300f) {
                val d = ((floor - (y + reach(th, 0f, -1f) * scale)) / (h * 0.3f)).coerceIn(0f, 1f)
                fill.shader = null; fill.color = alpha(0xFF286EFF.toInt(), 0.35f * (1f - d) * (1f - out))
                val sw = pw * scale * (0.9f - 0.4f * d)
                oval.set(lx - sw, floor + ru * 3f - ru * 4f, lx + sw, floor + ru * 3f + ru * 4f)
                c.drawOval(oval, fill)
            }
            // Standing: one bright pulse, a moment to admire it, then it fades.
            val pulse = 1f + 0.8f * sin(seg(t, SETTLE, SETTLE + 500f) * Math.PI.toFloat())
            pill(c, x, y, th, scale * (1f - 0.2f * out), 1f - out, pulse)
        }

        /** The white ramp, drawn from its start up to [trim] (0..1) of its length: a soft glow, then a crisp line. */
        private fun ramp(c: Canvas, trim: Float, a: Float) {
            if (trim <= 0f || a <= 0f) return
            path.reset()
            for (i in 0..40) { val v = trim * i / 40f; if (i == 0) path.moveTo(bez(v, px), bez(v, py)) else path.lineTo(bez(v, px), bez(v, py)) }
            stroke.shader = null
            stroke.maskFilter = BlurMaskFilter(ru * 8f, BlurMaskFilter.Blur.NORMAL)
            stroke.strokeWidth = ru * 8f; stroke.color = alpha(0xFFDCEBFF.toInt(), 0.45f * a)
            c.drawPath(path, stroke)
            stroke.maskFilter = BlurMaskFilter(ru * 1.5f, BlurMaskFilter.Blur.SOLID)
            stroke.strokeWidth = ru * 2.6f; stroke.color = alpha(0xFFFFFFFF.toInt(), a)
            c.drawPath(path, stroke)
            stroke.maskFilter = null
        }

        /** The app's logo as a solid pill: deep blue glass inside, a glowing blue outline, and the plus. */
        private fun pill(c: Canvas, cx: Float, cy: Float, th: Float, scale: Float, a: Float, glow: Float) {
            if (a <= 0f) return
            c.save(); c.translate(cx, cy); c.rotate(Math.toDegrees(th.toDouble()).toFloat()); c.scale(scale, scale)
            oval.set(-pw / 2f, -ph / 2f, pw / 2f, ph / 2f)
            fill.shader = null; fill.color = alpha(0xFF143278.toInt(), 0.55f * a)
            c.drawRoundRect(oval, rr, rr, fill)
            stroke.shader = LinearGradient(0f, -ph / 2f, 0f, ph / 2f,
                intArrayOf(alpha(0xFF9AD2FF.toInt(), a), alpha(0xFF3D8BFF.toInt(), a), alpha(0xFF1E5EE8.toInt(), a)), null, Shader.TileMode.CLAMP)
            // A soft glow underneath, then the crisp line.
            for (pass in 0..1) {
                stroke.maskFilter = if (pass == 0) BlurMaskFilter((10f * glow + 3f) * u, BlurMaskFilter.Blur.NORMAL) else null
                stroke.alpha = ((if (pass == 0) 0.9f else 1f) * a * 255).toInt()
                val wide = if (pass == 0) 1.4f else 1f
                stroke.strokeWidth = 5.5f * u * wide
                c.drawRoundRect(oval, rr, rr, stroke)
                stroke.strokeWidth = 3.2f * u * wide
                c.drawLine(0f, -5.5f * u, 0f, 5.5f * u, stroke)
                c.drawLine(-5.5f * u, 0f, 5.5f * u, 0f, stroke)
            }
            stroke.maskFilter = null; stroke.shader = null
            c.restore()
        }
    }
}
