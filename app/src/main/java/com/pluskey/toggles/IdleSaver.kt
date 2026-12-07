package com.pluskey.toggles

import android.content.Context
import android.os.PowerManager
import com.pluskey.flow.FlowEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Idle battery saver: battery saver on the moment the screen turns off, off again the moment it
 * turns on. If battery saver was already on (you turned it on yourself), it's left alone.
 * Switched with the in-app flag "idlesaver" (Settings card, or a toggle: @app idlesaver on|off|status).
 */
object IdleSaver {
    const val FLAG = "idlesaver"
    private var job: Job? = null

    fun onScreen(ctx: Context, screenOn: Boolean) {
        val prefs = ctx.getSharedPreferences("idle_saver", Context.MODE_PRIVATE)
        val ours = prefs.getBoolean("ours", false)
        if (!Toggles.flag(FLAG) && !ours) return
        job?.cancel() // quick off/on: the newest event wins
        job = FlowEngine.scope.launch {
            if (!screenOn) {
                if (!Toggles.flag(FLAG)) return@launch
                if (ctx.getSystemService(PowerManager::class.java).isPowerSaveMode) return@launch // already on: not ours
                if (Toggles.exec("cmd power set-mode 1").ok) prefs.edit().putBoolean("ours", true).apply()
            } else if (ours) {
                if (Toggles.exec("cmd power set-mode 0").ok) prefs.edit().putBoolean("ours", false).apply()
            }
        }
    }
}
