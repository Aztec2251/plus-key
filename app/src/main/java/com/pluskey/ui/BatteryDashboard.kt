package com.pluskey.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.battery.AppUsage
import com.pluskey.battery.BatteryTracker
import com.pluskey.battery.Sample
import com.pluskey.battery.Session
import com.pluskey.model.BatteryCfg
import com.pluskey.model.EcoCfg
import com.pluskey.model.Store
import com.pluskey.toggles.EcoMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/* ---------- formatting ---------- */

private fun dur(ms: Long, seconds: Boolean = false): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return when {
        h > 0 -> if (seconds) "${h}h ${m}m ${sec}s" else "${h}h ${m}m"
        m > 0 -> if (seconds) "${m}m ${sec}s" else "${m}m"
        else -> "${sec}s"
    }
}

private fun hours(h: Double) = dur((h * 3_600_000).toLong())
private fun pct(hundredths: Int) = "%.1f%%".format(hundredths / 100.0)
private fun rateText(r: Double) = "%.1f%%/h".format(r)

private val Pink = Color(0xFFFF7AB6)
private val Green = Color(0xFF5BD68A)

/* ---------- building blocks ---------- */

@Composable
private fun tileColor() = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f).compositeOver(Color(0xFF16161D))

@Composable
private fun Tile(title: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(tileColor())
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onClick != null) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
private fun Big(text: String, unit: String = "", color: Color = MaterialTheme.colorScheme.primary) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(text, fontSize = 34.sp, fontWeight = FontWeight.Medium, color = color)
        if (unit.isNotEmpty()) Text(" $unit", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp))
    }
}

@Composable
private fun Small(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

@Composable
private fun TwoUp(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        a(Modifier.weight(1f).fillMaxHeight())
        b(Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun Spark(values: List<Float>, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(44.dp)) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val lo = values.min(); val hi = values.max()
        val span = (hi - lo).takeIf { it > 0.001f } ?: 1f
        val step = size.width / (values.size - 1)
        fun y(v: Float) = size.height - 4f - (v - lo) / span * (size.height - 8f)
        val line = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(0f, y(v)) else lineTo(i * step, y(v)) } }
        val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Level history as bars, one per [binMs]; charging bins in green. */
@Composable
private fun LevelBars(h: List<Sample>, spanMs: Long, modifier: Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val now = System.currentTimeMillis()
    val bins = 48
    val bin = spanMs / bins
    val data = (0 until bins).map { k ->
        val end = now - spanMs + (k + 1) * bin
        val inBin = h.filter { it.t in (end - bin) until end }
        inBin.lastOrNull()?.let { it.level to inBin.any { s -> s.plugged } }
    }
    Canvas(modifier) {
        val w = size.width / bins
        // Guide lines at 25/50/75%.
        listOf(0.25f, 0.5f, 0.75f).forEach { f ->
            drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, size.height * f), Offset(size.width, size.height * f), 1f)
        }
        data.forEachIndexed { k, d ->
            if (d == null) return@forEachIndexed
            val bh = size.height * d.first / 100f
            drawRoundRect(if (d.second) Green.copy(alpha = 0.85f) else primary.copy(alpha = 0.35f + 0.5f * k / bins),
                Offset(k * w + w * 0.18f, size.height - bh), Size(w * 0.64f, bh),
                androidx.compose.ui.geometry.CornerRadius(w * 0.3f))
        }
    }
}

@Composable
private fun Ring(level: Int, color: Color, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val st = 7.dp.toPx()
            drawArc(Color.White.copy(alpha = 0.10f), 0f, 360f, false, style = Stroke(st), topLeft = Offset(st / 2, st / 2),
                size = Size(size.width - st, size.height - st))
            drawArc(color, -90f, 360f * level / 100f, false, style = Stroke(st, cap = StrokeCap.Round), topLeft = Offset(st / 2, st / 2),
                size = Size(size.width - st, size.height - st))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$level", fontSize = 40.sp, fontWeight = FontWeight.Medium)
            Text("%", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

/** On/off split bar with a legend. */
@Composable
private fun SplitBar(on: Long, off: Long) {
    val total = (on + off).coerceAtLeast(1)
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (on > 0) Box(Modifier.weight(on.toFloat() / total).fillMaxHeight().clip(CircleShape).background(primary))
        if (off > 0) Box(Modifier.weight(off.toFloat() / total).fillMaxHeight().clip(CircleShape).background(Color.White.copy(alpha = 0.25f)))
    }
    Legend(primary, "Screen on", dur(on))
    Legend(Color.White.copy(alpha = 0.35f), "Screen off", dur(off))
}

@Composable
private fun Legend(c: Color, label: String, value: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(9.dp).clip(CircleShape).background(c))
    Spacer(Modifier.width(8.dp))
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
}

