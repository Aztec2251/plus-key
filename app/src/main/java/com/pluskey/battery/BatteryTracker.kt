package com.pluskey.battery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import com.pluskey.R
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.abs

/** One reading. [mA]: + charging, − discharging. [charge]: mAh left, −1 if the phone doesn't say. */
data class Sample(
    val t: Long, val level: Int, val mA: Int, val mV: Int, val temp: Int, val charge: Int,
    val plugged: Boolean, val screen: Boolean, val real: Long, val up: Long,
)

/** Battery use since the phone was last unplugged, split by screen on and off. */
@Serializable
data class Session(
    val start: Long = System.currentTimeMillis(),
    val startLevel: Int = -1,
    val onMs: Long = 0, val offMs: Long = 0,
    /** Use in hundredths of a % (finer than the 1% steps the phone reports, when the charge counter is there). */
    val onUse: Int = 0, val offUse: Int = 0,
    val onMah: Int = 0, val offMah: Int = 0,
    /** Screen-off time spent in deep sleep vs. held awake. */
    val sleepMs: Long = 0, val awakeMs: Long = 0,
    val charging: Boolean = false,
    /** For a charging session: % and mAh added. */
    val gained: Int = 0, val gainedMah: Int = 0,
    /**
     * Capacity measuring while charging: mAh that went into the battery, added up from the current over time,
     * and where the battery crossed its first and latest whole-% steps.
     */
    val integ: Double = 0.0,
    val firstLevel: Int = -1, val firstInteg: Double = 0.0,
    val lastLevel: Int = -1, val lastInteg: Double = 0.0,
    /** A gap in the readings too long to add up honestly; this session can't be used for measuring. */
    val broken: Boolean = false,
) {
    /** % measured so far (whole steps). */
    val measuredSteps get() = if (firstLevel < 0) 0 else lastLevel - firstLevel
    val totalMs get() = onMs + offMs
    val totalUse get() = onUse + offUse
    val totalMah get() = onMah + offMah
}

/** Records the battery in the background (as long as PlusKey's accessibility service keeps it running). */
object BatteryTracker {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val KEEP_MS = 3 * 24 * 3600_000L
    private lateinit var app: Context
    private val samples = ArrayList<Sample>()
    private var job: Job? = null
    private var screenOn = true

    /** Bumped on every new sample so screens can redraw. */
    val tick = MutableStateFlow(0)
    val session = MutableStateFlow(Session())
    val lastSession = MutableStateFlow<Session?>(null)

