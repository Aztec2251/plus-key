package com.pluskey.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import com.pluskey.model.Store
import com.pluskey.shell.IKeyListener
import com.pluskey.shell.ShizukuBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Meeting point for the two key sources:
 *  - KeyEvents from the accessibility service (can be swallowed, screen on only)
 *  - raw evdev events from Shizuku (any key incl. Plus Key, works with screen off, can't be swallowed)
 *
 * A key the accessibility service has seen (keyCode != 0) is owned by it while the screen is on;
 * raw events take over when the screen is off. That stops one press counting twice.
 */
object KeyHub {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var engine: KeyEngine? = null
    private var power: PowerManager? = null

    fun init(ctx: Context) {
        power = ctx.getSystemService(PowerManager::class.java)
    }

    private val rawListener = object : IKeyListener.Stub() {
        override fun onRawKey(code: Int, value: Int, device: String) {
            main.post { onRaw(code, value, device) }
        }
    }

    fun startRawMonitor() {
        val s = ShizukuBridge.service ?: return
        Thread { runCatching { s.startKeyMonitor(rawListener) } }.start()
    }

    /** Last raw events, newest first, for the Button tester. */
    private val _rawLog = MutableStateFlow<List<String>>(emptyList())
    val rawLog: StateFlow<List<String>> get() = _rawLog

    private fun onRaw(code: Int, value: Int, device: String) {
        if (value == 2) return // kernel auto-repeat
        if (code == KEY_POWER) emergency(value == 1)
        val name = if (code >= 0x1000) "switch ${code - 0x1000}" else "key $code (0x${code.toString(16)})"
        _rawLog.value = (listOf("${if (value == 1) "down" else "up  "}  $name  · $device") + _rawLog.value).take(30)
        if (Recorder.active) {
            if (value == 1) Recorder.deliver(code, 0, device)
            return
        }
        if (PressRecorder.handle(code, value == 1)) return
        val e = engine ?: return
        val key = Store.current.keyByScan(code) ?: return
        val screenOn = power?.isInteractive != false
        if (key.keyCode != 0 && screenOn) return // accessibility handles it
        e.onKey(code, value == 1, consumed = false)
    }

    /* ---------- emergency off ---------- */

    private const val KEY_POWER = 116
    private const val EMERGENCY_MS = 10_000L
    private val emergencyTask = Runnable {
        if (Store.current.remapsPaused) return@Runnable
        Store.update { it.copy(remapsPaused = true) }
        val app = com.pluskey.flow.FlowEngine.app
        runCatching {
            val v = app.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
            v.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400, 150, 700), -1))
        }
        android.widget.Toast.makeText(app, "PlusKey: all button remaps are off. Turn them back on from the Plus Key page.",
            android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * Holding power for 10 seconds turns every remap off, whatever is mapped, in case a remap ever gets in the
     * way. Read through Shizuku (Android never gives apps the power button), so it needs Shizuku running.
     */
    private fun emergency(down: Boolean) {
        main.removeCallbacks(emergencyTask)
        if (down) main.postDelayed(emergencyTask, EMERGENCY_MS)
    }

    /** Called from the accessibility service. Returns true to swallow the event. */
    fun onKeyEvent(ev: KeyEvent): Boolean {
        val scan = ev.scanCode
        if (scan == 0) return false // injected/virtual key
        if (Recorder.active) {
            if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) Recorder.deliver(scan, ev.keyCode, "")
            else Recorder.swallowingUp(scan, ev.action)
            return true
        }
        if (Recorder.swallowingUp(scan, ev.action)) return true
        if (PressRecorder.handle(scan, ev.action == KeyEvent.ACTION_DOWN, ev.repeatCount > 0)) return true
        val e = engine ?: return false
        if (ev.repeatCount > 0) return e.isPressConsumed(scan)
        val down = ev.action == KeyEvent.ACTION_DOWN
        val consume = if (down) e.isBound(scan) else e.isPressConsumed(scan)
        e.onKey(scan, down, consume)
        return consume
    }
}
