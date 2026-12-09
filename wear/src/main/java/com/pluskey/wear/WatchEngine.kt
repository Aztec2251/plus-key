package com.pluskey.wear

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.pluskey.watch.WatchAction
import com.pluskey.watch.WatchCodes
import com.pluskey.watch.WatchConfig
import com.pluskey.watch.WatchKey

/**
 * Turns button presses into press codes ("S", "SS", "L", "SL", patterns…) and runs what's mapped.
 * It doesn't wait when it doesn't need to: a press fires the moment no longer mapping could still follow it,
 * and a long press fires while you're still holding when nothing longer starts with it.
 */
class WatchEngine(
    /** Runs an action; the flag says whether to buzz. */
    private val run: (WatchAction, Boolean) -> Unit,
    private val tick: () -> Unit,
    /** Plays presses back to the system when they turned out not to be mapped (keyCode, scanCode, presses). */
    private val replay: (Int, Int, String) -> Unit = { _, _, _ -> },
) {
    private val main = Handler(Looper.getMainLooper())
    private var key: WatchKey? = null
    private var seq = ""
    private var down = false
    private var downAt = 0L
    private var swallowUp = false
    private var lastCode = 0
    private var lastScan = 0

    private fun cfg(): WatchConfig = W.store.current

    fun keyFor(ev: KeyEvent): WatchKey? = cfg().keys.firstOrNull { k ->
        k.keyCode == ev.keyCode && (k.scanCode == 0 || ev.scanCode == 0 || k.scanCode == ev.scanCode) ||
            k.scanCode != 0 && k.scanCode == ev.scanCode
    }

    private fun mapped(k: WatchKey) = cfg().bindings.any { it.keyId == k.id && it.action.type != com.pluskey.watch.WatchActionType.NONE }

    private fun longer(k: WatchKey, code: String) =
        cfg().bindings.any { it.keyId == k.id && it.code.length > code.length && it.code.startsWith(code) }

    /** Returns true if the event was taken (the button's own job is replaced). */
    fun onKeyEvent(ev: KeyEvent): Boolean {
        val k = keyFor(ev)
        if (k == null) {
            if (ev.repeatCount == 0) WLog.add("key ${ev.keyCode} (scan ${ev.scanCode}) ${act(ev)}: not a learned button")
            return false
        }
        if (!mapped(k)) {
            if (ev.repeatCount == 0) WLog.add("${k.label} ${act(ev)}: nothing mapped on it")
            return false
        }
        if (ev.repeatCount > 0) return true
        lastCode = ev.keyCode; lastScan = ev.scanCode
        if (ev.action == KeyEvent.ACTION_DOWN) onDown(k) else if (ev.action == KeyEvent.ACTION_UP) onUp(k)
        return true
    }

    private val finish = Runnable { fire() }
    private fun act(ev: KeyEvent) = if (ev.action == KeyEvent.ACTION_DOWN) "down" else "up"

    private val longPress = Runnable {
        val k = key ?: return@Runnable
        WLog.add("${k.label}: held past ${cfg().longPressMs} ms (no release seen yet)")
        tick()
        val code = seq + "L"
        if (!longer(k, code)) { seq = code; swallowUp = true; fire() }
    }

    private fun onDown(k: WatchKey) {
        main.removeCallbacks(finish)
        if (key?.id != k.id) { seq = ""; key = k }
        down = true; downAt = SystemClock.uptimeMillis(); swallowUp = false
        main.postDelayed(longPress, cfg().longPressMs.toLong())
    }

    private fun onUp(k: WatchKey) {
        main.removeCallbacks(longPress)
        if (!down) return
        down = false
        if (swallowUp) { swallowUp = false; return }
        seq += if (SystemClock.uptimeMillis() - downAt >= cfg().longPressMs) "L" else "S"
        if (seq.length >= WatchCodes.MAX || !longer(k, seq)) fire()
        else main.postDelayed(finish, cfg().multiClickMs.toLong())
    }

    private fun fire() {
        val k = key ?: return
        val code = seq
        seq = ""
        val b = cfg().binding(k.id, code)
        WLog.add("${k.label}: press ${WatchCodes.show(code)} → " + (b?.action?.title() ?: "nothing set, handing it back"))
        if (b == null || b.action.type == com.pluskey.watch.WatchActionType.NONE) {
            replay(if (lastCode != 0) lastCode else k.keyCode, lastScan, code); return
        }
        run(b.action, b.vibrate ?: cfg().vibrate)
    }
}
