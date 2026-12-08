package com.pluskey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.Action
import com.pluskey.model.Store
import com.pluskey.watch.WatchAction
import com.pluskey.watch.WatchActionType
import com.pluskey.watch.WatchBinding
import com.pluskey.watch.WatchCodes
import com.pluskey.watch.WatchConfig
import com.pluskey.watch.WatchJson
import com.pluskey.watchlink.PhoneWatch
import kotlinx.coroutines.launch

private fun editWatch(scope: kotlinx.coroutines.CoroutineScope, f: (WatchConfig) -> WatchConfig) =
    scope.launch { PhoneWatch.store.edit(f) }

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** More → Watch: set up the Wear OS companion from the phone. Changes sync to the watch (and back). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatchScreen() {
    val scope = rememberCoroutineScope()
    val cfg by PhoneWatch.store.state.collectAsState()
    val connected by PhoneWatch.connected.collectAsState()
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { PhoneWatch.refresh() }

    IconSection(R.drawable.ic_t_watch, "Watch") {
        Text(if (connected.isEmpty()) "No watch connected" else "Connected: " + connected.joinToString(),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            color = if (connected.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Hint("Map your watch's buttons here or on the watch itself; changes on either side show up on the other.")
        val wv by PhoneWatch.watchVersion.collectAsState()
        wv?.buttons?.takeIf { it.isNotEmpty() }?.let { Text("Watch buttons: $it", style = MaterialTheme.typography.bodyMedium) }
        val log by PhoneWatch.log.collectAsState()
        if (log.isNotEmpty()) {
            Text("Requests from the watch", style = MaterialTheme.typography.labelLarge)
            log.forEach { Hint(it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ scope.launch { PhoneWatch.refresh(); note = "Up to date" } }) { Text("Refresh") }
        }
        var help by remember { mutableStateOf(false) }
        TextButton({ help = !help }) { Text(if (help) "Hide setup steps" else "How to set up the watch") }
        if (help) Hint(
            "1. First time only: install PlusKey-Watch.apk on the watch (wireless debugging on the watch, then: adb install PlusKey-Watch.apk).\n" +
                "2. Turn on button access: on the watch, Settings → Accessibility → PlusKey. If your watch doesn't list it, run:\n" +
                "adb shell settings put secure enabled_accessibility_services com.pluskey/com.pluskey.wear.WatchKeyService\n" +
                "adb shell settings put secure accessibility_enabled 1\n" +
                "3. Let it install its own updates from the phone:\n" +
                "adb shell appops set com.pluskey REQUEST_INSTALL_PACKAGES allow\n" +
                "4. Learn a button below (or on the watch: PlusKey → Buttons → Add a button).\n" +
                "5. So a button stops doing its own job (and to use the main button): run Shizuku on the watch and allow PlusKey " +
                "(PlusKey on the watch → Settings → Shizuku). Then PlusKey takes those buttons over completely and hands back " +
                "every press you haven't mapped.",
        )
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    WatchUpdateCard()

    IconSection(R.drawable.ic_t_keyboard, "Buttons") {
        if (cfg.keys.isEmpty()) Hint("No buttons yet. Learn one: PlusKey opens a screen on the watch, then you press the button there.")
        cfg.keys.forEach { k -> WatchKeyRules(k.id) }
        Button({
            scope.launch { note = if (PhoneWatch.learn()) "Press the button on your watch now" else "Watch isn't connected" }
        }, Modifier.fillMaxWidth()) { Text("Learn a button on the watch") }
    }

    IconSection(R.drawable.ic_t_flow, "Watch quick menu") {
        Hint("Opened by the \"Quick menu\" action, or from PlusKey on the watch.")
        var adding by remember { mutableStateOf(false) }
        cfg.quickMenu.forEachIndexed { i, a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(a.title(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (i > 0) TextButton({
                    editWatch(scope) { c -> c.copy(quickMenu = c.quickMenu.toMutableList().apply { add(i - 1, removeAt(i)) }) }
                }) { Text("↑") }
                TextButton({ editWatch(scope) { c -> c.copy(quickMenu = c.quickMenu.filterIndexed { j, _ -> j != i }) } }) { Text("✕") }
            }
        }
        OutlinedButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Add an item") }
        if (adding) WatchActionPicker(false, onDismiss = { adding = false }) { a ->
            adding = false
            if (a != null) editWatch(scope) { c -> c.copy(quickMenu = c.quickMenu + a) }
        }
    }

    IconSection(R.drawable.ic_t_settings, "Watch settings") {
        PercentSlider("Hold time for a long press", cfg.longPressMs, 250..1000, " ms") { v -> editWatch(scope) { it.copy(longPressMs = (v / 10) * 10) } }
        PercentSlider("Gap between presses", cfg.multiClickMs, 200..700, " ms") { v -> editWatch(scope) { it.copy(multiClickMs = (v / 10) * 10) } }
        SwitchRow("Vibrate when a press runs something", cfg.vibrate) { v -> editWatch(scope) { it.copy(vibrate = v) } }
    }
}

/** One watch button: each press and pattern, with what it does. */
@Composable
private fun WatchKeyRules(keyId: String) {
    val scope = rememberCoroutineScope()
    val cfg by PhoneWatch.store.state.collectAsState()
    val k = cfg.key(keyId) ?: return
    var picking by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(k.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        TextButton({ renaming = true }) { Text("Rename") }
        TextButton({ editWatch(scope) { c -> c.copy(keys = c.keys - k, bindings = c.bindings.filterNot { it.keyId == keyId }) } }) { Text("Remove") }
    }
    val patterns = cfg.bindings.filter { it.keyId == keyId && WatchCodes.standard.none { s -> s.first == it.code } }.map { it.code }
    (WatchCodes.standard.map { it.first } + patterns).forEach { code ->
        val b = cfg.binding(keyId, code)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(WatchCodes.label(code), Modifier.width(130.dp), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton({ picking = code }, Modifier.weight(1f)) { Text(b?.action?.title() ?: "Nothing", maxLines = 1) }
        }
    }
    TextButton({ building = true }) { Text("Add a pattern") }

    picking?.let { code ->
        WatchActionPicker(true, onDismiss = { picking = null }) { a ->
            picking = null
            editWatch(scope) { c ->
                val rest = c.bindings.filterNot { it.keyId == keyId && it.code == code }
                c.copy(bindings = if (a == null || a.type == WatchActionType.NONE) rest else rest + WatchBinding(keyId = keyId, code = code, action = a))
            }
        }
    }
    if (building) PatternDialog("", cfg.bindings.filter { it.keyId == keyId }.map { it.code }.toSet() +
        WatchCodes.standard.map { it.first }) { code ->
        building = false
        if (code != null) picking = code
    }
    if (renaming) {
        var name by remember { mutableStateOf(k.label) }
        AlertDialog({ renaming = false }, title = { Text("Rename button") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    renaming = false
                    editWatch(scope) { c -> c.copy(keys = c.keys.map { if (it.id == keyId) it.copy(label = name.trim().ifEmpty { k.label }) else it }) }
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ renaming = false }) { Text("Cancel") } })
    }
}

/** Picks a watch action. [clear]: offer "Nothing". Returns null for nothing / cleared. */
@Composable
private fun WatchActionPicker(clear: Boolean, onDismiss: () -> Unit, onPick: (WatchAction?) -> Unit) {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val apps by PhoneWatch.apps.collectAsState()
    var stage by remember { mutableStateOf<WatchActionType?>(null) }
    var phoneAction by remember { mutableStateOf(Action()) }

    AlertDialog(onDismiss,
        title = { Text(stage?.label ?: "What should it do?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                when (stage) {
                    null -> {
                        if (clear) item { PickRow("Nothing") { onPick(null) } }
                        WatchActionType.entries.filter { it != WatchActionType.NONE }.groupBy { it.group }.forEach { (g, types) ->
                            item { Text(g, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)) }
                            items(types) { t ->
                                PickRow(t.label) {
                                    when (t) {
                                        WatchActionType.OPEN_APP, WatchActionType.TIMER, WatchActionType.PHONE_TOGGLE,
                                        WatchActionType.PHONE_FLOW, WatchActionType.PHONE_ACTION -> stage = t
                                        else -> onPick(WatchAction(t))
                                    }
                                }
                            }
                        }
                    }
                    WatchActionType.OPEN_APP -> {
                        if (apps.isEmpty()) item { Hint("Open PlusKey on the watch once so its apps show up here.") }
                        items(apps) { a -> PickRow(a.label) { onPick(WatchAction(WatchActionType.OPEN_APP, a.pkg, "Open ${a.label}")) } }
                    }
                    WatchActionType.TIMER -> items(listOf(1, 2, 3, 5, 10, 15, 20, 30, 45, 60)) { m ->
                        PickRow("$m min") { onPick(WatchAction(WatchActionType.TIMER, "$m", "$m min timer")) }
                    }
                    WatchActionType.PHONE_TOGGLE -> {
                        if (cfg.toggles.isEmpty()) item { Hint("No toggles yet. Add some on the Toggles tab.") }
                        items(cfg.toggles) { t -> PickRow(t.title) { onPick(WatchAction(WatchActionType.PHONE_TOGGLE, t.id, "Phone: ${t.title}")) } }
                    }
                    WatchActionType.PHONE_FLOW -> {
                        if (cfg.flows.isEmpty()) item { Hint("No flows yet.") }
                        items(cfg.flows) { f -> PickRow(f.name) { onPick(WatchAction(WatchActionType.PHONE_FLOW, f.name, "Flow: ${f.name}")) } }
                    }
                    WatchActionType.PHONE_ACTION -> item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Hint("Anything the Plus Key can do, run on the phone.")
                            ActionChooser(phoneAction, Modifier.fillMaxWidth()) { phoneAction = it }
                            Button({
                                onPick(WatchAction(WatchActionType.PHONE_ACTION, WatchJson.encodeToString(Action.serializer(), phoneAction),
                                    "Phone: " + describe(ctx, phoneAction)))
                            }, Modifier.fillMaxWidth()) { Text("Use this") }
                        }
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton({ if (stage != null) stage = null else onDismiss() }) { Text(if (stage != null) "Back" else "Cancel") } },
    )
}

@Composable
private fun PickRow(t: String, onClick: () -> Unit) =
    Text(t, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)

/** Watch app version and the "Update watch" button. */
@Composable
private fun WatchUpdateCard() {
    val scope = rememberCoroutineScope()
    val v by PhoneWatch.watchVersion.collectAsState()
    val note by PhoneWatch.updateNote.collectAsState()
    val sending by PhoneWatch.sending.collectAsState()
    val connected by PhoneWatch.connected.collectAsState()
    val newer = v == null || v!!.code < PhoneWatch.bundledVersion
    IconSection(R.drawable.ic_t_download, "Watch app") {
        Text(
            when {
                v == null -> "Not installed on the watch yet (or it hasn't checked in)"
                newer -> "Update available: ${v!!.name} on the watch, ${PhoneWatch.bundledName} here"
                else -> "Up to date (${v!!.name})"
            },
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            color = if (v != null && newer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        sending?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
        Button({
            PhoneWatch.updateNote.value = null
            scope.launch { PhoneWatch.updateNote.value = PhoneWatch.pushUpdate() }
        }, Modifier.fillMaxWidth(), enabled = sending == null && connected.isNotEmpty() && v != null) {
            Text(if (v != null && !newer) "Reinstall on the watch" else "Update the watch app")
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (v != null && !v!!.canInstall) Hint(
            "The watch hasn't allowed PlusKey to install updates yet. Allow it once with adb (wireless debugging on the watch):\n" +
                "adb shell appops set com.pluskey REQUEST_INSTALL_PACKAGES allow",
        )
        if (v == null) Hint("The first install needs a computer (see setup steps above). After that, updates come from here.")
        else Hint("This phone app carries the matching watch app, so whenever PlusKey updates, the watch can follow from here.")
    }
}
