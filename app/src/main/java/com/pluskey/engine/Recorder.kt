package com.pluskey.engine

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent

/**
 * "Press the button now" capture. Waits briefly after the first event so that, if both the
 * accessibility service and the raw reader saw the press, it records the key code as well.
 */
object Recorder {
    data class Result(val scanCode: Int, val keyCode: Int, val device: String) {
        val label: String
            get() = when {
                keyCode == KeyEvent.KEYCODE_VOLUME_UP || scanCode == 115 -> "Volume up"
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || scanCode == 114 -> "Volume down"
                scanCode == 116 -> "Power"
                keyCode != 0 -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
                    .lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                else -> "Key $scanCode" + if (device.isNotEmpty()) " ($device)" else ""
            }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var callback: ((Result) -> Unit)? = null
    private var pending: Result? = null
    private val upsToSwallow = mutableSetOf<Int>()

    val active get() = callback != null

    fun start(cb: (Result) -> Unit) {
        cancel()
        callback = cb
    }

    fun cancel() {
        callback = null
        pending = null
        handler.removeCallbacksAndMessages(null)
    }

    fun deliver(scan: Int, keyCode: Int, device: String) {
        if (keyCode != 0) upsToSwallow += scan
        val p = pending
        if (p == null) {
            pending = Result(scan, keyCode, device)
            handler.postDelayed(::finish, 400)
        } else if (p.scanCode == scan) {
            pending = p.copy(
                keyCode = if (keyCode != 0) keyCode else p.keyCode,
                device = p.device.ifEmpty { device },
            )
        }
    }

    /** After recording ends, the matching key-up still has to be hidden from the system. */
    fun swallowingUp(scan: Int, action: Int): Boolean =
        action == KeyEvent.ACTION_UP && upsToSwallow.remove(scan)

    private fun finish() {
        val r = pending ?: return
        val cb = callback
        callback = null
        pending = null
        cb?.invoke(r)
    }
}
