package com.pluskey.toggles

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.launch

/**
 * "Full charge before alarms": a set time before your next alarm (from the clock app), the
 * charge limit goes to 100 %. Optionally it goes back to the previous limit when the alarm rings.
 * Re-planned whenever the next alarm changes, the setting changes, or the phone restarts.
 */
object AlarmCharge {
    const val KEY = "regular_charge_protection_open_power_level"
    private const val ACTION_FULL = "com.pluskey.CHARGE_FULL"
    private const val ACTION_RESTORE = "com.pluskey.CHARGE_RESTORE"

    private fun pi(ctx: Context, action: String) = PendingIntent.getBroadcast(
        ctx, action.hashCode(), Intent(ctx, AlarmChargeReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun nextAlarm(ctx: Context): Long? = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime

    /** When the limit will go to 100 % for the next alarm, or null. */
    fun plannedAt(ctx: Context): Long? = nextAlarm(ctx)?.let { it - Store.current.alarmChargeMinutes * 60_000L }

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi(ctx, ACTION_FULL))
        val c = Store.current
        if (!c.alarmCharge) return
        val alarm = nextAlarm(ctx) ?: return
        val at = alarm - c.alarmChargeMinutes * 60_000L
        val now = System.currentTimeMillis()
        if (at <= now) {
            // Already inside the window (alarm set late, or the setting just turned on).
            val prefs = ctx.getSharedPreferences("alarm_charge", Context.MODE_PRIVATE)
            if (alarm > now && prefs.getLong("done_for", 0) != alarm) {
                prefs.edit().putLong("done_for", alarm).apply()
                apply(ctx, full = true)
            }
        } else set(am, at, pi(ctx, ACTION_FULL))
    }

    private fun set(am: AlarmManager, at: Long, p: PendingIntent) {
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
    }

    /** Sets the limit (through the Charge limit toggle if you have one, so its tile updates). */
    fun apply(ctx: Context, full: Boolean) {
        val prefs = ctx.getSharedPreferences("alarm_charge", Context.MODE_PRIVATE)
        FlowEngine.scope.launch {
            val t = Store.current.toggles.firstOrNull { it.isCycle && it.onCmd.contains(KEY) }
            val value = if (full) {
                val cur = Toggles.exec("settings get system $KEY").output.trim()
                if (cur != "100" && cur.toIntOrNull() != null) prefs.edit().putString("previous", cur).apply()
                "100"
            } else prefs.getString("previous", null) ?: return@launch
            val r = if (t != null) Toggles.setValue(ctx, t, value) else Toggles.exec("settings put system $KEY $value")
            FlowEngine.log("Charge before alarm", if (r.ok) "charge limit set to $value%" else "couldn't set charge limit: ${r.output}")
            if (full && r.ok && Store.current.alarmChargeRestore) {
                nextAlarm(ctx)?.let { set(ctx.getSystemService(AlarmManager::class.java), it, pi(ctx, ACTION_RESTORE)) }
            }
            if (!full) prefs.edit().remove("previous").apply()
        }
    }

    fun onReceive(ctx: Context, action: String?) {
        when (action) {
            ACTION_FULL -> if (Store.current.alarmCharge) {
                nextAlarm(ctx)?.let { ctx.getSharedPreferences("alarm_charge", Context.MODE_PRIVATE).edit().putLong("done_for", it).apply() }
                apply(ctx, full = true)
            }
            ACTION_RESTORE -> if (Store.current.alarmChargeRestore) apply(ctx, full = false)
            else -> schedule(ctx) // next alarm changed / phone restarted
        }
        if (action == ACTION_RESTORE) schedule(ctx)
    }
}

class AlarmChargeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = AlarmCharge.onReceive(ctx, i.action)
}
