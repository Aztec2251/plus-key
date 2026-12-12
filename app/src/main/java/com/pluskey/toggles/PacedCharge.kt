package com.pluskey.toggles

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Paced overnight charging: plugged in with an alarm coming, the charge limit goes to 100 % and bypass charging is
 * switched on and off so the battery reaches 100 % right when the alarm rings.
 *
 * Every few minutes (and on every % change) it works out:
 *  - how long charging from here to full takes, from minutes-per-% it has measured on this phone at each level
 *    (charging slows a lot near full), plus a safety margin;
 *  - in "spread over the night" mode, where the battery should be by now on a straight line from where it started
 *    to 100 % at the alarm.
 * It charges while it's behind (below the line, or only just enough time left to fill up) and pauses with bypass
 * while it's ahead. The phone keeps running from the charger while paused. Anything it measures goes back into
 * the estimate, so it gets more exact each night.
 */
object PacedCharge {
    private const val ACTION_TICK = "com.pluskey.PACED_TICK"
    private const val LOOK_AHEAD_H = 16
    private const val TICK_MS = 3 * 60_000L
    /** Fewest minutes between switching, unless running late. */
    private const val MIN_SWITCH_MS = 4 * 60_000L

    data class Plan(
        val alarm: Long, val level: Int, val charging: Boolean, val etaMin: Int, val line: Int?, val why: String,
    )

    val plan = MutableStateFlow<Plan?>(null)

    private val mutex = Mutex()
    private lateinit var app: Context
    private fun prefs() = app.getSharedPreferences("paced_charge", Context.MODE_PRIVATE)
    val active get() = ::app.isInitialized && prefs().getBoolean("active", false)

