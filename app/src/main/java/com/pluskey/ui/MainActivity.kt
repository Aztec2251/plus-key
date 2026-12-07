package com.pluskey.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import com.pluskey.R
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Binding
import com.pluskey.model.Gesture
import com.pluskey.model.KeyConfig
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.shell.ShizukuState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFFF5A3C), onPrimary = Color.White,
                    background = Color(0xFF101012), surface = Color(0xFF101012),
                    surfaceVariant = Color(0xFF1C1C20), surfaceContainerHigh = Color(0xFF1C1C20),
                ),
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Screen(resumeTick.intValue)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridge.refresh()
        Setup.enableAccessibilityDirect(this) // silently re-enable if we hold the permission
        resumeTick.intValue++
    }
}

private val tabs = listOf(
    "Toggles" to R.drawable.ic_t_power,
    "Flows" to R.drawable.ic_t_flow,
    "Plus Key" to R.drawable.ic_plus,
    "Settings" to R.drawable.ic_t_settings,
)

@Composable
private fun Screen(tick: Int) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.safeDrawingPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tabs[tab].first, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            SetupCard(tick)
            when (tab) {
                0 -> TogglesScreen(tick)
                1 -> FlowsScreen()
                2 -> {
                    PlusKeyCard()
                    RulesCard()
                    QuickMenuCard()
                }
                else -> {
                    HapticsCard()
                    AlarmChargeCard()
                    IdleSaverCard()
                    MusicCard()
                    LockMediaCard()
                    BackupCard()
                    ButtonTesterCard()
                    ScreenCaptureCard()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceVariant) {
            tabs.forEachIndexed { i, (label, icon) ->
                NavigationBarItem(tab == i, { tab = i }, { Icon(painterResource(icon), null) }, label = { Text(label) })
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "●" else "○", color = if (ok) Color(0xFF4CD964) else MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(10.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (!ok && action != null) TextButton(onAction) { Text(action) }
    }
}

// ---------------- setup ----------------

@Composable
private fun SetupCard(tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuBridge.state.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val a11y = remember(tick, refresh) { Setup.accessibilityOn(ctx) }
    val media = remember(tick, refresh) { Setup.mediaAccessOn(ctx) }

    if (a11y && media && shizuku == ShizukuState.READY) {
        Section("Status") { StatusRow(true, "Everything's running") }
        return
    }
    Section("Setup") {
        StatusRow(shizuku == ShizukuState.READY, shizuku.label,
            action = if (shizuku == ShizukuState.NEEDS_PERMISSION) "Grant" else if (shizuku == ShizukuState.NOT_RUNNING) "Open" else null,
        ) {
            if (shizuku == ShizukuState.NEEDS_PERMISSION) ShizukuBridge.requestPermission()
            else ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(ctx::startActivity)
        }
        StatusRow(a11y, "Button access (accessibility)", "Open") {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        StatusRow(media, "Media control access", "Open") {
            ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        if (shizuku == ShizukuState.READY && !(a11y && media)) {
            Button({ scope.launch { Setup.autoSetup(ctx); refresh++ } }, Modifier.fillMaxWidth()) {
                Text("Set up everything with Shizuku")
            }
        }
        Text(
            "Shizuku lets PlusKey read the Plus Key directly (even with the screen off) and switch the rest on for you.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------- Plus Key ----------------

private val plusDefaults = mapOf(
    Gesture.SINGLE to Action(ActionType.SMART_MEDIA),
    Gesture.DOUBLE to Action(ActionType.SPOTIFY),
    Gesture.TRIPLE to Action(ActionType.CAMERA),
    Gesture.HOLD to Action(ActionType.FLASHLIGHT),
)

@Composable
private fun PlusKeyCard() {
    val cfg by Store.config.collectAsState()
    val shizuku by ShizukuBridge.state.collectAsState()
    var recording by remember { mutableStateOf(false) }
    val key = cfg.plusKeyId?.let(cfg::key)

    Section("Plus Key") {
        if (key == null) {
            Text("Press Detect, then press the Plus Key once.", style = MaterialTheme.typography.bodyMedium)
            Button({ usePlusKey(735, 0) }, Modifier.fillMaxWidth()) { Text("Use OnePlus 15 Plus Key (scan code 735)") }
            OutlinedButton({ recording = true }, Modifier.fillMaxWidth()) { Text("Detect it instead") }
        } else {
            Gesture.entries.filter { it != Gesture.TRIPLE || key.tripleEnabled }.forEach { g ->
                val current = cfg.bindings.firstOrNull { it.keyId == key.id && it.gesture == g && it.appPkg == null && it.state == null }?.action ?: Action()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(g.label, Modifier.width(110.dp), style = MaterialTheme.typography.bodyMedium)
                    ActionChooser(current, Modifier.weight(1f)) { Store.setGlobal(key.id, g, it) }
                }
            }
            KeyTiming(key)
            Row {
                TextButton({ recording = true }) { Text("Re-detect") }
                Spacer(Modifier.weight(1f))
                TextButton({ Store.update { c -> c.copy(bindings = c.bindings.filterNot { it.keyId == key.id && it.appPkg == null && it.state == null } +
                    plusDefaults.map { (g, a) -> Binding(keyId = key.id, gesture = g, action = a) }) } }) { Text("Reset defaults") }
            }
        }
    }

    if (recording) RecordDialog(
        prompt = "Press the Plus Key now.",
        warning = if (shizuku != ShizukuState.READY) "Shizuku isn't connected, so only keys the OS passes to apps can be detected." else null,
        onResult = { r ->
            recording = false
            usePlusKey(r.scanCode, r.keyCode)
        },
        onDismiss = { recording = false },
    )
}

/** Registers the Plus Key by scan code and applies the default presets if it has no rules yet. */
private fun usePlusKey(scan: Int, keyCode: Int) {
    val k = Store.upsertKey("Plus Key", scan, keyCode)
    Store.update { c ->
        val hasRules = c.bindings.any { it.keyId == k.id }
        c.copy(
            keys = c.keys.map { if (it.id == k.id) it.copy(label = "Plus Key") else it },
            plusKeyId = k.id,
            bindings = if (hasRules) c.bindings else c.bindings + plusDefaults.map { (g, a) -> Binding(keyId = k.id, gesture = g, action = a) },
        )
    }
}

private val stateLabels = linkedMapOf("off" to "Screen off", "locked" to "Lock screen", "unlocked" to "Unlocked")

@Composable
private fun QuickMenuCard() {
    val cfg by Store.config.collectAsState()
    Section("Quick menu") {
        Text("Set a press to \"Quick menu\" and it pops up these choices. Add up to 8.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cfg.quickMenu.forEachIndexed { i, a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActionChooser(a, Modifier.weight(1f)) { na ->
                    Store.update { c -> c.copy(quickMenu = c.quickMenu.toMutableList().also { it[i] = na }) }
                }
                TextButton({ Store.update { c -> c.copy(quickMenu = c.quickMenu.toMutableList().also { it.removeAt(i) }) } }) { Text("Remove") }
            }
        }
        if (cfg.quickMenu.size < 8) OutlinedButton({
            Store.update { c -> c.copy(quickMenu = c.quickMenu + Action(ActionType.FLASHLIGHT)) }
        }, Modifier.fillMaxWidth()) { Text("Add choice") }
    }
}

@Composable
private fun KeyTiming(key: KeyConfig) {
    SwitchRow("Triple press (off = faster double press)", key.tripleEnabled) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(tripleEnabled = v) else it }) }
    }
    TimingSlider("Wait for next press", key.multiClickMs, 150..1000) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(multiClickMs = v) else it }) }
    }
    TimingSlider("Hold time", key.longPressMs, 200..1500) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(longPressMs = v) else it }) }
    }
}

