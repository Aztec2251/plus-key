package com.pluskey.toggles

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bypass charging at the limit: while plugged in and the battery is at (or above) the charge
 * limit, `bypass_charge_state` goes to 1, so the phone runs from the charger instead of the battery.
 * It goes back to 0 when unplugged, when the battery drops 2 % below the limit, or when the limit
 * is raised (e.g. to 100 % before an alarm), so charging can continue. Only bypass this turned on
 * is turned off: if you switched it on yourself, it's left alone.
 */
object BypassCharge {
    const val KEY = "bypass_charge_state"
    private val mutex = Mutex()
    private var last: Triple<Int, Boolean, Boolean>? = null

    data class Status(val level: Int, val plugged: Boolean, val limit: Int?, val bypass: Boolean?)
    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("bypass_charge", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = onBattery(app, i)
        }, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // The limit changing (by hand, a toggle, or before an alarm) re-checks straight away.
        runCatching {
            app.contentResolver.registerContentObserver(
                Settings.System.getUriFor(AlarmCharge.KEY), false,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = check(app, force = true)
                },
            )
        }
    }

    private fun onBattery(ctx: Context, i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val key = Triple(level, plugged, Store.current.bypassAtLimit)
        if (key == last) return // the broadcast repeats a lot; only act on real changes
        last = key
        evaluate(ctx, level, plugged)
    }

    /** Re-checks now, e.g. after the setting or the limit changed. */
    fun check(ctx: Context, force: Boolean = false) {
        if (force) last = null
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        onBattery(ctx, i)
    }

    private fun evaluate(ctx: Context, level: Int, plugged: Boolean) {
        val enabled = Store.current.bypassAtLimit
        val p = prefs(ctx)
        val ours = p.getBoolean("ours", false)
        if (!enabled && !ours) { _status.value = Status(level, plugged, null, null); return }
        // Paced charging before an alarm drives bypass itself until it's done.
        if (PacedCharge.active) { _status.value = Status(level, plugged, 100, null); return }
        FlowEngine.scope.launch {
            mutex.withLock {
                val r = Toggles.exec("echo \"$(settings get system ${AlarmCharge.KEY}) $(settings get system $KEY)\"")
                if (!r.ok) return@withLock
                val parts = r.output.trim().split(Regex("\\s+"))
                val limit = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(1, 100) ?: 100
                val bypass = parts.getOrNull(1) == "1"
                _status.value = Status(level, plugged, limit, bypass)
                val want: Boolean? = when {
                    !enabled || !plugged -> if (ours && bypass) false else null
                    level >= limit -> if (!bypass) true else null
                    level <= limit - 2 -> if (ours && bypass) false else null
                    else -> null
                }
                if (want == null) {
                    if (!bypass && ours) p.edit().putBoolean("ours", false).apply()
                    return@withLock
                }
                val s = Toggles.exec("settings put system $KEY ${if (want) 1 else 0}")
                if (s.ok) {
                    p.edit().putBoolean("ours", want).apply()
                    _status.value = Status(level, plugged, limit, want)
                }
                val why = when {
                    want -> "at $level%, limit $limit%"
                    !plugged -> "unplugged"
                    !enabled -> "turned off"
                    else -> "below the $limit% limit, charging again"
                }
                FlowEngine.log("Bypass charging", (if (want) "on" else "off") + " ($why)" + if (!s.ok) ": failed, ${s.output}" else "")
            }
        }
    }
}
