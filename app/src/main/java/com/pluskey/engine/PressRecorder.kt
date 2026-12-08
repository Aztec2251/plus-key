package com.pluskey.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.pluskey.model.HapticStyle
import com.pluskey.model.KeyConfig

/**
 * Pattern builder's "press the key itself" mode: while it's on, presses of [key] don't run anything; each one
 * is reported as a short ('S') or long ('L') press, using the key's own hold time. A tick when a press
 * becomes long, so you can feel the moment.
 */
object PressRecorder {
    private val main = Handler(Looper.getMainLooper())
    private var key: KeyConfig? = null
    private var onPress: ((Char) -> Unit)? = null
    private var ctx: Context? = null
    private var downAt = 0L
    private var isDown = false

    val active get() = onPress != null

    fun start(ctx: Context, key: KeyConfig, cb: (Char) -> Unit) {
        this.ctx = ctx.applicationContext; this.key = key; onPress = cb; isDown = false
    }

    fun stop() {
        onPress = null; key = null; ctx = null; isDown = false
        main.removeCallbacks(longTick)
    }

    private val longTick = Runnable {
        ctx?.let { com.pluskey.service.Haptics.play(it, HapticStyle.TICK, 70, 20) }
    }

    /** Returns true if the event was taken. [repeat]: an auto-repeat of a held key. */
    fun handle(scan: Int, down: Boolean, repeat: Boolean = false): Boolean {
        val k = key ?: return false
        val cb = onPress ?: return false
        if (scan != k.scanCode) return false
        if (repeat) return true
        if (down) {
            if (isDown) return true // the same press seen twice (accessibility + raw reader)
            isDown = true
            downAt = SystemClock.uptimeMillis()
            main.removeCallbacks(longTick)
            main.postDelayed(longTick, k.longPressMs.toLong())
        } else {
            if (!isDown) return true
            isDown = false
            main.removeCallbacks(longTick)
            val held = SystemClock.uptimeMillis() - downAt
            val c = if (held >= k.longPressMs) 'L' else 'S'
            main.post { cb(c) }
        }
        return true
    }
}
