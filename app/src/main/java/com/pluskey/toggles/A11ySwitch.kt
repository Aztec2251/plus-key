package com.pluskey.toggles

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.pluskey.service.KeyService
import com.pluskey.shell.Sh
import kotlinx.coroutines.launch

/**
 * Turns PlusKey's accessibility service off and on (a toggle: @app a11y on|off|status), e.g. for banking apps
 * that refuse to open while one is on. While it's switched off here, PlusKey and the watchdog don't turn it
 * back on by themselves.
 */
object A11ySwitch {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("a11y_switch", Context.MODE_PRIVATE)

    /** Switched off on purpose: don't silently re-enable. */
    fun paused(ctx: Context) = prefs(ctx).getBoolean("paused", false)
    fun clearPause(ctx: Context) = prefs(ctx).edit().putBoolean("paused", false).apply()

    private fun component(ctx: Context) = ComponentName(ctx, KeyService::class.java).flattenToString()

    /** The enabled-services list with PlusKey's service added or taken out (others kept as they are). */
    fun withService(list: String?, service: String, on: Boolean): String {
        val rest = list.orEmpty().split(':').filter { it.isNotBlank() && !it.equals(service, ignoreCase = true) }
        return (if (on) rest + service else rest).joinToString(":")
    }

    suspend fun set(ctx: Context, on: Boolean): Toggles.Result {
        val app = ctx.applicationContext
        val cr = app.contentResolver
        prefs(app).edit().putBoolean("paused", !on).apply()
        val next = withService(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), component(app), on)
        val enabled = if (on || next.isNotEmpty()) "1" else "0"
        // Directly when PlusKey holds WRITE_SECURE_SETTINGS (one-tap setup grants it), otherwise through Shizuku.
        val direct = runCatching {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
            Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, enabled)
        }.getOrDefault(false)
        if (!direct) {
            val cmd = (if (next.isEmpty()) "settings delete secure enabled_accessibility_services"
                else "settings put secure enabled_accessibility_services ${Sh.q(next)}") +
                "; settings put secure accessibility_enabled $enabled"
            val r = Toggles.exec(cmd)
            if (!r.ok) { prefs(app).edit().putBoolean("paused", on).apply(); return r }
        }
        return Toggles.Result(true, if (on) "on" else "off")
    }

    fun status(ctx: Context) = if (com.pluskey.ui.Setup.accessibilityOn(ctx)) "on" else "off"

    /** Switched on in Android's settings, but the service isn't running (Android stopped it, e.g. after an error). */
    fun stopped(ctx: Context) = com.pluskey.ui.Setup.accessibilityOn(ctx) && KeyService.instance == null &&
        !paused(ctx) && !com.pluskey.model.Store.current.shizukuOnly

    /** Off and on again, which makes Android start the service afresh. */
    suspend fun restart(ctx: Context): Toggles.Result {
        val app = ctx.applicationContext
        prefs(app).edit().putLong("restarted", System.currentTimeMillis()).apply()
        val off = set(app, false)
        if (!off.ok) { prefs(app).edit().putBoolean("paused", false).apply(); return off }
        kotlinx.coroutines.delay(700)
        val on = set(app, true)
        // Not switched off on purpose: if it didn't come back, the watchdog may still turn it on later.
        if (!on.ok) prefs(app).edit().putBoolean("paused", false).apply()
        return on
    }

    private const val AUTO_GAP_MS = 10 * 60_000L
    @Volatile private var checking = false

    /**
     * When the service has stopped while still switched on, restarts it quietly: after a short wait (it may just be
     * starting), and at most every 10 minutes, so PlusKey never fights the system in a loop.
     */
    fun restartIfStopped(ctx: Context) {
        val app = ctx.applicationContext
        if (checking || !stopped(app)) return
        if (System.currentTimeMillis() - prefs(app).getLong("restarted", 0) < AUTO_GAP_MS) return
        checking = true
        com.pluskey.flow.FlowEngine.scope.launch {
            try {
                kotlinx.coroutines.delay(5000)
                if (stopped(app)) restart(app)
            } finally { checking = false }
        }
    }
}
