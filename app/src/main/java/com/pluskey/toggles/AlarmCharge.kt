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
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("alarm_charge", Context.MODE_PRIVATE)

    /** Only alarms that ring between the "from" and "to" hours (default 2:00–10:00) count. */
    fun qualifies(alarm: Long): Boolean {
        val c = Store.current
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = alarm }
        val m = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val from = c.alarmChargeFrom * 60; val to = c.alarmChargeTo * 60
        return if (from <= to) m in from until to else m >= from || m < to
    }

    /**
     * Works out what should happen now and plans the next step. Called when the next alarm
     * changes (set, changed, cancelled, rang), the setting changes, and at start-up.
     */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi(ctx, ACTION_FULL))
        val c = Store.current
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val alarm = nextAlarm(ctx)?.takeIf { qualifies(it) }
        val active = p.getLong("active_for", 0) // alarm we raised the limit for, 0 = none

        if (active != 0L && (alarm != active || !c.alarmCharge)) {
            val rang = now >= active - 60_000
            val inNewWindow = !rang && c.alarmCharge && alarm != null && now >= alarm - c.alarmChargeMinutes * 60_000L
            if (inNewWindow) {
                // Alarm moved to another time that's also within the window: stay at 100 %.
                p.edit().putLong("active_for", alarm!!).apply()
                if (c.alarmChargeRestore) set(am, alarm, pi(ctx, ACTION_RESTORE))
            } else {
                // The alarm rang, or was cancelled before ringing, or the feature was switched off.
                am.cancel(pi(ctx, ACTION_RESTORE))
                p.edit().remove("active_for").apply()
                if (c.alarmChargeRestore) apply(ctx, full = false, reason = if (rang) "alarm rang" else "alarm cancelled")
            }
        }

        PacedCharge.tick()
        // Paced charging handles the alarm itself.
        if (!c.alarmCharge || c.alarmChargePaced || alarm == null || p.getLong("active_for", 0) == alarm) return
        val at = alarm - c.alarmChargeMinutes * 60_000L
        if (at <= now) apply(ctx, full = true, alarm = alarm) // already inside the window
        else set(am, at, pi(ctx, ACTION_FULL))
    }

    private fun set(am: AlarmManager, at: Long, p: PendingIntent) {
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
    }

    /** Sets the limit (through the Charge limit toggle if you have one, so its tile updates). */
    private fun apply(ctx: Context, full: Boolean, alarm: Long = 0, reason: String = "") {
        val p = prefs(ctx)
        if (full) {
            p.edit().putLong("active_for", alarm).apply()
            if (Store.current.alarmChargeRestore) set(ctx.getSystemService(AlarmManager::class.java), alarm, pi(ctx, ACTION_RESTORE))
        }
        FlowEngine.scope.launch {
            val t = Store.current.toggles.firstOrNull { it.isCycle && it.onCmd.contains(KEY) }
            val value = if (full) {
                val cur = Toggles.exec("settings get system $KEY").output.trim()
                if (cur != "100" && cur.toIntOrNull() != null) p.edit().putString("previous", cur).apply()
                "100"
            } else p.getString("previous", null) ?: return@launch
            val r = if (t != null) Toggles.setValue(ctx, t, value) else Toggles.exec("settings put system $KEY $value")
            FlowEngine.log("Charge before alarm",
                (if (r.ok) "charge limit set to $value%" else "couldn't set charge limit: ${r.output}") + if (reason.isNotEmpty()) " ($reason)" else "")
            if (!full && r.ok) p.edit().remove("previous").apply()
        }
    }

    fun onReceive(ctx: Context, action: String?) {
        if (action == ACTION_RESTORE) {
            // The alarm time came: treat it as rung even if the clock app hasn't moved on yet.
            val p = prefs(ctx)
            if (p.getLong("active_for", 0) != 0L) {
                p.edit().remove("active_for").apply()
                if (Store.current.alarmChargeRestore) apply(ctx, full = false, reason = "alarm rang")
            }
        }
        schedule(ctx) // FULL (re-checks the alarm is still there), restore, alarm changed, restart
    }
}

class AlarmChargeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = AlarmCharge.onReceive(ctx, i.action)
}