    @Synchronized fun history(): List<Sample> = samples.toList()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        screenOn = app.getSystemService(PowerManager::class.java).isInteractive
        load()
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> { record(); screenOn = true; record() }
                    Intent.ACTION_SCREEN_OFF -> { record(); screenOn = false; record() }
                    else -> record()
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        job?.cancel()
        // Steady readings: every 30 s with the screen on, every 2 min with it off (these pause in deep sleep,
        // which is fine: the gap itself is what tells deep sleep apart).
        job = FlowEngine.scope.launch {
            while (true) {
                record()
                // While charging, readings every 20 s so the capacity measurement stays accurate.
                delay(if (session.value.charging) 20_000 else if (screenOn) 30_000 else 120_000)
            }
        }
    }

    /* ---------- reading the battery ---------- */

    private fun sticky() = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    /** A fresh reading, without storing it. */
    fun read(): Sample {
        val bm = app.getSystemService(BatteryManager::class.java)
        val i = sticky()
        val level = i?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) }
            ?: bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0
        val charging = plugged && (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
        var raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw == Int.MIN_VALUE) raw = 0
        // Some phones report µA, some mA; and the sign varies, so it's taken from whether it's charging.
        val ma = (if (abs(raw) > 30_000) raw / 1000 else raw).let { abs(it) * if (charging) 1 else -1 }
            .let { if (Store.current.battery.flipCurrent) -it else it }
            .let { (it * currentScale()).toInt() }
        var cc = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        cc = if (cc == Int.MIN_VALUE || cc <= 0) -1 else if (cc > 100_000) cc / 1000 else cc
        return Sample(
            System.currentTimeMillis(), level, ma, i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0,
            i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0, cc, plugged, screenOn,
            SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(),
        )
    }

    fun cycles(): Int? = sticky()?.getIntExtra("android.os.extra.CYCLE_COUNT", -1)?.takeIf { it >= 0 }

    /** The battery's design capacity: your setting, else the phone's power profile. */
    fun designMah(): Int {
        Store.current.battery.designMah.takeIf { it > 0 }?.let { return it }
        return designCache ?: runCatching {
            val c = Class.forName("com.android.internal.os.PowerProfile")
            val p = c.getConstructor(Context::class.java).newInstance(app)
            (c.getMethod("getBatteryCapacity").invoke(p) as Double).toInt()
        }.getOrNull()?.takeIf { it > 500 }.also { designCache = it } ?: 5000
    }
    private var designCache: Int? = null

    /* ---------- recording ---------- */

    @Synchronized
    fun record() {
        if (!::app.isInitialized) return
        val s = read()
        val prev = samples.lastOrNull()
        samples += s
        val cutoff = s.t - KEEP_MS
        while (samples.isNotEmpty() && samples.first().t < cutoff) samples.removeAt(0)
        if (prev != null) account(prev, s)
        alerts(prev, s)
        com.pluskey.toggles.EcoMode.onBattery(s)
        tick.value++
        if (++unsaved >= 5 || prev?.plugged != s.plugged || prev.screen != s.screen) save()
    }
    private var unsaved = 0

    private fun account(a: Sample, b: Sample) {
        var cur = session.value
        // Plugging in or unplugging starts a new session; the old one is kept as "last session".
        // Plugged in and charged while PlusKey wasn't watching (the level went up with no charger seen): new session too.
        val missedCharge = !a.plugged && !b.plugged && b.level >= a.level + 3
        if (a.plugged != b.plugged || cur.startLevel < 0 || missedCharge) {
            if (cur.charging) finishMeasuring(cur)
            if (cur.startLevel >= 0 && cur.totalMs > 60_000) lastSession.value = settled(cur, a.level)
            cur = Session(start = b.t, startLevel = b.level, charging = b.plugged)
            session.value = cur
            return
        }
        val dt = (b.real - a.real).coerceAtLeast(0)
        if (cur.charging && dt > 10 * 60_000L) cur = cur.copy(broken = true)
        if (dt > 6 * 3600_000L) { session.value = cur; return } // a gap this long (PlusKey wasn't running) can't be split honestly
        val up = (b.up - a.up).coerceIn(0, dt)
        val dMah = if (a.charge > 0 && b.charge > 0) a.charge - b.charge else 0
        // Prefer the charge counter for finer steps; fall back to the 1% level. The counter's mAh are turned into %
        // with the counter's own idea of a full battery (mAh left ÷ % shown), so it always agrees with the % you see,
        // whatever this phone's counter counts in.
        val full = counterFullMah()
        val dUse = if (a.charge > 0 && b.charge > 0 && full > 0) dMah * 10_000 / full else (a.level - b.level) * 100
        calibrate(a, b, dt, dMah)
        if (cur.charging) cur = measure(cur, a, b, dt)
        session.value = if (cur.charging) cur.copy(
            onMs = cur.onMs + if (a.screen) dt else 0, offMs = cur.offMs + if (!a.screen) dt else 0,
            gained = cur.gained + (-dUse).coerceAtLeast(0), gainedMah = cur.gainedMah + (-dMah).coerceAtLeast(0),
        ) else if (a.screen) cur.copy(onMs = cur.onMs + dt, onUse = cur.onUse + dUse.coerceAtLeast(0), onMah = cur.onMah + dMah.coerceAtLeast(0))
        else cur.copy(
            offMs = cur.offMs + dt, offUse = cur.offUse + dUse.coerceAtLeast(0), offMah = cur.offMah + dMah.coerceAtLeast(0),
            sleepMs = cur.sleepMs + (dt - up), awakeMs = cur.awakeMs + up,
        )
    }

    /**
     * A session's figures made to match the battery % itself: the total used is exactly the drop in %
     * since it started (so it can't drift from what you see), split between screen on and off in the
     * proportion the readings measured. Before the first whole-% drop, the finer readings are shown as they are.
     */
    fun settled(s: Session, level: Int): Session {
        if (s.charging || s.startLevel < 0 || s.totalUse <= 0) return s
        val drop = (s.startLevel - level) * 100
        if (drop < 100) return s
        val k = drop.toDouble() / s.totalUse
        val on = (s.onUse * k).toInt()
        return s.copy(onUse = on, offUse = drop - on)
    }

    /** [settled] against the latest reading. */
    fun settledNow(s: Session): Session = synchronized(this) { samples.lastOrNull() }?.let { settled(s, it.level) } ?: s

    fun resetSession() {
        val s = samples.lastOrNull() ?: return
        session.value = Session(start = s.t, startLevel = s.level, charging = s.plugged)
        save()
    }

    /* ---------- health ---------- */

    /**
     * Measuring the battery's real capacity, the honest way: while it charges, the current going in is added up
     * over time (mA × hours = mAh). Between two whole-% steps the battery took exactly that many % of its
     * capacity, so capacity = mAh added ÷ % gained × 100. Only the stretch between whole-% steps is used (so a
     * half-finished % at either end doesn't skew it), only between 5% and 95% (phones stretch the % near full
     * and empty), and only charges of 20% or more.
     */
    @Serializable
    data class Measurement(val t: Long, val mah: Int, val from: Int, val to: Int)

    val measurements = MutableStateFlow<List<Measurement>>(emptyList())

    private fun measure(s: Session, a: Sample, b: Sample, dt: Long): Session {
        if (s.broken || a.mA <= 0 && b.mA <= 0) return s
        // Average of the two readings over the time between them.
        val integ = s.integ + (a.mA.coerceAtLeast(0) + b.mA.coerceAtLeast(0)) / 2.0 * dt / 3_600_000.0
        var n = s.copy(integ = integ)
        if (b.level != a.level && b.level in 5..95) {
            n = if (n.firstLevel < 0) n.copy(firstLevel = b.level, firstInteg = integ, lastLevel = b.level, lastInteg = integ)
            else n.copy(lastLevel = b.level, lastInteg = integ)
        }
        return n
    }

    private fun finishMeasuring(s: Session) {
        val steps = s.measuredSteps
        if (s.broken || steps < 20) return
        val mah = ((s.lastInteg - s.firstInteg) * 100 / steps).toInt()
        // Throw out anything wildly off (a phone reporting current in odd units, say).
        if (mah !in designMah() / 3..designMah() * 3 / 2) return
        // And anything far from what the phone's own charge counter implies (a current reading still off).
        phoneFigureMah()?.let { p -> if (abs(mah - p) > p * 0.35) return }
        measurements.value = (measurements.value + Measurement(System.currentTimeMillis(), mah, s.firstLevel, s.lastLevel)).takeLast(12)
        saveMeasurements()
    }

    /** The live estimate from the charge happening now, once it has covered at least 10%. */
    fun measuringNow(): Int? {
        val s = session.value
        if (!s.charging || s.broken || s.measuredSteps < 10) return null
        return ((s.lastInteg - s.firstInteg) * 100 / s.measuredSteps).toInt()
    }

    /** A charge only counts if it covered at least this many % of the battery. Shorter charges are too noisy: one
     *  whole % step is a bigger share of the answer. They're still listed, just not used. */
    const val MIN_SPAN = 50

    fun usable(m: Measurement) = m.to - m.from >= MIN_SPAN

    /** The battery's measured capacity: the median of the usable measurements (charges of [MIN_SPAN]% or more).
     *  Null until one such charge has been measured. */
    fun estimatedFullMah(): Int? {
        val m = measurements.value.filter(::usable).map { it.mah }.sorted()
        return if (m.isEmpty()) null else m[m.size / 2]
    }

    /** How many charges the current estimate is built from. */
    fun usableCount() = measurements.value.count(::usable)

    /** What the phone's own charge counter implies (it reports mAh left; divided by the % shown). Not a measurement. */
    fun phoneFigureMah(): Int? {
        val r = history().filter { it.charge > 0 && it.level in 20..100 }.takeLast(200).map { it.charge * 100.0 / it.level }
        return if (r.size < 3) null else r.sorted()[r.size / 2].toInt()
    }

    // v2: measurements from before the current reading was checked could be off by a whole factor; they're dropped.
    private val measureFile get() = File(app.filesDir, "battery_capacity_v2.json")
    private fun saveMeasurements() = runCatching { measureFile.writeText(json.encodeToString(measurements.value)) }

    fun fullMah() = estimatedFullMah() ?: phoneFigureMah() ?: designMah()

    /** Full battery in the charge counter's own mAh, for turning counter readings into %. */
    fun counterFullMah(): Int {
        val now = System.currentTimeMillis()
        if (now - counterFullAt > 60_000 || counterFull <= 0) { counterFull = phoneFigureMah() ?: fullMah(); counterFullAt = now }
        return counterFull
    }
    private var counterFull = 0
    private var counterFullAt = 0L

    /* ---------- checking the current reading ---------- */

    /**
     * Some phones report the current wrong by a fixed factor. Phones with a two-cell battery often report
     * one cell's current, which is half. The charge counter is checked against the current added up over
     * time, while the screen is on and readings are close together. Once enough has been compared, the ratio
     * corrects every current reading (and so the capacity measured from it).
     */
    @Serializable
    data class Cal(val counterMah: Double = 0.0, val currentMah: Double = 0.0)

    @Volatile private var cal = Cal()
    @Volatile private var scale = 1.0

    fun currentScale() = scale

    /** How much of the current reading has been checked against the charge counter so far (mAh), of [CAL_NEEDED]. */
    fun calChecked() = cal.currentMah
    const val CAL_NEEDED = 250.0

    private fun calibrate(a: Sample, b: Sample, dt: Long, dMah: Int) {
        if (a.plugged || b.plugged || !a.screen || !b.screen || a.charge <= 0 || b.charge <= 0) return
        if (dt !in 10_000..120_000 || a.mA >= 0 || b.mA >= 0 || dMah < 0) return
        // Undo the correction already applied, so this compares against what the phone actually reports.
        val raw = (abs(a.mA) + abs(b.mA)) / 2.0 / scale * dt / 3_600_000.0
        var c = Cal(cal.counterMah + dMah, cal.currentMah + raw)
        // A long memory, but recent use counts most.
        if (c.currentMah > 3000) c = Cal(c.counterMah / 2, c.currentMah / 2)
        cal = c
        scale = scaleFrom(c)
        if (++calUnsaved >= 20) { calUnsaved = 0; runCatching { calFile.writeText(json.encodeToString(cal)) } }
    }
    private var calUnsaved = 0

    private fun scaleFrom(c: Cal): Double {
        if (c.currentMah < CAL_NEEDED) return 1.0
        val r = c.counterMah / c.currentMah
        return when {
            r in 0.85..1.15 -> 1.0
            r in 1.8..2.2 -> 2.0 // a two-cell battery reporting one cell
            r in 0.45..0.55 -> 0.5
            else -> r.coerceIn(0.4, 3.0)
        }
    }

    private val calFile get() = File(app.filesDir, "battery_current_cal.json")

    /** Raw numbers from the battery chip, read through Shizuku (null fields: this phone doesn't share them). */
    data class Chip(val fullMah: Int?, val designMah: Int?, val cycles: Int?)

    suspend fun chip(): Chip? {
        // Find the battery node by its type, not by name: phones call it "battery", "bms" or something else.
        val out = com.pluskey.shell.ShizukuBridge.exec(
            "for d in /sys/class/power_supply/*; do [ \"\$(cat \$d/type 2>/dev/null)\" = Battery ] && { " +
                "for f in charge_full charge_full_design cycle_count; do echo \"\$f=\$(cat \$d/\$f 2>/dev/null)\"; done; break; }; done",
        ) ?: return null
        fun v(k: String) = Regex("$k=(\\d+)").find(out)?.groupValues?.get(1)?.toLongOrNull()
        fun mah(x: Long?) = x?.let { if (it > 100_000) (it / 1000).toInt() else it.toInt() }?.takeIf { it > 0 }
        return Chip(mah(v("charge_full")), mah(v("charge_full_design")), v("cycle_count")?.toInt())
    }

    /* ---------- estimates ---------- */

    /** % per hour from a session's use over a time. */
    fun rate(use: Int, ms: Long) = if (ms < 60_000) 0.0 else use / 100.0 / (ms / 3_600_000.0)

    /** Hours left at the session's mix of screen on and off; null if there's not enough to go on yet. */
    fun hoursLeft(level: Int, s0: Session = session.value): Double? {
        val s = settledNow(s0)
        val r = rate(s.totalUse, s.totalMs).takeIf { s.totalMs > 15 * 60_000 && it > 0.05 } ?: return null
        return level / r
    }

    /** Hours to full while charging, from the current. */
    fun hoursToFull(s: Sample): Double? {
        if (!s.plugged || s.mA <= 50) return null
        val need = counterFullMah() * (100 - s.level) / 100.0
        return need / s.mA
    }

    /** Screen-off stretches of at least [minMs] in the history, newest first. */
    data class Stretch(val from: Sample, val to: Sample, val sleepMs: Long) {
        val ms get() = to.real - from.real
        val use get() = from.level - to.level
        val mah get() = if (from.charge > 0 && to.charge > 0) from.charge - to.charge else -1
    }

    fun nights(minMs: Long = 2 * 3600_000L): List<Stretch> {
        val h = history()
        val out = ArrayList<Stretch>()
        var start = -1
        for (k in h.indices) {
            val off = !h[k].screen && !h[k].plugged
            if (off && start < 0) start = k
            if ((!off || k == h.lastIndex) && start >= 0) {
                val end = if (off) k else k - 1
                if (end > start) {
                    val a = h[start]; val b = h[end]
                    if (b.real - a.real >= minMs) {
                        var sleep = 0L
                        for (j in start + 1..end) sleep += ((h[j].real - h[j - 1].real) - (h[j].up - h[j - 1].up)).coerceAtLeast(0)
                        out += Stretch(a, b, sleep)
                    }
                }
                start = -1
            }
        }
        return out.reversed()
    }

    /* ---------- alerts ---------- */

    private var chargeAlerted = false
    private var tempAlertedAt = 0L
    private var drainAlerted = false

    private fun alerts(prev: Sample?, s: Sample) {
        val c = Store.current.battery
        if (!s.plugged) chargeAlerted = false
        if (c.chargeAlert > 0 && s.plugged && s.level >= c.chargeAlert && !chargeAlerted) {
            chargeAlerted = true
            notify(1, "Battery at ${s.level}%", "You asked to know at ${c.chargeAlert}%. Unplug now to go easy on the battery.", true)
        }
        if (c.tempAlert > 0 && s.temp / 10 >= c.tempAlert && s.t - tempAlertedAt > 30 * 60_000) {
            tempAlertedAt = s.t
            notify(2, "Battery is hot: %.1f °C".format(s.temp / 10.0), "Over your ${c.tempAlert} °C alert. Unplugging or closing heavy apps helps it cool down.", true)
        }
        if (s.screen) drainAlerted = false
        if (c.drainAlert > 0 && !s.screen && !s.plugged && !drainAlerted) {
            // Drain over the last 30+ minutes with the screen off.
            val h = history()
            val from = h.lastOrNull { !it.screen && !it.plugged && s.real - it.real >= 30 * 60_000 } ?: return
            val stillOff = h.filter { it.real >= from.real }.all { !it.screen && !it.plugged }
            if (!stillOff) return
            val used = if (from.charge > 0 && s.charge > 0) (from.charge - s.charge) * 100.0 / counterFullMah() else (from.level - s.level).toDouble()
            val perH = used / ((s.real - from.real) / 3_600_000.0)
            if (perH * 10 >= c.drainAlert) {
                drainAlerted = true
                notify(3, "Battery draining with the screen off", "%.1f%%/h for the last %d min. Open PlusKey → Battery → Wake-up spy to see which app is keeping it awake."
                    .format(perH, (s.real - from.real) / 60_000), false)
            }
        }
    }

    private fun notify(id: Int, title: String, text: String, sound: Boolean) {
        val nm = app.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        val ch = if (sound) "battery_alerts" else "battery_info"
        nm.createNotificationChannel(NotificationChannel(ch, if (sound) "Battery alerts" else "Battery reports",
            if (sound) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT))
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
        val n = android.app.Notification.Builder(app, ch).setSmallIcon(R.drawable.ic_launcher_mono)
            .setContentTitle(title).setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .apply { open?.let { setContentIntent(android.app.PendingIntent.getActivity(app, 7400 + id, it, android.app.PendingIntent.FLAG_IMMUTABLE)) } }
            .build()
        runCatching { nm.notify(7400 + id, n) }
    }

    /* ---------- storage ---------- */

    private val file get() = File(app.filesDir, "battery_log.csv")
    private val sessionFile get() = File(app.filesDir, "battery_session.json")

    private fun load() {
        runCatching {
            file.takeIf { it.exists() }?.forEachLine { l ->
                val p = l.split(',')
                if (p.size >= 10) samples += Sample(p[0].toLong(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(),
                    p[5].toInt(), p[6] == "1", p[7] == "1", p[8].toLong(), p[9].toLong())
            }
        }
        // Readings from before a reboot have a different clock base; keep them for charts but not for sums.
        val now = SystemClock.elapsedRealtime()
        if (samples.lastOrNull()?.let { it.real > now } == true) {
            val shift = samples.last().real - now + 1
            for (k in samples.indices) samples[k] = samples[k].copy(real = samples[k].real - shift, up = samples[k].up - shift)
        }
        runCatching { measurements.value = json.decodeFromString(measureFile.readText()) }
        runCatching { cal = json.decodeFromString(calFile.readText()); scale = scaleFrom(cal) }
        runCatching { File(app.filesDir, "battery_capacity.json").delete() }
        runCatching {
            val (a, b) = json.decodeFromString<Pair<Session, Session?>>(sessionFile.readText())
            session.value = a; lastSession.value = b
        }
    }

    @Synchronized
    private fun save() {
        unsaved = 0
        runCatching {
            file.writeText(samples.joinToString("\n") {
                "${it.t},${it.level},${it.mA},${it.mV},${it.temp},${it.charge},${if (it.plugged) 1 else 0},${if (it.screen) 1 else 0},${it.real},${it.up}"
            })
            sessionFile.writeText(json.encodeToString(session.value to lastSession.value))
        }
    }
}