    fun init(ctx: Context) {
        app = ctx.applicationContext
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = onBattery(i)
        }, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        tick()
    }

    /* ---------- learning the charge speed ---------- */

    private var lastLevel = -1
    private var lastAt = 0L
    private var lastPlugged: Boolean? = null

    /** Measured minutes per % at each level (0 = not measured). */
    private fun rates(): FloatArray {
        val a = FloatArray(101)
        prefs().getString("rates", null)?.split(',')?.forEachIndexed { i, s -> if (i <= 100) a[i] = s.toFloatOrNull() ?: 0f }
        return a
    }

    /** A typical phone's charging when nothing is measured yet: quick at first, slowing hard near full. */
    private fun guess(l: Int) = when { l < 70 -> 1.2f; l < 85 -> 2f; l < 95 -> 3.5f; else -> 6f }

    private fun minutesPer(l: Int, r: FloatArray) = r[l].takeIf { it > 0f } ?: run {
        // Not measured at this level: scale the guess by how the nearest measured levels compare with theirs.
        val near = (1..10).flatMap { listOf(l - it, l + it) }.filter { it in 0..99 && r[it] > 0f }.take(4)
        if (near.isEmpty()) guess(l) else guess(l) * near.map { r[it] / guess(it) }.average().toFloat()
    }

    /** Minutes to charge from [level] to 100 %. */
    fun etaMinutes(level: Int): Float { val r = rates(); return (level.coerceIn(0, 100) until 100).sumOf { minutesPer(it, r).toDouble() }.toFloat() }

    private fun onBattery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_CHARGING
        val now = System.currentTimeMillis()
        val changed = level != lastLevel || plugged != lastPlugged
        if (!charging) lastAt = 0L
        else if (level != lastLevel) {
            val min = (now - lastAt) / 60_000f
            // A whole % gained in one stretch of charging: remember it (averaged with earlier nights).
            if (lastAt > 0 && level == lastLevel + 1 && min in 0.2f..60f) {
                val r = rates()
                r[lastLevel] = if (r[lastLevel] > 0f) r[lastLevel] * 0.7f + min * 0.3f else min
                prefs().edit().putString("rates", r.joinToString(",") { "%.2f".format(java.util.Locale.US, it) }).apply()
            }
            // Timed from a % boundary, so a stretch that started mid-% isn't counted.
            lastAt = now
        }
        lastLevel = level; lastPlugged = plugged
        // A level change or plugging/unplugging re-plans straight away.
        if (changed) tick()
    }

    /** Learned minutes per %, for showing: (level, minutes) for each measured level. */
    fun measured(): List<Pair<Int, Float>> = rates().withIndex().filter { it.value > 0f }.map { it.index to it.value }

    fun forget() = prefs().edit().remove("rates").apply()

    /* ---------- deciding ---------- */

    fun tick() {
        if (!::app.isInitialized) return
        FlowEngine.scope.launch { mutex.withLock { decide() } }
    }

    private fun battery(): Pair<Int, Boolean>? {
        val i = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return level to (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    private suspend fun decide() {
        val c = Store.current
        val p = prefs()
        val now = System.currentTimeMillis()
        val (level, plugged) = battery() ?: return
        val alarm = AlarmCharge.nextAlarm(app)?.takeIf { AlarmCharge.qualifies(it) && it - now < LOOK_AHEAD_H * 3_600_000L }
        val enabled = c.alarmCharge && c.alarmChargePaced
        val wasActive = p.getBoolean("active", false)
        val forAlarm = p.getLong("alarm", 0)

        // Finished: the alarm time came, the alarm was cancelled, or this was switched off.
        if (wasActive && (!enabled || alarm == null || (forAlarm != 0L && now >= forAlarm))) {
            finish(if (!enabled) "turned off" else if (forAlarm != 0L && now >= forAlarm - 60_000) "alarm time" else "alarm cancelled")
            return
        }
        if (!enabled || alarm == null) { plan.value = null; cancelTick(); return }
        if (!plugged) {
            // Unplugged: nothing to pace. Bypass off so it charges normally if plugged in elsewhere; check again at the alarm.
            if (p.getBoolean("ours", false)) setBypass(false, "unplugged")
            plan.value = Plan(alarm, level, false, etaMinutes(level).toInt(), null, "Not plugged in")
            if (wasActive) schedule(alarm) else cancelTick()
            return
        }

        if (!wasActive || alarm != forAlarm) {
            // Starting (or the alarm moved): limit to 100 % so the phone will charge all the way, and start the line here.
            p.edit().putBoolean("active", true).putLong("alarm", alarm).putLong("t0", now).putInt("l0", level).apply()
            if (!wasActive) raiseLimit()
            FlowEngine.log("Paced charging", "started at $level% for the alarm at ${hm(alarm)}")
        }

        val target = alarm - c.alarmFullBefore * 60_000L
        val eta = etaMinutes(level)
        // Margin: a tenth of the time it needs plus 5 minutes, so a slow patch doesn't leave it short.
        val needMs = ((eta * 1.1f + 5f) * 60_000f).toLong()
        val late = now + needMs >= target
        val t0 = p.getLong("t0", now); val l0 = p.getInt("l0", level)
        // Where it should be by now on a straight line to 100 % at the target (spread mode only).
        val line = if (c.alarmPaceEven && target > t0) (l0 + (100 - l0) * ((now - t0).toFloat() / (target - t0)).coerceIn(0f, 1f)).toInt() else null
        val charging = !p.getBoolean("ours", false)
        val sinceSwitch = now - p.getLong("switched", 0)

        var want = when {
            level >= 100 -> false
            late -> true
            line != null -> if (charging) level < line + 1 else level < line
            // Last-minute mode: keep going once started unless clearly ahead (20 min spare).
            charging && p.getLong("switched", 0) > t0 -> now + needMs + 20 * 60_000L >= target
            else -> false
        }
        // Don't flick back and forth: hold each state a few minutes unless running late or full.
        if (want != charging && sinceSwitch < MIN_SWITCH_MS && !late && level < 100) want = charging
        val why = when {
            level >= 100 -> "Full, holding at 100% on the charger"
            want && late -> "Charging: needs about ${eta.toInt()} min to fill"
            want -> "Charging: behind the line ($level% < ${line ?: level}%)"
            line != null -> "Paused: ahead of the line ($level% ≥ $line%)"
            else -> "Paused: charging starts about ${hm(target - needMs)}"
        }
        if (want == charging) {
            // Make sure the phone agrees (e.g. after a restart or someone else changed it).
            val cur = Toggles.exec("settings get system ${BypassCharge.KEY}").output.trim() == "1"
            if (cur == want) setBypass(!want, null)
        } else setBypass(!want, why)
        plan.value = Plan(alarm, level, want, eta.toInt(), line, why)
        schedule(minOf(now + TICK_MS, alarm))
    }

    private fun hm(t: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))

    private suspend fun setBypass(on: Boolean, why: String?) {
        val r = Toggles.exec("settings put system ${BypassCharge.KEY} ${if (on) 1 else 0}")
        if (r.ok) prefs().edit().putBoolean("ours", on).putLong("switched", System.currentTimeMillis()).apply()
        if (why != null) FlowEngine.log("Paced charging", (if (on) "paused" else "charging") + " — $why" + if (!r.ok) ": failed, ${r.output}" else "")
    }

    private suspend fun raiseLimit() {
        val cur = Toggles.exec("settings get system ${AlarmCharge.KEY}").output.trim()
        if (cur != "100" && cur.toIntOrNull() != null) prefs().edit().putString("previous", cur).apply()
        setLimit("100")
    }

    private suspend fun setLimit(v: String) {
        val t = Store.current.toggles.firstOrNull { it.isCycle && it.onCmd.contains(AlarmCharge.KEY) }
        if (t != null) Toggles.setValue(app, t, v) else Toggles.exec("settings put system ${AlarmCharge.KEY} $v")
    }

    private suspend fun finish(reason: String) {
        val p = prefs()
        if (p.getBoolean("ours", false)) setBypass(false, null)
        val prev = p.getString("previous", null)
        if (prev != null && Store.current.alarmChargeRestore) setLimit(prev)
        p.edit().putBoolean("active", false).remove("alarm").remove("previous").remove("ours").apply()
        val (level, _) = battery() ?: (0 to false)
        FlowEngine.log("Paced charging", "done ($reason) at $level%" + if (prev != null && Store.current.alarmChargeRestore) ", limit back to $prev%" else "")
        plan.value = null
        cancelTick()
        // Hand back to "bypass at the limit", if that's on.
        BypassCharge.check(app, force = true)
        // Straight on to the next alarm if one is already due.
        FlowEngine.scope.launch { kotlinx.coroutines.delay(2000); tick() }
    }

    /* ---------- waking up ---------- */

    private fun pi() = PendingIntent.getBroadcast(app, ACTION_TICK.hashCode(),
        Intent(app, PacedChargeReceiver::class.java).setAction(ACTION_TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(at: Long) {
        val am = app.getSystemService(AlarmManager::class.java)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi())
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi())
    }

    private fun cancelTick() = app.getSystemService(AlarmManager::class.java).cancel(pi())
}

class PacedChargeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        PacedCharge.tick()
    }
}
