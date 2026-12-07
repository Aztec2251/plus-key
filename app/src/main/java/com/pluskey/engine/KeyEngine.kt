package com.pluskey.engine

import android.os.Handler
import android.os.Looper
import com.pluskey.model.Binding
import com.pluskey.model.Gesture
import com.pluskey.model.KeyConfig
import com.pluskey.model.Store

/**
 * Turns down/up events into Single / Double / Triple / Hold gestures, per key, using that key's
 * own timing. All calls happen on the main thread.
 *
 * Latency: if a key has no double/triple binding in the current app, a single press fires on
 * release instead of waiting out the multi-press window.
 */
class KeyEngine(private val host: Host) {

    interface Host {
        fun foregroundPkg(): String?
        fun perform(binding: Binding)
        /** A consumed key produced a gesture with no rule here: do what the key normally does. */
        fun passthrough(key: KeyConfig, gesture: Gesture)
    }

    private class PressState {
        var pressed = false
        var clicks = 0
        var longFired = false
        var consumed = false
        var longTask: Runnable? = null
        var finishTask: Runnable? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private val states = HashMap<Int, PressState>()

    private fun rulesFor(key: KeyConfig): List<Binding> {
        val fg = host.foregroundPkg()
        return Store.current.bindings.filter {
            it.keyId == key.id && (it.appPkg == null || it.appPkg == fg) &&
                (key.tripleEnabled || it.gesture != Gesture.TRIPLE)
        }
    }

    /** Should a key event with this scan code be swallowed (hidden from the system)? */
    fun isBound(scan: Int): Boolean {
        val key = Store.current.keyByScan(scan) ?: return false
        return rulesFor(key).isNotEmpty()
    }

    fun isPressConsumed(scan: Int) = states[scan]?.let { it.pressed && it.consumed } == true

    fun onKey(scan: Int, down: Boolean, consumed: Boolean) {
        val key = Store.current.keyByScan(scan) ?: return
        val s = states.getOrPut(scan) { PressState() }

        if (down) {
            if (s.pressed) return // auto-repeat or duplicate
            s.pressed = true
            s.longFired = false
            s.consumed = consumed
            s.finishTask?.let(handler::removeCallbacks)
            s.finishTask = null
            val task = Runnable {
                if (s.pressed) {
                    s.longFired = true
                    s.clicks = 0
                    fire(key, Gesture.HOLD, s.consumed)
                }
            }
            s.longTask = task
            handler.postDelayed(task, key.longPressMs.toLong())
        } else {
            if (!s.pressed) return
            s.pressed = false
            s.longTask?.let(handler::removeCallbacks)
            if (s.longFired) {
                s.longFired = false
                return
            }
            s.clicks++
            val maxClicks = rulesFor(key).maxOfOrNull { it.gesture.clicks } ?: 1
            if (s.clicks >= maxClicks.coerceAtLeast(1)) {
                val n = s.clicks
                s.clicks = 0
                fire(key, Gesture.forClicks(n), s.consumed)
            } else {
                val wasConsumed = s.consumed
                val task = Runnable {
                    val n = s.clicks
                    s.clicks = 0
                    s.finishTask = null
                    if (n > 0) fire(key, Gesture.forClicks(n), wasConsumed)
                }
                s.finishTask = task
                handler.postDelayed(task, key.multiClickMs.toLong())
            }
        }
    }

    private fun fire(key: KeyConfig, gesture: Gesture, consumed: Boolean) {
        val fg = host.foregroundPkg()
        if (gesture == Gesture.TRIPLE && !key.tripleEnabled) return
        val rules = Store.current.bindings.filter { it.keyId == key.id && it.gesture == gesture }
        val rule = rules.firstOrNull { it.appPkg != null && it.appPkg == fg } ?: rules.firstOrNull { it.appPkg == null }
        when {
            rule != null -> host.perform(rule)
            consumed -> host.passthrough(key, gesture)
        }
    }
}