// ---------------- per-app rules & other buttons ----------------

@Composable
private fun RulesCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var expandedKey by remember { mutableStateOf<String?>(null) }

    // Everything except the Plus Key's "everywhere" presets (those live in the card above).
    val rules = cfg.bindings.filterNot { it.keyId == cfg.plusKeyId && it.appPkg == null && it.state == null }

    Section("App rules & other buttons") {
        Text("Rules for an app or a screen state (screen off, lock screen, unlocked) win over the everywhere setting.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        rules.forEach { b ->
            val key = cfg.key(b.keyId) ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${key.label} · ${b.gesture.label}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        (b.appPkg?.let { "In " + Apps.label(ctx, it) } ?: "Everywhere") +
                            (b.state?.let { " · " + stateLabels[it]?.lowercase() } ?: "") + " → " + describe(ctx, b.action),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton({ Store.update { c -> c.copy(bindings = c.bindings.filterNot { it.id == b.id }) } }) { Text("Remove") }
            }
        }
        Button({ editing = true }, Modifier.fillMaxWidth()) { Text("Add rule") }

        val others = cfg.keys.filter { it.id != cfg.plusKeyId }
        if (others.isNotEmpty()) {
            Text("Button timing", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            others.forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(k.label, Modifier.weight(1f))
                    TextButton({ expandedKey = if (expandedKey == k.id) null else k.id }) { Text(if (expandedKey == k.id) "Done" else "Timing") }
                    TextButton({ Store.update { c -> c.copy(keys = c.keys - k, bindings = c.bindings.filterNot { it.keyId == k.id }) } }) { Text("Forget") }
                }
                if (expandedKey == k.id) KeyTiming(k)
            }
        }
    }

    if (editing) RuleDialog(onDismiss = { editing = false })
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RuleDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var keyId by remember { mutableStateOf(cfg.plusKeyId ?: cfg.keys.firstOrNull()?.id) }
    var gesture by remember { mutableStateOf(Gesture.SINGLE) }
    var app by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf(Action(ActionType.PLAY_PAUSE)) }
    var recording by remember { mutableStateOf(false) }
    var pickingApp by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New rule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Button", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton({ recording = true }) { Text(cfg.key(keyId ?: "")?.label ?: "Record a button") }
                }
                Text("Press", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Gesture.entries.forEach { g ->
                        FilterChip(gesture == g, { gesture = g }, { Text(g.label.removeSuffix(" press")) })
                    }
                }
                Text("When", style = MaterialTheme.typography.labelLarge)
                OutlinedButton({ pickingApp = true }, Modifier.fillMaxWidth()) {
                    Text(app?.let { "In " + Apps.label(ctx, it) } ?: "Everywhere")
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(state == null, { state = null }, { Text("Any time") })
                    stateLabels.forEach { (k, label) -> FilterChip(state == k, { state = k }, { Text(label) }) }
                }
                Text("Do", style = MaterialTheme.typography.labelLarge)
                ActionChooser(action, Modifier.fillMaxWidth()) { action = it }
            }
        },
        confirmButton = {
            TextButton({
                val k = keyId ?: return@TextButton
                Store.update { c ->
                    c.copy(bindings = c.bindings.filterNot { it.keyId == k && it.gesture == gesture && it.appPkg == app && it.state == state } +
                        Binding(keyId = k, gesture = gesture, appPkg = app, state = state, action = action))
                }
                onDismiss()
            }, enabled = keyId != null) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )

    if (recording) RecordDialog("Press the button you want to use.", null, onResult = { r ->
        recording = false
        keyId = Store.upsertKey(r.label, r.scanCode, r.keyCode).id
    }, onDismiss = { recording = false })

    if (pickingApp) AppPickerDialog("Only in…", everywhereOption = true, onPick = { app = it; pickingApp = false }, onDismiss = { pickingApp = false })
}

