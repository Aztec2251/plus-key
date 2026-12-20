package com.pluskey.toggles

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.pluskey.R
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.shell.ShizukuState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Watches the two things PlusKey depends on, button access (accessibility) and Shizuku, and posts
 * a notification with a one-tap fix when either has been down for a minute. Also runs the
 * automatic backup check, since both wake on the same 15-minute timer.
 */
object Watchdog {
    private const val CH = "watchdog"
    private const val ID_A11Y = 7101
    private const val ID_SHIZUKU = 7102
    const val CHECK = "com.pluskey.watchdog.CHECK"
    const val FIX_A11Y = "com.pluskey.watchdog.FIX_A11Y"
    private var shizukuJob: Job? = null

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        schedule(app)
        FlowEngine.scope.launch {
            ShizukuBridge.state.collect { s ->
                shizukuJob?.cancel()
                if (s == ShizukuState.READY) cancel(app, ID_SHIZUKU)
                else shizukuJob = launch { delay(60_000); check(app) }
            }
        }
        FlowEngine.scope.launch { delay(20_000); check(app) }
    }

    private fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 7100, Intent(ctx, WatchdogReceiver::class.java).setAction(CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi)
    }

    /** Called by the timer and shortly after problems appear. Posts or clears the notifications. */
    fun check(ctx: Context) {
        AutoBackup.runIfDue(ctx)
        com.pluskey.Updater.backgroundCheck(ctx)
        com.pluskey.service.ButtonService.sync(ctx)
        if (!Store.current.watchdog) { cancel(ctx, ID_A11Y); cancel(ctx, ID_SHIZUKU); return }
        if (Store.current.shizukuOnly || A11ySwitch.paused(ctx)) cancel(ctx, ID_A11Y)
        else if (com.pluskey.ui.Setup.accessibilityOn(ctx)) {
            cancel(ctx, ID_A11Y)
            // Switched on but not running: Android stopped it. Start it again quietly.
            A11ySwitch.restartIfStopped(ctx)
        } else {
            // Try to put it back silently first (works once one-tap setup has been done).
            if (com.pluskey.ui.Setup.enableAccessibilityDirect(ctx)) cancel(ctx, ID_A11Y)
            else notify(ctx, ID_A11Y, "Button access is off", "Your Plus Key rules won't work. Tap to turn it back on.",
                PendingIntent.getActivity(ctx, 7103, Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
        }
        if (ShizukuBridge.state.value == ShizukuState.READY) cancel(ctx, ID_SHIZUKU)
        else {
            val open = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!
            notify(ctx, ID_SHIZUKU, "Shizuku isn't connected", "Toggles, flows and the terminal need it. Tap to open Shizuku and start it.",
                PendingIntent.getActivity(ctx, 7104, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
        }
    }

    private fun notify(ctx: Context, id: Int, title: String, text: String, tap: PendingIntent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(NotificationChannel(CH, "Watchdog", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Tells you when button access or Shizuku stops"
        })
        val n = android.app.Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(title).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(true)
            .build()
        runCatching { nm.notify(id, n) }
    }

    private fun cancel(ctx: Context, id: Int) = ctx.getSystemService(NotificationManager::class.java).cancel(id)
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == Watchdog.CHECK) Watchdog.check(ctx)
    }
}

/**
 * Automatic backups into a folder you pick: one file per run ("pluskey-auto-<date>.json"),
 * oldest removed beyond the number to keep.
 */
object AutoBackup {
    private const val PREFIX = "pluskey-auto-"

    fun runIfDue(ctx: Context) {
        val c = Store.current
        if (!c.autoBackup || c.backupFolder.isEmpty()) return
        val prefs = ctx.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)
        val last = prefs.getLong("last", 0)
        if (System.currentTimeMillis() - last < c.backupEveryDays * 86_400_000L - 600_000L) return
        if (runNow(ctx) == null) prefs.edit().putLong("last", System.currentTimeMillis()).apply()
    }

    /** Writes a backup now. Returns null on success, else what went wrong. */
    fun runNow(ctx: Context): String? = runCatching {
        val c = Store.current
        val tree = android.net.Uri.parse(c.backupFolder)
        val dir = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,
            android.provider.DocumentsContract.getTreeDocumentId(tree))
        val name = PREFIX + java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"
        val doc = android.provider.DocumentsContract.createDocument(ctx.contentResolver, dir, "application/json", name)
            ?: return "Couldn't create the file"
        ctx.contentResolver.openOutputStream(doc, "wt")!!.use { it.write(Store.export().toByteArray()) }
        ctx.getSharedPreferences("auto_backup", Context.MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).apply()
        prune(ctx, tree, c.backupKeep)
        null
    }.getOrElse { it.message ?: it.javaClass.simpleName }

    private fun prune(ctx: Context, tree: android.net.Uri, keep: Int) {
        val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,
            android.provider.DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>() // name, doc id
        ctx.contentResolver.query(kids, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val n = cur.getString(0) ?: continue
                if (n.startsWith(PREFIX)) found += n to cur.getString(1)
            }
        }
        found.sortedByDescending { it.first }.drop(keep.coerceAtLeast(1)).forEach { (_, id) ->
            runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver,
                android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    fun lastRun(ctx: Context) = ctx.getSharedPreferences("auto_backup", Context.MODE_PRIVATE).getLong("last", 0)
}
