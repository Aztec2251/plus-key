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
        /** "off", "locked" (screen on, lock screen) or "unlocked". */
        fun screenState(): String
        fun perform(binding: Binding)
        /** A consumed key produced a gesture with no rule here: do what the key normally does. */
        fun passthrough(key: KeyConfig, gesture: Gesture)
        /** The Plus Key went down (with something mapped to it) or up: light the edge. */
        fun plusLight(down: Boolean) {}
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
        val st = host.screenState()
        return Store.current.bindings.filter {
            it.keyId == key.id && (it.appPkg == null || it.appPkg == fg) && (it.state == null || it.state == st) &&
                (key.tripleEnabled || it.gesture != Gesture.TRIPLE)
        }
    }

    /** Gestures of this key that flows listen for ("Plus Key pressed" trigger). */
    private fun flowGestures(key: KeyConfig): Set<Gesture> {
        val c = Store.current
        if (key.id != c.plusKeyId) return emptySet()
        val st = host.screenState()
        return c.flows.filter { it.enabled }.flatMap { f -> f.triggers.filter { it.on && it.type == "t_key" } }
            .filter { (it.p["state"] ?: "any").let { s -> s == "any" || s == st } }
            .mapNotNull { t -> Gesture.entries.firstOrNull { it.name == (t.p["gesture"] ?: "SINGLE") } }
            .filter { key.tripleEnabled || it != Gesture.TRIPLE }
            .toSet()
    }

    private fun wanted(key: KeyConfig) = rulesFor(key).map { it.gesture }.toSet() + flowGestures(key)

    /** Should a key event with this scan code be swallowed (hidden from the system)? */
    fun isBound(scan: Int): Boolean {
        val key = Store.current.keyByScan(scan) ?: return false
        return wanted(key).isNotEmpty()
    }

    fun isPressConsumed(scan: Int) = states[scan]?.let { it.pressed && it.consumed } == true

    fun onKey(scan: Int, down: Boolean, consumed: Boolean) {
        val key = Store.current.keyByScan(scan) ?: return
        val s = states.getOrPut(scan) { PressState() }

        if (down) {
            if (s.pressed) return // auto-repeat or duplicate
            s.pressed = true
            if (key.id == Store.current.plusKeyId && (consumed || rulesFor(key).isNotEmpty() || flowGestures(key).isNotEmpty()))
                host.plusLight(true)
            s.longFired = false
            s.consumed = consumed
            s.finishTask?.let(handler::removeCallbacks)
            s.finishTask = null
            val task = Runnable {
                if (s.pressed) {
                    s.longFired = true
                    // A press, release, then press-and-hold is its own gesture when something uses it.
                    val g = if (s.clicks >= 1 && Gesture.PRESS_HOLD in wanted(key)) Gesture.PRESS_HOLD else Gesture.HOLD
                    s.clicks = 0
                    fire(key, g, s.consumed)
                }
            }
            s.longTask = task
            handler.postDelayed(task, key.longPressMs.toLong())
        } else {
            if (!s.pressed) return
            s.pressed = false
            if (key.id == Store.current.plusKeyId) host.plusLight(false)
            s.longTask?.let(handler::removeCallbacks)
            if (s.longFired) {
                s.longFired = false
                return
            }
            s.clicks++
            val maxClicks = wanted(key).maxOfOrNull { it.clicks } ?: 1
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
        val st = host.screenState()
        if (gesture == Gesture.TRIPLE && !key.tripleEnabled) return
        val rules = Store.current.bindings.filter { it.keyId == key.id && it.gesture == gesture && (it.state == null || it.state == st) }
        // Most specific wins: app + screen state, app, screen state, then everywhere.
        val rule = rules.firstOrNull { it.appPkg != null && it.appPkg == fg && it.state != null }
            ?: rules.firstOrNull { it.appPkg != null && it.appPkg == fg }
            ?: rules.firstOrNull { it.appPkg == null && it.state != null }
            ?: rules.firstOrNull { it.appPkg == null }
        val flowWants = gesture in flowGestures(key)
        if (flowWants) com.pluskey.flow.FlowEngine.emit("t_key", mapOf("gesture" to gesture.name, "state" to st))
        when {
            rule != null -> host.perform(rule)
            flowWants -> com.pluskey.service.KeyService.instance?.let { com.pluskey.service.Haptics.event(it, com.pluskey.service.Haptics.Event.KEY) }
            consumed -> host.passthrough(key, gesture)
        }
    }
}