/* ---------- live state ---------- */

/** The live reading, every 2 s while the page is open, plus the recent currents for the sparkline. */
@Composable
private fun rememberLive(): Pair<Sample, List<Float>> {
    var live by remember { mutableStateOf(BatteryTracker.read()) }
    val currents = remember { mutableStateListOf<Float>() }
    LaunchedEffect(Unit) {
        while (true) {
            live = withContext(Dispatchers.IO) { BatteryTracker.read() }
            currents += abs(live.mA).toFloat()
            if (currents.size > 90) currents.removeAt(0)
            delay(2000)
        }
    }
    return live to currents
}

private object UsageCache {
    var report by mutableStateOf<AppUsage.Report?>(null)
    var at = 0L
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

@Composable
private fun rememberUsage(force: Int = 0): AppUsage.Report? {
    val ctx = LocalContext.current
    LaunchedEffect(force) {
        if (UsageCache.loading) return@LaunchedEffect
        if (force == 0 && UsageCache.report != null && System.currentTimeMillis() - UsageCache.at < 5 * 60_000) return@LaunchedEffect
        UsageCache.loading = true
        val r = withContext(Dispatchers.IO) { runCatching { AppUsage.load(ctx) }.getOrNull() }
        UsageCache.loading = false
        UsageCache.failed = r == null
        if (r != null) { UsageCache.report = r; UsageCache.at = System.currentTimeMillis() }
    }
    return UsageCache.report
}

@Composable
private fun AppIcon(pkg: String?, size: Int = 36) {
    val ctx = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) { AppUsage.icon(ctx, pkg)?.let { runCatching { it.toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
    }
    val ic = icon
    if (ic != null) Image(ic, null, Modifier.size(size.dp))
    else Box(Modifier.size(size.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)))
}

/* ---------- the page ---------- */

/** Battery page: a dashboard of tiles; each opens a page with the details and options. */
@Composable
fun BatteryDashboard() {
    var open by rememberSaveable { mutableStateOf("") }
    // Search can open one of the detail pages directly.
    LaunchedEffect(Nav.seq) { Nav.takeDetail(Page.BATTERY)?.let { open = it } }
    BackHandler(open.isNotEmpty()) { open = "" }
    LaunchedEffect(open) { ScrollTop.n++ }
    if (open.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ open = "" }) { Text("‹ Battery", style = MaterialTheme.typography.titleMedium) }
        }
        when (open) {
            "session" -> SessionDetail()
            "remaining" -> RemainingDetail()
            "health" -> HealthDetail()
            "current" -> CurrentDetail()
            "temp" -> TempDetail()
            "apps" -> AppsDetail()
            "nights" -> NightsDetail()
            "eco" -> EcoDetail()
            "alerts" -> AlertsDetail()
            "charging" -> { AlarmChargeCard(); BypassChargeCard() }
            "spy" -> WakeSpyCard()
            "idle" -> IdleSaverCard()
            "limits" -> AppBatteryScreen()
        }
        return
    }

    val tick by BatteryTracker.tick.collectAsState()
    val (live, currents) = rememberLive()
    val rawSession by BatteryTracker.session.collectAsState()
    val session = remember(rawSession, tick) { BatteryTracker.settledNow(rawSession) }
    val history = remember(tick) { BatteryTracker.history() }
    val scope = rememberCoroutineScope()
    val eco by EcoMode.state.collectAsState()
    val primary = MaterialTheme.colorScheme.primary

    // Hero: level ring + history.
    var span by rememberSaveable { mutableStateOf(24) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(tileColor()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Battery", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Box(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(
                    when {
                        live.plugged && live.mA > 0 -> "Charging · +${live.mA} mA"
                        live.plugged -> "Plugged in"
                        else -> "Discharging · ${abs(live.mA)} mA"
                    }, style = MaterialTheme.typography.labelLarge, color = if (live.plugged) Green else primary,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ring(live.level, if (live.plugged) Green else primary, Modifier.size(120.dp))
            Spacer(Modifier.width(14.dp))
            LevelBars(history, span * 3_600_000L, Modifier.weight(1f).height(120.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(6, 24, 72).forEach { h ->
                FilterChip(span == h, { span = h }, { Text(if (h == 72) "3 days" else "${h}h") })
            }
        }
    }

    TwoUp({ m ->
        Tile(if (live.plugged) "Full in" else "Remaining", m, { open = "remaining" }) {
            val h = if (live.plugged) BatteryTracker.hoursToFull(live) else BatteryTracker.hoursLeft(live.level, session)
            Big(h?.let(::hours) ?: "—", color = MaterialTheme.colorScheme.onSurface)
            Small(if (h == null) "Learning your use…" else if (live.plugged) "At the current charging speed" else "At this session's pace")
        }
    }, { m ->
        Tile("Eco mode", m, { open = "eco" }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Big(if (eco) "On" else "Off", color = if (eco) Green else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.weight(1f))
                Switch(eco, { v -> scope.launch { if (!v) EcoMode.userOff(); EcoMode.set(v) } })
            }
            Small("Saves battery without Android's limits")
        }
    })

    TwoUp({ m ->
        Tile(if (session.charging) "Charging session" else "Current session", m, { open = "session" }) {
            if (session.charging) {
                Big("+" + pct(session.gained), color = Green)
                Small("${session.gainedMah} mAh · ${dur(session.totalMs)}")
            } else {
                Big("-" + pct(session.totalUse))
                Small("${session.totalMah} mAh · ${dur(session.totalMs)}")
                Small(rateText(BatteryTracker.rate(session.totalUse, session.totalMs)), MaterialTheme.colorScheme.onSurface)
                SplitBar(session.onMs, session.offMs)
            }
        }
    }, { m ->
        Tile("Battery health", m, { open = "health" }) {
            val design = BatteryTracker.designMah()
            val measured by BatteryTracker.measurements.collectAsState()
            val full = remember(measured) { BatteryTracker.estimatedFullMah() }
            val now = remember(tick) { BatteryTracker.measuringNow() }
            if (full == null) {
                Big("—", color = MaterialTheme.colorScheme.onSurface)
                Small(when {
                    now != null -> "Measuring this charge: ~$now mAh so far"
                    session.charging && !session.broken -> "Measuring this charge… +${session.measuredSteps}% so far"
                    else -> "Not measured yet. Charge by 20% or more and PlusKey measures it."
                })
            } else {
                val hp = (full * 100 / design).coerceAtMost(100)
                Big("$hp", "%", color = MaterialTheme.colorScheme.onSurface)
                LinearProgressIndicator({ full.toFloat() / design }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape))
                Small("$full of $design mAh")
                Small(when { hp >= 85 -> "Good"; hp >= 70 -> "Fair"; else -> "Worn" } +
                    " · measured over ${measured.size} charge" + (if (measured.size == 1) "" else "s"), MaterialTheme.colorScheme.onSurface)
            }
            BatteryTracker.cycles()?.let { Small("$it charge cycles") }
        }
    })

    TwoUp({ m ->
        Tile("Electric current", m, { open = "current" }) {
            Big("${abs(live.mA)}", "mA", Pink)
            Small("%.1f W · %d mV".format(abs(live.mA) * live.mV / 1_000_000.0, live.mV))
            Spark(currents.toList(), Pink)
        }
    }, { m ->
        Tile("Temperature", m, { open = "temp" }) {
            val day = history.filter { it.t > System.currentTimeMillis() - 24 * 3_600_000L && it.temp > 0 }
            Big("%.1f".format(live.temp / 10.0), "°C")
            if (day.isNotEmpty()) Small("↑ %.1f  ↓ %.1f".format(day.maxOf { it.temp } / 10.0, day.minOf { it.temp } / 10.0))
            Spark(history.takeLast(240).filter { it.temp > 0 }.map { it.temp / 10f }, primary)
        }
    })

    AppsTile { open = "apps" }

    TwoUp({ m ->
        Tile("Last night", m, { open = "nights" }) {
            val n = remember(tick / 10) { BatteryTracker.nights().firstOrNull() }
            if (n == null) {
                Big("—", color = MaterialTheme.colorScheme.onSurface)
                Small("Shows up after 2+ hours with the screen off")
            } else {
                Big("-${n.use}", "%")
                Small(dur(n.ms) + " · " + rateText(n.use / (n.ms / 3_600_000.0)))
                Small("Deep sleep ${(n.sleepMs * 100 / n.ms.coerceAtLeast(1))}%", MaterialTheme.colorScheme.onSurface)
            }
        }
    }, { m ->
        val c by Store.config.collectAsState()
        Tile("Alerts", m, { open = "alerts" }) {
            val b = c.battery
            val n = listOf(b.chargeAlert, b.tempAlert, b.drainAlert).count { it > 0 }
            Big("$n", "on", color = MaterialTheme.colorScheme.onSurface)
            Small(if (n == 0) "Charge, heat and drain alerts" else buildList {
                if (b.chargeAlert > 0) add("${b.chargeAlert}%")
                if (b.tempAlert > 0) add("${b.tempAlert} °C")
                if (b.drainAlert > 0) add("%.1f%%/h".format(b.drainAlert / 10.0))
            }.joinToString(" · "))
        }
    })

    Text("More battery tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp))
    TwoUp({ m -> Tile("Charging", m, { open = "charging" }) { Small("Full before alarms, bypass charging") } },
        { m -> Tile("Wake-up spy", m, { open = "spy" }) { Small("Which apps keep waking the phone") } })
    TwoUp({ m -> Tile("Idle battery saver", m, { open = "idle" }) { Small("Battery saver only while the screen is off") } },
        { m -> Tile("Limits per app", m, { open = "limits" }) { Small("Block background use, app by app") } })
}

