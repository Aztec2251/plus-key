package com.pluskey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.HapticStyle
import com.pluskey.model.Haptics as HapticsCfg
import com.pluskey.model.Store
import com.pluskey.service.Haptics

/** Card with an icon in its title. */
@Composable
fun IconSection(icon: Int, title: String, content: @Composable () -> Unit) {
    Card(Modifier.anchor("card:$title").tourSpot("card:$title"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HapticsCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val h = cfg.haptics
    fun save(f: (HapticsCfg) -> HapticsCfg) = Store.update { it.copy(haptics = f(it.haptics)) }

    IconSection(R.drawable.ic_t_vibration, "Vibration") {
        Text("Feel", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HapticStyle.entries.forEach { s ->
                FilterChip(h.style == s, {
                    save { it.copy(style = s) }
                    Haptics.play(ctx, s, h.strength, h.lengthMs)
                }, { Text(s.label) })
            }
        }
        PercentSlider("Strength", h.strength, 1..100, "%") { v ->
            save { it.copy(strength = v) }
            Haptics.play(ctx, h.style, v, h.lengthMs)
        }
        if (h.style == HapticStyle.BUZZ) PercentSlider("Length", h.lengthMs, 10..500, " ms") { v ->
            save { it.copy(lengthMs = v) }
            Haptics.play(ctx, h.style, h.strength, v)
        }
        Text("Vibrate when", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        SwitchRow("A Plus Key or button rule runs", cfg.vibrate) { v -> Store.update { it.copy(vibrate = v) } }
        SwitchRow("A Quick Settings tile is tapped", h.onTile) { v -> save { it.copy(onTile = v) } }
        SwitchRow("A flow starts on its own", h.onFlow) { v -> save { it.copy(onFlow = v) } }
        OutlinedButton({ Haptics.play(ctx) }, Modifier.fillMaxWidth()) { Text("Test") }
        Text("Strength works best with Tick, Click, Heavy and Double, which use the phone's precise haptic effects.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun PercentSlider(label: String, value: Int, range: IntRange, unit: String, onSet: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${v.toInt()}$unit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(v, { v = it }, valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = { onSet(v.toInt()) })
    }
}

@Composable
fun BackupCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var status by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var pendingImport by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val export = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = runCatching {
            ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Store.export().toByteArray()) }
            "Backup saved"
        }.getOrElse { "Couldn't save: ${it.message}" }
    }
    val import = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pendingImport = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
        if (pendingImport == null) status = "Couldn't read that file"
    }

    IconSection(R.drawable.ic_t_cloud, "Backup") {
        Text("Saves all toggles, flows, Plus Key rules and settings to one file.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button({
                val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                export.launch("pluskey-backup-$day.json")
            }, Modifier.weight(1f)) { Text("Back up") }
            OutlinedButton({ import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, Modifier.weight(1f)) { Text("Restore") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        AutoBackupSection { status = it }
    }

    pendingImport?.let { text ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Restore this backup?") },
            text = { Text("It replaces all your current toggles, flows, Plus Key rules and settings.") },
            confirmButton = {
                androidx.compose.material3.TextButton({
                    pendingImport = null
                    status = if (Store.import(text)) {
                        com.pluskey.toggles.Toggles.syncTiles(ctx)
                        com.pluskey.toggles.StatusIcon.refreshAll(ctx)
                        "Restored"
                    } else "That file isn't a PlusKey backup"
                }) { Text("Restore") }
            },
            dismissButton = { androidx.compose.material3.TextButton({ pendingImport = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LockMediaCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    var picking by remember { androidx.compose.runtime.mutableStateOf(false) }
    IconSection(R.drawable.ic_t_music, "Lock screen music") {
        Text("Which players get the full-screen lock-screen view (the \"Lock screen music full screen\" toggle). None chosen = every player.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cfg.lockMediaApps.forEach { pkg ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Apps.label(ctx, pkg), Modifier.weight(1f))
                androidx.compose.material3.TextButton({ Store.update { c -> c.copy(lockMediaApps = c.lockMediaApps - pkg) } }) { Text("Remove") }
            }
        }
        OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text(if (cfg.lockMediaApps.isEmpty()) "Only for certain apps…" else "Add app") }
    }
    if (picking) AppPickerDialog("Player app", onPick = { pkg ->
        picking = false
        if (pkg != null) Store.update { c -> c.copy(lockMediaApps = (c.lockMediaApps + pkg).distinct()) }
    }, onDismiss = { picking = false })
}

@Composable
fun AlarmChargeCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    fun save(f: (com.pluskey.model.Config) -> com.pluskey.model.Config) {
        Store.update(f)
        com.pluskey.toggles.AlarmCharge.schedule(ctx)
    }
    IconSection(R.drawable.ic_t_alarm, "Full charge before alarms") {
        SwitchRow("Charge limit to 100% before my alarm", cfg.alarmCharge) { v -> save { it.copy(alarmCharge = v) } }
        if (cfg.alarmCharge) {
            SwitchRow("Pace it with bypass charging, to be full right at the alarm", cfg.alarmChargePaced) { v -> save { it.copy(alarmChargePaced = v) } }
            if (cfg.alarmChargePaced) PacedChargeSettings(cfg) { f -> save(f) }
            else PercentSlider("How long before", cfg.alarmChargeMinutes, 15..180, " min") { v -> save { it.copy(alarmChargeMinutes = (v / 5) * 5) } }
            PercentSlider("Only alarms from", cfg.alarmChargeFrom, 0..23, ":00") { v -> save { it.copy(alarmChargeFrom = v) } }
            PercentSlider("Until", cfg.alarmChargeTo, 1..24, ":00") { v -> save { it.copy(alarmChargeTo = v) } }
            SwitchRow("Put the old limit back when the alarm rings or is cancelled", cfg.alarmChargeRestore) { v -> save { it.copy(alarmChargeRestore = v) } }
            val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
            // Live: re-read when the clock app's next alarm changes, and every few seconds
            // (so it also catches alarms that just rang or were set while the app was closed).
            var alarm by remember { androidx.compose.runtime.mutableStateOf(com.pluskey.toggles.AlarmCharge.nextAlarm(ctx)) }
            androidx.compose.runtime.DisposableEffect(Unit) {
                val r = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                        alarm = com.pluskey.toggles.AlarmCharge.nextAlarm(ctx)
                    }
                }
                ctx.registerReceiver(r, android.content.IntentFilter(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED),
                    android.content.Context.RECEIVER_EXPORTED)
                onDispose { ctx.unregisterReceiver(r) }
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(5_000)
                    alarm = com.pluskey.toggles.AlarmCharge.nextAlarm(ctx)
                }
            }
            val next = alarm
            Text(
                if (next == null) "No alarm set in your clock app."
                else if (!com.pluskey.toggles.AlarmCharge.qualifies(next))
                    "Next alarm ${fmt.format(java.util.Date(next))} is outside ${cfg.alarmChargeFrom}:00–${cfg.alarmChargeTo}:00, so nothing changes."
                else if (cfg.alarmChargePaced) "Next alarm ${fmt.format(java.util.Date(next))} → 100% by ${fmt.format(java.util.Date(next - cfg.alarmFullBefore * 60_000L))}"
                else "Next alarm ${fmt.format(java.util.Date(next))} → 100% from ${fmt.format(java.util.Date(next - cfg.alarmChargeMinutes * 60_000L))}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            )
        }
        Text("Uses your clock app's next alarm. Needs Shizuku.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PacedChargeSettings(cfg: com.pluskey.model.Config, save: ((com.pluskey.model.Config) -> com.pluskey.model.Config) -> Unit) {
    val plan by com.pluskey.toggles.PacedCharge.plan.collectAsState()
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    Text("Plugged in with an alarm coming up (within 16 h), the limit goes to 100% and bypass charging switches on and off: " +
        "paused, the phone runs from the charger and the battery rests; charging, it fills up. It checks every few minutes " +
        "and on every % change, so it lands on 100% when your alarm rings.", style = MaterialTheme.typography.bodySmall, color = hint)
    androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        androidx.compose.material3.FilterChip(cfg.alarmPaceEven, { save { it.copy(alarmPaceEven = true) } }, { Text("Spread over the night") })
        androidx.compose.material3.FilterChip(!cfg.alarmPaceEven, { save { it.copy(alarmPaceEven = false) } }, { Text("As late as possible") })
    }
    Text(if (cfg.alarmPaceEven) "Charges in short bursts all night, keeping to a straight line from where it starts to 100% at the alarm."
        else "Holds where it is, then charges in one go at the end. Gentlest on the battery: the less time it spends nearly full, the better.",
        style = MaterialTheme.typography.bodySmall, color = hint)
    PercentSlider("Be full this long before the alarm", cfg.alarmFullBefore, 0..60, " min") { v -> save { it.copy(alarmFullBefore = v) } }
    plan?.let { p ->
        Text(p.why, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text("Now ${p.level}% · about ${p.etaMin} min of charging left" + (p.line?.let { " · on the line: $it%" } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = hint)
    }
    val learned = remember(plan) { com.pluskey.toggles.PacedCharge.measured() }
    Text(if (learned.isEmpty()) "Charge speed: not measured yet, using typical figures. It measures this phone's speed at every % as it charges, so it gets more exact each night."
        else "Charge speed measured at ${learned.size} levels (from ${"%.1f".format(learned.minOf { it.second })} to ${"%.1f".format(learned.maxOf { it.second })} min per %). Gets more exact each night.",
        style = MaterialTheme.typography.bodySmall, color = hint)
}

@Composable
fun FlashlightCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val id = remember { runCatching { com.pluskey.service.Torch.backId(ctx) }.getOrNull() }
    val max = remember(id) { id?.let { com.pluskey.service.Torch.maxLevel(ctx, it) } ?: 1 }
    IconSection(R.drawable.ic_t_flashlight, "Flashlight") {
        if (max <= 1) {
            Text("This phone's flashlight doesn't have brightness levels.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            PercentSlider("Brightness when it turns on", cfg.torchLevel, 1..100, "%") { v -> Store.update { it.copy(torchLevel = v) } }
            OutlinedButton({
                val i = id ?: return@OutlinedButton
                scope.launch {
                    com.pluskey.service.Torch.set(ctx, i, true)
                    kotlinx.coroutines.delay(1500)
                    com.pluskey.service.Torch.set(ctx, i, false)
                }
            }, Modifier.fillMaxWidth()) { Text("Try it") }
            Text("Used by the Plus Key, quick menu and flow flashlight. ${max} levels on this phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ShizukuCard() {
    val cfg by Store.config.collectAsState()
    IconSection(R.drawable.ic_t_shield, "Shizuku") {
        SwitchRow("Turn off wireless debugging once Shizuku is running", cfg.adbWifiOff) { v ->
            Store.update { it.copy(adbWifiOff = v) }
            if (v) com.pluskey.shell.AdbWifi.check()
        }
        Text("Shizuku keeps running after wireless debugging is off, and you're not left exposed on the network. " +
            "Turn wireless debugging back on when you need to start Shizuku again (e.g. after a restart).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Settings → Buttons without accessibility (Shizuku-only mode). */
@Composable
fun ShizukuOnlyCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    val shizuku by com.pluskey.shell.ShizukuBridge.state.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    IconSection(R.drawable.ic_t_keyboard, "Buttons without accessibility") {
        SwitchRow("Use only Shizuku for buttons", cfg.shizukuOnly) { v ->
            scope.launch { com.pluskey.service.ShizukuOnly.set(ctx, v) }
        }
        Text("Shizuku reads your buttons and runs what they're set to, so PlusKey's accessibility service can stay off " +
            "(some apps stutter or won't open while one is on). A small notification keeps PlusKey running.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Without accessibility: a button can't replace its normal job (it still does it, with yours on top), " +
            "and per-app refresh rate, app-open triggers and the liquid glass look need accessibility. Even with this off, " +
            "the Plus Key keeps working through Shizuku if Android ever stops the accessibility service.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (cfg.shizukuOnly && shizuku != com.pluskey.shell.ShizukuState.READY)
            Text("Shizuku isn't connected, so buttons won't work until it is.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error)
    }
}

@Composable
fun BypassChargeCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    val st by com.pluskey.toggles.BypassCharge.status.collectAsState()
    androidx.compose.runtime.LaunchedEffect(cfg.bypassAtLimit) { com.pluskey.toggles.BypassCharge.check(ctx, force = true) }
    IconSection(R.drawable.ic_t_bolt, "Bypass charging at the limit") {
        SwitchRow("Bypass charging when the limit is reached", cfg.bypassAtLimit) { v ->
            Store.update { it.copy(bypassAtLimit = v) }
            com.pluskey.toggles.BypassCharge.check(ctx, force = true)
        }
        val s = st
        if (cfg.bypassAtLimit && s != null && s.limit != null) Text(
            "Battery ${s.level}% · limit ${s.limit}% · " + (if (s.plugged) "plugged in" else "not plugged in") +
                " · bypass " + (if (s.bypass == true) "on" else "off"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
        )
        Text("While plugged in at your charge limit, the phone runs straight from the charger instead of the battery. " +
            "It switches off again when you unplug, or when the limit goes up (like 100% before an alarm) so it can keep charging, " +
            "then comes back on at 100%. Needs Shizuku.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun IdleSaverCard() {
    var on by remember { androidx.compose.runtime.mutableStateOf(com.pluskey.toggles.Toggles.flag(com.pluskey.toggles.IdleSaver.FLAG)) }
    IconSection(R.drawable.ic_t_leaf, "Idle battery saver") {
        SwitchRow("Battery saver while the screen is off", on) { v ->
            on = v
            com.pluskey.toggles.Toggles.setFlag(com.pluskey.toggles.IdleSaver.FLAG, v)
        }
        Text("Turns battery saver on the moment the screen goes off and off again when it comes on. " +
            "If you turned battery saver on yourself, it stays on. Needs Shizuku. Also available as a toggle preset for Quick Settings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AutoBackupSection(onStatus: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val cfg by Store.config.collectAsState()
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        Store.update { it.copy(backupFolder = uri.toString(), autoBackup = true) }
        onStatus(com.pluskey.toggles.AutoBackup.runNow(ctx)?.let { "Couldn't back up: $it" } ?: "First automatic backup saved")
    }
    SwitchRow("Back up automatically", cfg.autoBackup) { v ->
        if (v && cfg.backupFolder.isEmpty()) pickFolder.launch(null) else Store.update { it.copy(autoBackup = v) }
    }
    if (cfg.autoBackup) {
        val folder = remember(cfg.backupFolder) {
            android.net.Uri.decode(cfg.backupFolder).substringAfterLast(':').ifEmpty { "Chosen folder" }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1 to "Daily", 7 to "Weekly").forEach { (d, l) ->
                androidx.compose.material3.FilterChip(cfg.backupEveryDays == d, { Store.update { it.copy(backupEveryDays = d) } }, { Text(l) })
            }
            listOf(3, 7, 14).forEach { k ->
                androidx.compose.material3.FilterChip(cfg.backupKeep == k, { Store.update { it.copy(backupKeep = k) } }, { Text("Keep $k") })
            }
        }
        val last = com.pluskey.toggles.AutoBackup.lastRun(ctx)
        Text("Folder: $folder · last: " + (if (last == 0L) "never" else
            java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(last))),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ pickFolder.launch(null) }, Modifier.weight(1f)) { Text("Change folder") }
            OutlinedButton({
                onStatus(com.pluskey.toggles.AutoBackup.runNow(ctx)?.let { "Couldn't back up: $it" } ?: "Backup saved")
            }, Modifier.weight(1f)) { Text("Back up now") }
        }
    }
}

@Composable
fun WatchdogCard() {
    val cfg by Store.config.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var allowed by remember { androidx.compose.runtime.mutableStateOf(
        ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { allowed = it }
    IconSection(R.drawable.ic_t_eye, "Watchdog") {
        if (cfg.watchdog && !allowed) androidx.compose.material3.Button({
            ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }, Modifier.fillMaxWidth()) { Text("Allow notifications so it can tell you") }
        SwitchRow("Tell me if button access or Shizuku stops", cfg.watchdog) { v ->
            Store.update { it.copy(watchdog = v) }
            com.pluskey.toggles.Watchdog.check(ctx)
        }
        Text("Checks every 15 minutes and soon after a drop. Button access is switched back on by itself when it can " +
            "(after one-tap setup); otherwise the notification takes you straight to the fix.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