// ---------------- music ----------------

@Composable
private fun MusicCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var picking by remember { mutableStateOf(false) }

    Section("Music") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Music app", style = MaterialTheme.typography.bodyMedium)
                Text("Used by the Spotify preset, and by Smart when there's nothing to resume",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton({ picking = true }) { Text(Apps.label(ctx, cfg.musicPkg)) }
        }
        SwitchRow("Close music app after starting it (back)", cfg.returnToApp) { v -> Store.update { it.copy(returnToApp = v) } }
        TimingSlider("Wait before resuming music", cfg.resumeDelayMs, 0..3000) { v -> Store.update { it.copy(resumeDelayMs = v) } }
        Text("How long to wait after the music app opens before pressing play. If it doesn't start, it keeps retrying every 1/4 s.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (picking) AppPickerDialog("Music app", onPick = { pkg ->
        picking = false
        if (pkg != null) Store.update { it.copy(musicPkg = pkg) }
    }, onDismiss = { picking = false })
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onChange)
    }
}

// ---------------- diagnostics ----------------

@Composable
private fun ScreenCaptureCard() {
    var status by remember { mutableStateOf<String?>(null) }
    Section("Screen capture") {
        Text("For setting up lock-screen actions: tap Capture, lock your phone with music playing, and wait for the double buzz (5 s). A text file listing what's on screen is saved to Downloads.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({
            val svc = com.pluskey.service.KeyService.instance
            if (svc == null) status = "Turn on button access (accessibility) first"
            else {
                status = "Capturing in 5 s… lock your phone now"
                svc.captureScreenLater(5_000) { status = it }
            }
        }, Modifier.fillMaxWidth()) { Text("Capture in 5 seconds") }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun ButtonTesterCard() {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }
    val log by com.pluskey.engine.KeyHub.rawLog.collectAsState()

    Section("Button tester") {
        if (!open) {
            Text("Plus Key not detected? This shows every input device and every raw press.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ open = true; scope.launch { report = ShizukuBridge.inputReport() } }, Modifier.fillMaxWidth()) { Text("Open tester") }
            return@Section
        }
        val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        Text("Input devices", style = MaterialTheme.typography.labelLarge)
        Text(report.ifEmpty { "Loading…" }, style = mono)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                ShizukuBridge.restartRawMonitor()
                scope.launch { kotlinx.coroutines.delay(500); report = ShizukuBridge.inputReport() }
            }) { Text("Restart listener") }
            TextButton({ open = false }) { Text("Close") }
        }
        Text("Live presses (press the Plus Key now)", style = MaterialTheme.typography.labelLarge)
        Text(if (log.isEmpty()) "Nothing received yet" else log.joinToString("\n"), style = mono)
    }
}
