package com.pluskey.wear

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import com.pluskey.watch.WatchVersion
import kotlinx.coroutines.launch
import java.io.InputStream

/**
 * Updates the watch app from an APK the phone sends over the Wearable link. Installs it with Android's own
 * package installer; the watch may ask you to confirm. Needs "install unknown apps" allowed for PlusKey
 * (once, with adb: appops set com.pluskey REQUEST_INSTALL_PACKAGES allow).
 */
object SelfUpdate {
    fun version(ctx: Context): WatchVersion {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return WatchVersion(pi.longVersionCode, pi.versionName ?: "", ctx.packageManager.canRequestPackageInstalls(), WatchShizuku.summary())
    }

    suspend fun publishVersion(ctx: Context) {
        WatchLink.put(ctx, WatchPaths.VERSION, WatchJson.encodeToString(WatchVersion.serializer(), version(ctx)))
    }

    fun status(ctx: Context, text: String) {
        WatchActions.toast(ctx, text)
        W.scope.launch { WatchLink.send(ctx, WatchPaths.INSTALL_STATUS, text) }
    }

    /** Streams the APK straight into an install session and commits it. Runs off the main thread. */
    fun install(ctx: Context, apk: InputStream) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            apk.close()
            status(ctx, "The watch won't let PlusKey install updates yet. Allow it once with adb (see the phone app).")
            return
        }
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            // An app updating itself can skip the confirmation on Android 12+; the watch decides.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("pluskey-watch.apk", 0, -1).use { out ->
                    apk.use { it.copyTo(out) }
                    s.fsync(out)
                }
                val done = PendingIntent.getBroadcast(ctx, 7711, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                status(ctx, "Installing the update…")
                s.commit(done.intentSender)
            }
        } catch (t: Throwable) {
            runCatching { installer.abandonSession(id) }
            status(ctx, "Update failed: ${t.message}")
        }
    }
}

/** The package installer's answer. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                SelfUpdate.status(ctx, "Confirm the update on the watch")
                runCatching { ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> SelfUpdate.status(ctx, "Watch app updated")
            else -> SelfUpdate.status(ctx, "Update failed: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown reason"))
        }
    }
}

/** After an update, tell the phone the new version. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        W.scope.launch {
            SelfUpdate.publishVersion(ctx)
            WatchLink.send(ctx, WatchPaths.INSTALL_STATUS, "Watch app updated to ${SelfUpdate.version(ctx).name}")
            pending.finish()
        }
    }
}
