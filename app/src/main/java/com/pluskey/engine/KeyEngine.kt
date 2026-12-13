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
        fun easterEgg() {}
    }

    private class PressState {
        var pressed = false
        var clicks = 0
        var longFired = false
        var consumed = false
        var longTask: Runnable? = null
        var finishTask: Runnable? = null
        /** Press patterns: the sequence so far ("S"/"L") and when the current press started. */
        var seq = ""
        var downAt = 0L
        /** Plus Key: long presses in a row (each starting soon after the last let go), when the last one let go,
         *  and the second one's own action, held back until we know whether a short press follows. */
        var eggLongs = 0
        var lastUp = 0L
        /** A hold during this press ran one of your key maps, so it can't count toward the Easter egg. */
        var holdActed = false
        var eggHeld = false
        var eggPending: Runnable? = null
    }

    /** Most time from letting go to pressing again that still counts as one hold, hold, press. */
    private val eggGap = 800L

    private fun now() = android.os.SystemClock.uptimeMillis()

    /** Runs the held-back action now (the sequence turned out not to be hold, hold, press). */
    private fun flushEgg(s: PressState) { s.eggPending?.let { handler.removeCallbacks(it); s.eggPending = null; it.run() } }

    private fun hatchEgg(s: PressState) {
        s.eggPending?.let(handler::removeCallbacks); s.eggPending = null
        s.finishTask?.let(handler::removeCallbacks); s.finishTask = null
        s.eggLongs = 0; s.seq = ""; s.clicks = 0; s.lastUp = now()
        host.easterEgg()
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
            .mapNotNull { t -> Gesture.entries.firstOrNull { it.name == (t.p["gesture"] ?: "SINGLE") && !it.pattern } }
            .filter { key.tripleEnabled || it != Gesture.TRIPLE }
            .toSet()
    }

    /** Every press sequence something listens for on this key. */
    private fun wantedCodes(key: KeyConfig): Set<String> = rulesFor(key).map { it.pressCode }.toSet() + wanted(key).map { it.code }

    private fun wanted(key: KeyConfig) = rulesFor(key).map { it.gesture }.toSet() + flowGestures(key) +
        (if (key.id == Store.current.plusKeyId && Store.current.gaming.plusAction.type != com.pluskey.model.ActionType.NONE &&
            com.pluskey.toggles.GamingMode.on) setOf(Gesture.SINGLE) else emptySet())

    /** Should a key event with this scan code be swallowed (hidden from the system)? */
    fun isBound(scan: Int): Boolean {
        if (Store.current.remapsPaused) return false
        val key = Store.current.keyByScan(scan) ?: return false
        // "Replace its normal action" off: never swallow, the button keeps doing its usual job.
        return key.replace && wanted(key).isNotEmpty()
    }

    fun isPressConsumed(scan: Int) = states[scan]?.let { it.pressed && it.consumed } == true

    fun onKey(scan: Int, down: Boolean, consumed: Boolean) {
        if (Store.current.remapsPaused) { states.clear(); return }
        val key = Store.current.keyByScan(scan) ?: return
        val s = states.getOrPut(scan) { PressState() }

        if (key.patterns && wantedCodes(key).any { it !in com.pluskey.model.PressCode.standard }) { onPatternKey(key, s, down, consumed); return }

        if (down) {
            if (s.pressed) return // auto-repeat or duplicate
            s.pressed = true
            val plus = key.id == Store.current.plusKeyId
            if (plus && (consumed || rulesFor(key).isNotEmpty() || flowGestures(key).isNotEmpty()))
                host.plusLight(true)
            s.downAt = now()
            if (s.downAt - s.lastUp >= eggGap) s.eggLongs = 0
            s.longFired = false
            s.consumed = consumed
            s.finishTask?.let(handler::removeCallbacks)
            s.finishTask = null
            val task = Runnable {
                if (s.pressed) {
                    // Holds fire straight away, even the second of the Easter egg's hold, hold, press (the egg just
                    // plays on top). Counted as negative until let go: -1 = first hold, -2 = second in a row.
                    s.longFired = true
                    s.eggLongs = if (s.clicks != 0) 0 else if (s.eggLongs >= 1) -(s.eggLongs + 1) else -1
                    // A press, release, then press-and-hold is its own gesture when something uses it.
                    val g = if (s.clicks >= 1 && Gesture.PRESS_HOLD in wanted(key)) Gesture.PRESS_HOLD else Gesture.HOLD
                    s.clicks = 0
                    // Something you mapped ran: this hold was yours, not part of the egg.
                    if (fire(key, g, s.consumed)) s.eggLongs = 0
                }
            }
            s.longTask = task
            handler.postDelayed(task, key.longPressMs.toLong())
        } else {
            if (!s.pressed) return
            s.pressed = false
            if (key.id == Store.current.plusKeyId) host.plusLight(false)
            s.longTask?.let(handler::removeCallbacks)
            val plus = key.id == Store.current.plusKeyId
            if (s.longFired) {
                s.longFired = false
                s.eggLongs = if (s.eggLongs < 0) -s.eggLongs else 0
                s.lastUp = now()
                return
            }
            if (plus && s.eggLongs >= 2 && s.clicks == 0 && s.downAt - s.lastUp < eggGap) { hatchEgg(s); return }
            s.eggLongs = 0; s.lastUp = now()
            flushEgg(s)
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

    /**
     * Press-pattern mode: each press is short or long (held past the key's hold time). After each
     * release, fire at once if no mapped pattern continues this sequence, else wait for the next press.
     */
    private fun onPatternKey(key: KeyConfig, s: PressState, down: Boolean, consumed: Boolean) {
        if (down) {
            if (s.pressed) return
            s.pressed = true
            s.consumed = consumed
            s.downAt = android.os.SystemClock.uptimeMillis()
            s.finishTask?.let(handler::removeCallbacks); s.finishTask = null
            if (key.id == Store.current.plusKeyId && (consumed || wanted(key).isNotEmpty())) host.plusLight(true)
            s.longFired = false
            s.holdActed = false
            val task = Runnable {
                if (!s.pressed) return@Runnable
                val seq = s.seq + "L"
                if (wantedCodes(key).none { it.length > seq.length && it.startsWith(seq) } || seq.length >= com.pluskey.model.PressCode.MAX) {
                    // Nothing longer starts this way: act now, while still held, instead of waiting for the release.
                    s.longFired = true
                    s.seq = ""
                    if ((seq != "SSS" || key.tripleEnabled) && fireCode(key, seq, s.consumed)) s.holdActed = true
                } else com.pluskey.service.KeyService.instance?.let {
                    // A longer pattern might follow: a light tick so the long press can be felt.
                    com.pluskey.service.Haptics.event(it, com.pluskey.service.Haptics.Event.KEY, com.pluskey.model.HapticStyle.TICK)
                }
            }
            s.longTask = task
            handler.postDelayed(task, key.longPressMs.toLong())
            return
        }
        if (!s.pressed) return
        s.pressed = false
        val plus = key.id == Store.current.plusKeyId
        if (plus) host.plusLight(false)
        s.longTask?.let(handler::removeCallbacks)
        val long = now() - s.downAt >= key.longPressMs
        if (plus) {
            val soon = s.downAt - s.lastUp < eggGap
            // Not when this press finishes a pattern you mapped yourself: that pattern runs instead.
            val mapped = s.seq.isNotEmpty() && wantedCodes(key).any { it.startsWith(s.seq + "S") }
            if (!long && soon && s.eggLongs >= 2 && !mapped) { hatchEgg(s); return }
            flushEgg(s)
            s.eggLongs = if (!long || s.holdActed) 0 else if (soon && s.eggLongs >= 1) s.eggLongs + 1 else 1
            s.lastUp = now()
        }
        // Already acted on while held.
        if (s.longFired) { s.longFired = false; return }
        patternRelease(key, s, long, s.consumed)
    }

    private fun patternRelease(key: KeyConfig, s: PressState, long: Boolean, wasConsumed: Boolean) {
        s.finishTask?.let(handler::removeCallbacks); s.finishTask = null
        s.seq += if (long) "L" else "S"
        val codes = wantedCodes(key)
        val seq = s.seq
        val finish = Runnable {
            s.seq = ""; s.finishTask = null
            if ((seq != "SSS" || key.tripleEnabled) && fireCode(key, seq, wasConsumed)) s.eggLongs = 0
        }
        if (codes.none { it.length > seq.length && it.startsWith(seq) } || seq.length >= com.pluskey.model.PressCode.MAX) finish.run()
        else { s.finishTask = finish; handler.postDelayed(finish, key.multiClickMs.toLong()) }
    }

    private fun fire(key: KeyConfig, gesture: Gesture, consumed: Boolean) = fireCode(key, gesture.code, consumed)

    /** Runs what's mapped to [code]; true if one of your key maps (or flows) took it, not just the button's own job. */
    private fun fireCode(key: KeyConfig, code: String, consumed: Boolean): Boolean {
        val gesture = Gesture.forCode(code)
        val fg = host.foregroundPkg()
        val st = host.screenState()
        if (gesture == Gesture.TRIPLE && !key.tripleEnabled) return false
        val rules = Store.current.bindings.filter { it.keyId == key.id && it.pressCode == code && (it.state == null || it.state == st) }
        // Most specific wins: app + screen state, app, screen state, then everywhere.
        // Gaming mode can give the Plus Key's single press a different job.
        val gameAction = Store.current.gaming.plusAction
        if (gesture == Gesture.SINGLE && key.id == Store.current.plusKeyId && gameAction.type != com.pluskey.model.ActionType.NONE &&
            com.pluskey.toggles.GamingMode.on) { host.perform(Binding(keyId = key.id, gesture = gesture, action = gameAction)); return true }
        val rule = rules.firstOrNull { it.appPkg != null && it.appPkg == fg && it.state != null }
            ?: rules.firstOrNull { it.appPkg != null && it.appPkg == fg }
            ?: rules.firstOrNull { it.appPkg == null && it.state != null }
            ?: rules.firstOrNull { it.appPkg == null }
        val flowWants = gesture != null && gesture in flowGestures(key)
        if (flowWants) com.pluskey.flow.FlowEngine.emit("t_key", mapOf("gesture" to gesture!!.name, "state" to st))
        when {
            rule != null -> host.perform(rule)
            flowWants -> com.pluskey.service.KeyService.instance?.let { com.pluskey.service.Haptics.event(it, com.pluskey.service.Haptics.Event.KEY) }
            consumed && gesture != null -> host.passthrough(key, gesture)
        }
        return rule != null || flowWants
    }
}
