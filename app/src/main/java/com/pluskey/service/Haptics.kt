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

    private fun effect(ctx: Context, style: HapticStyle, scale: Float, lengthMs: Int): VibrationEffect {
        val v = vibrator(ctx)
        fun prim(id: Int) = v.areAllPrimitivesSupported(id)
        val amp = (scale * 255).toInt().coerceIn(1, 255)
        fun pulse(ms: Long) = VibrationEffect.createOneShot(ms, if (v.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE)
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
            HapticStyle.BUZZ -> pulse(lengthMs.toLong().coerceIn(10, 2000))
        }
    }
}
