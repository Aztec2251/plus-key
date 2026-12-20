package com.pluskey.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.pluskey.CrashLog
import com.pluskey.R
import com.pluskey.model.Store
import com.pluskey.shell.Sh
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.A11ySwitch

/**
 * Shizuku-only mode: keeps PlusKey running (with a quiet notification) so the buttons, read through Shizuku, keep
 * working without the accessibility service. Without it, Android would freeze or close PlusKey in the background.
 */
class ButtonService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Buttons without accessibility", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps PlusKey running so your buttons work through Shizuku"
            setShowBadge(false)
        })
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 7201, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle("Buttons are on")
            .setContentText("PlusKey is listening for your buttons through Shizuku.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        }
        if (started.isFailure) {
            CrashLog.caught(this, "button service", started.exceptionOrNull()!!)
            stopSelf()
            return START_NOT_STICKY
        }
        // Started as a foreground service, it must go to the foreground before it may stop (or Android closes PlusKey).
        if (!Store.current.shizukuOnly) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        ShizukuBridge.refresh()
        return START_STICKY
    }

    companion object {
        private const val CH = "buttons"
        private const val ID = 7200

        /** Starts or stops the service to match the setting. Safe to call any time. */
        fun sync(ctx: Context) {
            val app = ctx.applicationContext
            val i = Intent(app, ButtonService::class.java)
            if (Store.current.shizukuOnly) {
                // Android only lets this start from the background in some cases (after boot, after an update, or
                // when PlusKey has no battery limits); otherwise it starts the next time PlusKey is opened.
                runCatching { app.startForegroundService(i) }.onFailure { CrashLog.caught(app, "start button service", it) }
            } else runCatching { app.stopService(i) }
        }
    }
}

/** Switches Shizuku-only mode on or off, with what each needs. */
object ShizukuOnly {
    suspend fun set(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        Store.update { it.copy(shizukuOnly = on) }
        val pkg = Sh.q(app.packageName)
        if (on) {
            // The app in front (for per-app rules), the edge light over other apps, and no battery limits.
            ShizukuBridge.exec("appops set $pkg GET_USAGE_STATS allow; appops set $pkg SYSTEM_ALERT_WINDOW allow; " +
                "dumpsys deviceidle whitelist +${app.packageName}; cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            if (com.pluskey.ui.Setup.accessibilityOn(app)) A11ySwitch.set(app, false)
        } else if (!com.pluskey.ui.Setup.accessibilityOn(app)) A11ySwitch.set(app, true)
        ButtonService.sync(app)
    }
}

/** Starts Shizuku-only mode again after a restart or an update (Android allows it then). */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) ButtonService.sync(ctx)
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) com.pluskey.Updater.onUpdated(ctx)
    }
}
