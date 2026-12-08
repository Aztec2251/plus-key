package com.pluskey.service

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.pluskey.model.HapticStyle
import com.pluskey.model.Store

/**
 * All vibration feedback goes through here so it follows the style and strength in Settings.
 * Uses haptic primitives (which take a strength) where the motor supports them, otherwise a
 * one-shot pulse at the matching amplitude.
 */
object Haptics {
    enum class Event { KEY, TILE, FLOW }

    private fun vibrator(ctx: Context): Vibrator = ctx.getSystemService(VibratorManager::class.java).defaultVibrator

    /** Feedback for an event, if that event's switch is on. */
    fun event(ctx: Context, e: Event, style: HapticStyle? = null) {
        val c = Store.current
        val wanted = when (e) {
            Event.KEY -> c.vibrate
            Event.TILE -> c.haptics.onTile
            Event.FLOW -> c.haptics.onFlow
        }
        if (wanted) play(ctx, style ?: c.haptics.style)
    }

    /** Plays the configured feedback, or the given overrides (used by Test and the Vibrate block). */
    fun play(
        ctx: Context,
        style: HapticStyle = Store.current.haptics.style,
        strength: Int = Store.current.haptics.strength,
        lengthMs: Int = Store.current.haptics.lengthMs,
    ) {
        runCatching { vibrator(ctx).vibrate(effect(ctx, style, strength.coerceIn(1, 100) / 100f, lengthMs)) }
    }

    /** A key rule's own vibration. */
    fun playVibe(ctx: Context, v: com.pluskey.model.Vibe) {
        if (!v.on) return
        val times = parsePattern(v.pattern)
        if (times == null) { play(ctx, v.style, v.strength); return }
        val vib = vibrator(ctx)
        // Each buzz can carry its own strength ("60@40"); the overall strength scales them all.
        val each = patternStrengths(v.pattern)
        val timings = longArrayOf(0) + times
        val amps = IntArray(timings.size) { i ->
            if (i % 2 == 0) 0
            else if (!vib.hasAmplitudeControl()) 255
            else ((each.getOrNull(i - 1) ?: 100) * v.strength.coerceIn(1, 100) * 255 / 10000).coerceIn(1, 255)
        }
        runCatching { vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1)) }
    }

    /** "40, 60, 40" -> [40, 60, 40]; null when empty or not numbers. */
    fun parsePattern(s: String): LongArray? {
        val parts = s.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val n = parts.map { it.substringBefore('@').toLongOrNull()?.coerceIn(1, 3000) ?: return null }
        return n.take(40).toLongArray()
    }

    /** Per-entry strength in % ("60@40" -> 40); entries without one are 100. */
    fun patternStrengths(s: String): List<Int> = s.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.take(40)
        .map { t -> t.substringAfter('@', "").toIntOrNull()?.coerceIn(1, 100) ?: 100 }

    private fun effect(ctx: Context, style: HapticStyle, scale: Float, lengthMs: Int): VibrationEffect {
        val v = vibrator(ctx)
        fun prim(id: Int) = v.areAllPrimitivesSupported(id)
        val amp = (scale * 255).toInt().coerceIn(1, 255)
        fun pulse(ms: Long) = VibrationEffect.createOneShot(ms, if (v.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE)
        fun wave(v: Vibrator, t: LongArray, a: Int) = VibrationEffect.createWaveform(t,
            IntArray(t.size) { i -> if (i % 2 == 1) (if (v.hasAmplitudeControl()) a else 255) else 0 }, -1)
        return when (style) {
            HapticStyle.TICK -> if (prim(VibrationEffect.Composition.PRIMITIVE_TICK))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, scale).compose()
            else pulse(12)
            HapticStyle.CLICK -> if (prim(VibrationEffect.Composition.PRIMITIVE_CLICK))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale).compose()
            else pulse(25)
            HapticStyle.HEAVY -> if (prim(VibrationEffect.Composition.PRIMITIVE_THUD))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale).compose()
            else if (prim(VibrationEffect.Composition.PRIMITIVE_CLICK))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f).compose()
            else pulse(45)
            HapticStyle.DOUBLE -> if (prim(VibrationEffect.Composition.PRIMITIVE_CLICK))
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale, 90)
                    .compose()
            else VibrationEffect.createWaveform(longArrayOf(0, 25, 90, 25), if (v.hasAmplitudeControl()) intArrayOf(0, amp, 0, amp) else intArrayOf(0, 255, 0, 255), -1)
            HapticStyle.TRIPLE -> if (prim(VibrationEffect.Composition.PRIMITIVE_CLICK))
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale, 80)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale, 80)
                    .compose()
            else wave(v, longArrayOf(0, 25, 80, 25, 80, 25), amp)
            HapticStyle.HEARTBEAT -> if (prim(VibrationEffect.Composition.PRIMITIVE_CLICK) && prim(VibrationEffect.Composition.PRIMITIVE_THUD))
                VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale, 110)
                    .compose()
            else wave(v, longArrayOf(0, 30, 110, 60), amp)
            HapticStyle.RISE -> if (prim(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, scale)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale).compose()
            else wave(v, longArrayOf(0, 60, 30, 90), amp)
            HapticStyle.SPIN -> if (prim(VibrationEffect.Composition.PRIMITIVE_SPIN))
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_SPIN, scale).compose()
            else wave(v, longArrayOf(0, 20, 30, 20, 30, 20, 30, 20), amp)
            HapticStyle.BUZZ -> pulse(lengthMs.toLong().coerceIn(10, 2000))
        }
    }
}