@Composable
private fun AppsTile(onOpen: () -> Unit) {
    val r = rememberUsage()
    Tile("App usage since last full charge", Modifier.fillMaxWidth(), onOpen) {
        when {
            r != null -> {
                Big("%.0f".format(r.total), "mAh")
                r.apps.take(3).forEach { a -> AppRow(a, r.total) }
            }
            UsageCache.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> Small("Needs Shizuku to read Android's battery stats.")
        }
    }
}

@Composable
private fun AppRow(a: AppUsage.Entry, total: Double) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        AppIcon(a.pkg)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(a.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text("%.0f mAh · %.1f%%".format(a.mah, a.mah * 100 / total.coerceAtLeast(1.0)), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator({ (a.mah / total.coerceAtLeast(1.0)).toFloat() }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
        }
    }
}

/* ---------- details ---------- */

@Composable
private fun DetailTitle(t: String, sub: String? = null) {
    Text(t, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    if (sub != null) Small(sub)
}

/** One section of the session page: time, % and mAh used, and the rate. */
@Composable
private fun UseBlock(title: String, ms: Long, use: Int, mah: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(dur(ms, true), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    TwoUp({ m -> Tile("Used", m) { Big("-" + pct(use)); Small("$mah mAh") } },
        { m ->
            Tile("Drain rate", m) {
                Big(rateText(BatteryTracker.rate(use, ms)))
                Small(if (ms > 60_000) "~${(mah / (ms / 3_600_000.0)).toInt()} mA" else "—")
            }
        })
}

@Composable
private fun SessionDetail() {
    val raw by BatteryTracker.session.collectAsState()
    val tick by BatteryTracker.tick.collectAsState()
    val s = remember(raw, tick) { BatteryTracker.settledNow(raw) }
    val last by BatteryTracker.lastSession.collectAsState()
    DetailTitle(if (s.charging) "Charging session" else "Since you unplugged",
        "Started " + java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(s.start)) +
            (if (s.startLevel >= 0) " at ${s.startLevel}%" else ""))
    if (s.charging) {
        TwoUp({ m -> Tile("Added", m) { Big("+" + pct(s.gained), color = Green); Small("${s.gainedMah} mAh") } },
            { m -> Tile("Time plugged in", m) { Big(dur(s.totalMs)) } })
    } else {
        UseBlock("Total", s.totalMs, s.totalUse, s.totalMah)
        UseBlock("Screen on", s.onMs, s.onUse, s.onMah)
        UseBlock("Screen off", s.offMs, s.offUse, s.offMah)
        val off = (s.sleepMs + s.awakeMs).coerceAtLeast(1)
        TwoUp({ m -> Tile("Deep sleep", m) { Big("${s.sleepMs * 100 / off}", "%"); Small(dur(s.sleepMs)) } },
            { m -> Tile("Held awake", m) { Big("${s.awakeMs * 100 / off}", "%"); Small(dur(s.awakeMs) + " with the screen off") } })
        Small("Deep sleep is screen-off time the phone spent fully asleep. A high \"held awake\" share means an app kept it up; the Wake-up spy shows which.")
    }
    last?.let { l ->
        Tile("Previous session", Modifier.fillMaxWidth()) {
            if (l.charging) Small("Charged +${pct(l.gained)} in ${dur(l.totalMs)}", MaterialTheme.colorScheme.onSurface)
            else {
                Small("Used ${pct(l.totalUse)} over ${dur(l.totalMs)} · ${rateText(BatteryTracker.rate(l.totalUse, l.totalMs))}", MaterialTheme.colorScheme.onSurface)
                Small("Screen on ${dur(l.onMs)} (${rateText(BatteryTracker.rate(l.onUse, l.onMs))}) · off ${dur(l.offMs)} (${rateText(BatteryTracker.rate(l.offUse, l.offMs))})")
            }
        }
    }
    OutlinedButton({ BatteryTracker.resetSession() }, Modifier.fillMaxWidth()) { Text("Start a new session now") }
}

@Composable
private fun RemainingDetail() {
    val raw by BatteryTracker.session.collectAsState()
    val tick by BatteryTracker.tick.collectAsState()
    val s = remember(raw, tick) { BatteryTracker.settledNow(raw) }
    val (live, _) = rememberLive()
    DetailTitle(if (live.plugged) "Time to full" else "Time left", "Estimates from how you've used the phone since unplugging.")
    if (live.plugged) {
        Tile("At the current speed", Modifier.fillMaxWidth()) {
            Big(BatteryTracker.hoursToFull(live)?.let(::hours) ?: "—")
            Small("Charging at ${live.mA} mA. Phones slow down near full, so the last part takes longer.")
        }
        return
    }
    fun left(r: Double) = if (r > 0.05) hours(live.level / r) else "—"
    val onR = BatteryTracker.rate(s.onUse, s.onMs)
    val offR = BatteryTracker.rate(s.offUse, s.offMs)
    val mix = BatteryTracker.rate(s.totalUse, s.totalMs)
    TwoUp({ m -> Tile("Your usual mix", m) { Big(left(mix)); Small(rateText(mix)) } },
        { m -> Tile("Screen on all the time", m) { Big(left(onR)); Small(rateText(onR)) } })
    TwoUp({ m -> Tile("Screen off all the time", m) { Big(left(offR)); Small(rateText(offR)) } },
        { m ->
            Tile("Right now", m) {
                val now = abs(live.mA) * 100.0 / BatteryTracker.counterFullMah()
                Big(left(now)); Small("At ${abs(live.mA)} mA")
            }
        })
}

@Composable
private fun HealthDetail() {
    val cfg by Store.config.collectAsState()
    var chip by remember { mutableStateOf<BatteryTracker.Chip?>(null) }
    LaunchedEffect(Unit) { chip = withContext(Dispatchers.IO) { runCatching { BatteryTracker.chip() }.getOrNull() } }
    val design = BatteryTracker.designMah()
    val measured by BatteryTracker.measurements.collectAsState()
    val tick by BatteryTracker.tick.collectAsState()
    val session by BatteryTracker.session.collectAsState()
    val full = BatteryTracker.estimatedFullMah()
    val now = remember(tick) { BatteryTracker.measuringNow() }
    DetailTitle("Battery health", "How much charge the battery holds now compared with new, measured by PlusKey.")
    TwoUp({ m ->
        Tile("Measured capacity", m) {
            Big(full?.toString() ?: "—", "mAh")
            Small(full?.let { "${(it * 100 / design).coerceAtMost(100)}% of design" } ?: "Not measured yet")
        }
    }, { m -> Tile("Design", m) { Big("$design", "mAh"); Small(if (cfg.battery.designMah > 0) "Your setting" else "From the phone's specs") } })
    Tile("How it's measured", Modifier.fillMaxWidth()) {
        Small("While you charge, PlusKey reads the current going into the battery every 20 seconds and adds it up " +
            "(mA × time = mAh). Between two whole-% steps the battery took exactly that share of its capacity, so: " +
            "capacity = mAh added ÷ % gained × 100. It only counts between 5% and 95%, and only charges of 20% or more.",
            MaterialTheme.colorScheme.onSurface)
        Small(when {
            session.charging && session.broken -> "This charge can't be used: PlusKey missed readings for over 10 minutes."
            session.charging && now != null -> "This charge so far: ~$now mAh over ${session.measuredSteps}% (needs 20%)."
            session.charging -> "This charge: +${session.measuredSteps}% measured so far (needs 20%)."
            else -> "Next measurement starts when you plug in."
        }, MaterialTheme.colorScheme.primary)
    }
    if (measured.isNotEmpty()) Tile("Measurements", Modifier.fillMaxWidth()) {
        val fmt = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.getDefault())
        measured.reversed().forEach { m ->
            val used = BatteryTracker.usable(m)
            val c = if (used) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            Row {
                Text(fmt.format(java.util.Date(m.t)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c)
                Text("${m.from}→${m.to}%  ·  ${m.mah} mAh", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = c)
            }
            if (!used) Small("Not used: under ${BatteryTracker.MIN_SPAN}% of the battery.")
        }
        val n = BatteryTracker.usableCount()
        Small(if (n == 0) "None of these charges covered ${BatteryTracker.MIN_SPAN}% or more yet, so there's no estimate."
            else "The estimate uses the middle of the $n charge${if (n == 1) "" else "s"} that covered ${BatteryTracker.MIN_SPAN}% or more, " +
                "so a single odd charge doesn't throw it off.")
    }
    BatteryTracker.phoneFigureMah()?.let { p ->
        Tile("For comparison: the phone's own figure", Modifier.fillMaxWidth()) {
            Small("The charge the phone reports, divided by the % it shows, comes to about $p mAh. That's the phone's " +
                "estimate, not PlusKey's measurement.", MaterialTheme.colorScheme.onSurface)
        }
    }
    Tile("From the battery chip", Modifier.fillMaxWidth()) {
        val c = chip
        if (c == null) Small("Reading through Shizuku…")
        else {
            Small("Full charge: " + (c.fullMah?.let { "$it mAh" } ?: "not shared"), MaterialTheme.colorScheme.onSurface)
            Small("Design: " + (c.designMah?.let { "$it mAh" } ?: "not shared"), MaterialTheme.colorScheme.onSurface)
            Small("Charge cycles: " + ((c.cycles ?: BatteryTracker.cycles())?.toString() ?: "not shared"), MaterialTheme.colorScheme.onSurface)
            if (c.fullMah != null && c.designMah != null) Small("Chip's own health: ${c.fullMah * 100 / c.designMah}%", MaterialTheme.colorScheme.primary)
        }
    }
    IconSection(com.pluskey.R.drawable.ic_t_settings, "Corrections") {
        PercentSlider("Design capacity (0 = from the phone)", cfg.battery.designMah, 0..10_000, " mAh") { v ->
            Store.update { it.copy(battery = it.battery.copy(designMah = (v / 50) * 50)) }
        }
        SwitchRow("Current shows the wrong way round", cfg.battery.flipCurrent) { v ->
            Store.update { it.copy(battery = it.battery.copy(flipCurrent = v)) }
        }
        val checked = BatteryTracker.calChecked()
        val sc = BatteryTracker.currentScale()
        Small(when {
            checked < BatteryTracker.CAL_NEEDED -> "Checking the current reading against the charge counter while the screen is on: " +
                "${(checked * 100 / BatteryTracker.CAL_NEEDED).toInt()}% done."
            sc == 1.0 -> "Current reading checked against the charge counter: it's right as reported."
            sc == 2.0 -> "Current reading checked against the charge counter: this phone reports half (one cell of a two-cell battery), so readings are doubled."
            else -> "Current reading checked against the charge counter: readings are corrected ×%.2f.".format(sc)
        })
    }
}

@Composable
private fun CurrentDetail() {
    val (live, currents) = rememberLive()
    DetailTitle("Electric current", "Live, every 2 seconds while this page is open.")
    Tile("Now", Modifier.fillMaxWidth()) {
        Big("${if (live.mA > 0) "+" else ""}${live.mA}", "mA", Pink)
        Small("%.2f W · %d mV · %s".format(abs(live.mA) * live.mV / 1_000_000.0, live.mV, if (live.mA > 0) "charging" else "using"))
        Spark(currents.toList(), Pink, Modifier.fillMaxWidth().height(140.dp))
    }
    if (currents.size > 2) TwoUp({ m -> Tile("Average", m) { Big("${currents.average().toInt()}", "mA") } },
        { m -> Tile("Range", m) { Big("${currents.min().toInt()}–${currents.max().toInt()}"); Small("mA, since you opened this") } })
    val h = BatteryTracker.history().filter { it.t > System.currentTimeMillis() - 6 * 3_600_000L }
    if (h.size > 3) Tile("Last 6 hours", Modifier.fillMaxWidth()) {
        Spark(h.map { abs(it.mA).toFloat() }, Pink, Modifier.fillMaxWidth().height(100.dp))
        Small("Average %d mA".format(h.map { abs(it.mA) }.average().toInt()))
    }
}

@Composable
private fun TempDetail() {
    val cfg by Store.config.collectAsState()
    val (live, _) = rememberLive()
    val primary = MaterialTheme.colorScheme.primary
    val day = BatteryTracker.history().filter { it.t > System.currentTimeMillis() - 24 * 3_600_000L && it.temp > 0 }
    DetailTitle("Temperature", "Heat is what wears batteries out fastest. Below 35 °C is comfortable.")
    Tile("Now", Modifier.fillMaxWidth()) {
        Big("%.1f".format(live.temp / 10.0), "°C")
        if (day.size > 2) {
            Spark(day.map { it.temp / 10f }, primary, Modifier.fillMaxWidth().height(140.dp))
            Small("Last 24 hours · high %.1f · low %.1f · average %.1f".format(day.maxOf { it.temp } / 10.0,
                day.minOf { it.temp } / 10.0, day.map { it.temp }.average() / 10.0))
        }
    }
    IconSection(com.pluskey.R.drawable.ic_t_bell, "Heat alert") {
        PercentSlider("Alert at (0 = off)", cfg.battery.tempAlert, 0..50, " °C") { v ->
            Store.update { it.copy(battery = it.battery.copy(tempAlert = v)) }
        }
    }
}

@Composable
private fun AppsDetail() {
    var force by remember { mutableStateOf(0) }
    val r = rememberUsage(force)
    DetailTitle("App usage", "Battery use per app since the last full charge, from Android's own battery stats.")
    Row {
        if (UsageCache.loading) LinearProgressIndicator(Modifier.weight(1f).align(Alignment.CenterVertically))
        else Spacer(Modifier.weight(1f))
        TextButton({ force++ }) { Text("Read again") }
    }
    if (r == null) { if (!UsageCache.loading) Small("Couldn't read the stats. Shizuku needs to be running."); return }
    Tile("Total", Modifier.fillMaxWidth()) {
        Big("%.0f".format(r.total), "mAh")
        r.capacity?.let { Small("Battery capacity as Android sees it: %.0f mAh".format(it)) }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(tileColor()).padding(16.dp)) {
        r.apps.filter { it.mah >= 0.5 }.take(60).forEach { AppRow(it, r.total) }
    }
}

@Composable
private fun NightsDetail() {
    val tick by BatteryTracker.tick.collectAsState()
    val nights = remember(tick / 10) { BatteryTracker.nights() }
    DetailTitle("Screen-off stretches", "Every 2+ hour stretch with the screen off in the last 3 days, newest first.")
    if (nights.isEmpty()) Small("None yet. PlusKey needs to be running through one.")
    val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
    nights.forEach { n ->
        Tile(fmt.format(java.util.Date(n.from.t)) + " → " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(n.to.t)),
            Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Big("-${n.use}", "%")
                Spacer(Modifier.weight(1f))
                Text(rateText(n.use / (n.ms / 3_600_000.0)), style = MaterialTheme.typography.titleMedium)
            }
            Small(dur(n.ms) + (if (n.mah >= 0) " · ${n.mah} mAh" else "") + " · ${n.from.level}% → ${n.to.level}%")
            val sl = (n.sleepMs * 100 / n.ms.coerceAtLeast(1)).toInt()
            LinearProgressIndicator({ sl / 100f }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape))
            Small("Deep sleep $sl% · held awake ${100 - sl}%", MaterialTheme.colorScheme.onSurface)
        }
    }
    Small("Under 1%/h overnight is good. If it's higher and \"held awake\" is high, check the Wake-up spy.")
}

