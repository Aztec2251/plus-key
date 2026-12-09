package com.pluskey.service

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.widget.Toast
import com.pluskey.model.ActionType
import com.pluskey.shell.ShizukuBridge

/** Ring / vibrate / silent for button actions. Silent needs Do Not Disturb access, granted through Shizuku if missing. */
object Ringer {
    /** Position of a ringer mode in the popup: sound, vibrate, silent. */
    fun slot(mode: Int) = when (mode) { AudioManager.RINGER_MODE_NORMAL -> 0; AudioManager.RINGER_MODE_VIBRATE -> 1; else -> 2 }

    /** [shown] gets the old and new mode once the change has worked (to show the popup); a toast says if it couldn't. */
    fun set(ctx: Context, type: ActionType, shown: ((from: Int, to: Int) -> Unit)? = null) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val from = am.ringerMode
        val mode = when (type) {
            ActionType.RINGER_SOUND -> AudioManager.RINGER_MODE_NORMAL
            ActionType.RINGER_VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
            ActionType.RINGER_SILENT -> AudioManager.RINGER_MODE_SILENT
            else -> when (am.ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
        }
        val name = when (mode) { AudioManager.RINGER_MODE_NORMAL -> "Sound"; AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"; else -> "Silent" }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        fun done() { if (shown != null) shown(from, mode) else Toast.makeText(ctx, "Ringer: $name", Toast.LENGTH_SHORT).show() }
        if (runCatching { am.ringerMode = mode }.isSuccess) { done(); return }
        // Usually missing Do Not Disturb access: grant it through Shizuku, then try again.
        if (!nm.isNotificationPolicyAccessGranted) {
            ShizukuBridge.execAsync("cmd notification allow_dnd ${ctx.packageName}")
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (runCatching { am.ringerMode = mode }.isSuccess) done()
                else Toast.makeText(ctx, "Couldn't change the ringer: needs Do Not Disturb access", Toast.LENGTH_SHORT).show()
            }, 600)
        }
    }
}
