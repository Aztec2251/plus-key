package com.pluskey.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.pluskey.service.KeyService
import com.pluskey.service.MediaListener
import com.pluskey.shell.ShizukuBridge

object Setup {
    private fun a11yComponent(ctx: Context) = ComponentName(ctx, KeyService::class.java).flattenToString()

    /** The service is actually connected (not just switched on in Android's settings). */
    fun accessibilityRunning() = KeyService.instance != null

    fun accessibilityOn(ctx: Context): Boolean {
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return list.split(':').any { it.equals(a11yComponent(ctx), ignoreCase = true) }
    }

    fun mediaAccessOn(ctx: Context) =
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    private fun canWriteSecure(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Turns the accessibility service on by writing the secure setting (no Settings screen). */
    fun enableAccessibilityDirect(ctx: Context): Boolean {
        // Switched off on purpose with the "PlusKey accessibility" toggle, or buttons run on Shizuku alone: leave it off.
        if (com.pluskey.toggles.A11ySwitch.paused(ctx) || com.pluskey.model.Store.current.shizukuOnly) return false
        if (!canWriteSecure(ctx) || accessibilityOn(ctx)) return accessibilityOn(ctx)
        val cr = ctx.contentResolver
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val next = listOf(cur, a11yComponent(ctx)).filter { it.isNotEmpty() }.joinToString(":")
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
        Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "1")
        return true
    }

    /** Allowed to run in the background (no battery optimization for this app). */
    fun backgroundOk(ctx: Context) =
        ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    private suspend fun allowBackgroundShell(pkg: String) = ShizukuBridge.exec(
        "dumpsys deviceidle whitelist +$pkg; cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow; " +
            "cmd appops set $pkg RUN_IN_BACKGROUND allow; cmd appops set $pkg WAKE_LOCK allow"
    )

    /** Quietly through Shizuku when it's running, otherwise the system's "Let app always run in background?" prompt. */
    suspend fun requestBackground(ctx: Context) {
        if (backgroundOk(ctx)) return
        if (ShizukuBridge.state.value == com.pluskey.shell.ShizukuState.READY) {
            allowBackgroundShell(ctx.packageName)
            if (backgroundOk(ctx)) return
        }
        runCatching {
            ctx.startActivity(android.content.Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * One-tap setup over Shizuku: grants WRITE_SECURE_SETTINGS (so the app can re-enable itself
     * after updates or if the system turns it off), then enables accessibility + media access.
     * Also gets around Android's "restricted setting" block for sideloaded apps.
     */
    suspend fun autoSetup(ctx: Context): Boolean {
        val pkg = ctx.packageName
        ShizukuBridge.exec("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS") ?: return false
        ShizukuBridge.exec("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")
        ShizukuBridge.exec("cmd notification allow_dnd $pkg") // ringer / volume blocks in flows
        ShizukuBridge.exec("appops set $pkg SCHEDULE_EXACT_ALARM allow") // time triggers
        allowBackgroundShell(pkg)
        ShizukuBridge.exec("cmd notification allow_listener ${ComponentName(ctx, MediaListener::class.java).flattenToString()}")
        com.pluskey.toggles.A11ySwitch.clearPause(ctx)
        enableAccessibilityDirect(ctx)
        return true
    }
}