@Composable
private fun AlertsDetail() {
    val cfg by Store.config.collectAsState()
    fun save(f: (BatteryCfg) -> BatteryCfg) = Store.update { it.copy(battery = f(it.battery)) }
    DetailTitle("Alerts", "Notifications from PlusKey. Set any to 0 to turn it off.")
    IconSection(com.pluskey.R.drawable.ic_t_charging, "Charged to") {
        PercentSlider("Alert at", cfg.battery.chargeAlert, 0..100, "%") { v -> save { it.copy(chargeAlert = v) } }
        Small("Unplugging around 80% is easier on the battery than charging to 100% every time.")
    }
    IconSection(com.pluskey.R.drawable.ic_t_bell, "Too hot") {
        PercentSlider("Alert at", cfg.battery.tempAlert, 0..50, " °C") { v -> save { it.copy(tempAlert = v) } }
    }
    IconSection(com.pluskey.R.drawable.ic_t_moon, "Draining with the screen off") {
        PercentSlider("Alert over (tenths of a %/h)", cfg.battery.drainAlert, 0..50, "") { v -> save { it.copy(drainAlert = v) } }
        Small(if (cfg.battery.drainAlert > 0) "Alerts if it drains faster than %.1f%%/h for half an hour with the screen off."
            .format(cfg.battery.drainAlert / 10.0) else "Off")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EcoDetail() {
    val cfg by Store.config.collectAsState()
    val e = cfg.eco
    val on by EcoMode.state.collectAsState()
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    fun save(f: (EcoCfg) -> EcoCfg) {
        Store.update { it.copy(eco = f(it.eco)) }
        // Re-apply so changes take effect straight away.
        if (on) scope.launch { EcoMode.reapply() }
    }
    DetailTitle("Eco mode", "Does what Android's battery saver does, piece by piece, without turning it on — so the phone never slows down and you pick which parts. " +
        "Everything it changes is put back when you turn it off.")
    Tile("Eco mode", Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Big(if (on) "On" else "Off", color = if (on) Green else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            Switch(on, { v -> scope.launch { if (!v) EcoMode.userOff(); msg = EcoMode.set(v).let { if (it.ok) null else it.output } } })
        }
        msg?.let { Small(it, MaterialTheme.colorScheme.error) }
        Small("Also a toggle (\"Eco mode\") for Quick Settings, the Plus Key and flows.")
    }
    IconSection(com.pluskey.R.drawable.ic_t_monitor, "Refresh rate") {
        Small("The biggest saving on this phone. Apps set higher are lowered to this; games in Gaming mode still get 165.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Leave it", 60 to "60 Hz", 90 to "90 Hz", 120 to "120 Hz", 144 to "144 Hz").forEach { (v, l) ->
                FilterChip(e.refreshCap == v, { save { it.copy(refreshCap = v) } }, { Text(l) })
            }
        }
    }
    IconSection(com.pluskey.R.drawable.ic_t_leaf, "Deep sleep") {
        PercentSlider("After the screen's been off (seconds)", e.sleepDelaySec, 15..600, " s") { v -> save { it.copy(sleepDelaySec = v) } }
        SwitchRow("Force deep sleep", e.deepSleep) { v -> save { it.copy(deepSleep = v) } }
        Small("Forced, not just allowed: once the screen has been off for ${e.sleepDelaySec} s the phone is put straight into deep Doze, " +
            "even if it's moving in your pocket. Normally Android waits 30–60 minutes and only if the phone is lying still. " +
            "Alarms, calls and high-priority messages still come through.")
        SwitchRow("Quick Doze timers", e.quickDoze) { v -> save { it.copy(quickDoze = v) } }
        Small("Android's own Doze timers cut to the same ${e.sleepDelaySec} s and its motion and location checks skipped — what battery saver does. " +
            "It's what keeps the phone going back to sleep after each check-in, not just the first time.")
        SwitchRow("Longer sleep between check-ins", e.longerSleep) { v -> save { it.copy(longerSleep = v) } }
        Small("Apps get a short window to sync every 2 hours instead of every 1, stretching to 12 h overnight. Messages from apps that don't use high-priority push can arrive later.")
    }
    IconSection(com.pluskey.R.drawable.ic_t_leaf, "With the screen off") {
        SwitchRow("Hold back background apps", e.restrictBackground) { v -> save { it.copy(restrictBackground = v) } }
        Small("Exactly what battery saver does: apps can't run jobs, alarms or services in the background until you turn the screen on. " +
            "Kept running: messengers (WhatsApp, Telegram, Signal, Messenger, Discord, Snapchat, Instagram…), your keyboard, launcher, SMS and phone apps, " +
            "clocks, watch apps, and whatever is playing music.")
        SwitchRow("Clear background apps", e.clearBackground) { v -> save { it.copy(clearBackground = v) } }
        Small("Only apps Android has already put aside. Music and anything showing a notification keep running.")
        SwitchRow("Location off", e.locationOff) { v -> save { it.copy(locationOff = v) } }
        Small("Battery saver's \"location off when the screen is off\". Turned back on with the screen — don't use it while navigating with the screen off.")
    }
    IconSection(com.pluskey.R.drawable.ic_t_leaf, "While Eco is on") {
        SwitchRow("Stop background Wi-Fi and Bluetooth scanning", e.scanOff) { v -> save { it.copy(scanOff = v) } }
        Small("The scanning that runs even with Wi-Fi and Bluetooth switched off, for location accuracy.")
        SwitchRow("Data Saver", e.dataSaver) { v -> save { it.copy(dataSaver = v) } }
        Small("Apps can't use mobile data in the background. Wi-Fi is unaffected.")
        SwitchRow("Dark mode", e.darkMode) { v -> save { it.copy(darkMode = v) } }
        SwitchRow("Animations off", e.noAnim) { v -> save { it.copy(noAnim = v) } }
        if (!e.noAnim) SwitchRow("Faster animations (0.5×)", e.fastAnim) { v -> save { it.copy(fastAnim = v) } }
        SwitchRow("Touch vibration off", e.hapticsOff) { v -> save { it.copy(hapticsOff = v) } }
        SwitchRow("Screen off after 30 seconds", e.shortTimeout) { v -> save { it.copy(shortTimeout = v) } }
        Small("The one thing battery saver does that can't be copied without root: limiting the CPU's speed (which is also what makes it feel slow).")
    }
    IconSection(com.pluskey.R.drawable.ic_t_battery, "Turn on by itself") {
        PercentSlider("At or below (0 = never)", e.autoBelow, 0..60, "%") { v -> Store.update { it.copy(eco = it.eco.copy(autoBelow = v)) } }
        SwitchRow("Turn off when I plug in", e.offWhenCharging) { v -> Store.update { it.copy(eco = it.eco.copy(offWhenCharging = v)) } }
        Small("Turning off by plugging in only applies when it turned on by itself.")
    }
    Small("Needs Shizuku.")
}
