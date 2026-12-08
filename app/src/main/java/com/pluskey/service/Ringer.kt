package com.pluskey.service

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.widget.Toast
import com.pluskey.model.ActionType
import com.pluskey.shell.ShizukuBridge

/** Ring / vibrate / silent for button actions. Silent needs Do Not Disturb access, granted through Shizuku if missing. */
object Ringer {
    fun set(ctx: Context, type: ActionType) {
        val am = ctx.getSystemService(AudioManager::class.java)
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
        if (runCatching { am.ringerMode = mode }.isSuccess) {
            Toast.makeText(ctx, "Ringer: $name", Toast.LENGTH_SHORT).show()
            return
        }
        // Usually missing Do Not Disturb access: grant it through Shizuku, then try again.
        if (!nm.isNotificationPolicyAccessGranted) {
            ShizukuBridge.execAsync("cmd notification allow_dnd ${ctx.packageName}")
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val ok = runCatching { am.ringerMode = mode }.isSuccess
                Toast.makeText(ctx, if (ok) "Ringer: $name" else "Couldn't change the ringer: needs Do Not Disturb access", Toast.LENGTH_SHORT).show()
            }, 600)
        }
    }
}
