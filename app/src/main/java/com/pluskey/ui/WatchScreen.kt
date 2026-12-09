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

private fun ctxApp() = com.pluskey.flow.FlowEngine.app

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
        if (wv?.buttons?.startsWith("held") == true) TextButton({
            scope.launch {
                note = if (com.pluskey.watch.WatchLink.send(ctxApp(), com.pluskey.watch.WatchPaths.RELEASE) > 0)
                    "Told the watch to let go of its buttons. Turn holding back on in PlusKey → Settings on the watch."
                else "Watch isn't connected"
            }
        }) { Text("Release watch buttons", color = MaterialTheme.colorScheme.error) }
        val log by PhoneWatch.log.collectAsState()
        if (log.isNotEmpty()) {
            Text("Requests from the watch", style = MaterialTheme.typography.labelLarge)
            log.forEach { Hint(it) }
        }
        val wlog by PhoneWatch.watchLog.collectAsState()
        var showLog by remember { mutableStateOf(false) }
        TextButton({ showLog = !showLog; if (showLog) scope.launch { PhoneWatch.refresh() } }) {
            Text(if (showLog) "Hide the watch's log" else "Show the watch's log (${wlog.size})")
        }
        if (showLog) {
            if (wlog.isEmpty()) Hint("Nothing yet. Press a mapped button on the watch, then Refresh.")
            androidx.compose.foundation.text.selection.SelectionContainer {
                Column { wlog.forEach { Text(it, style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ scope.launch { PhoneWatch.refresh(); note = "Up to date" } }) { Text("Refresh") }
            OutlinedButton({ scope.launch { note = PhoneWatch.testLink() } }) { Text("Test the link") }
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

    cfg.keys.forEach { k -> WatchKeyRules(k.id) }
    IconSection(R.drawable.ic_t_keyboard, "Watch buttons") {
        Hint(if (cfg.keys.isEmpty()) "No buttons yet. Learn one: PlusKey opens a screen on the watch, then you press the button there."
            else "Learn another button to map it too.")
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
        Text("Button input", style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            com.pluskey.watch.WatchInput.all.forEachIndexed { i, (v, l) ->
                SegmentedButton(cfg.input == v, { editWatch(scope) { it.copy(input = v) } },
                    SegmentedButtonDefaults.itemShape(i, com.pluskey.watch.WatchInput.all.size)) {
                    Text(l.removeSuffix(" only"), maxLines = 1)
                }
            }
        }
        Hint(when (cfg.input) {
            com.pluskey.watch.WatchInput.SHIZUKU -> "Only Shizuku reads the buttons; the accessibility service stays out of it. Needs Shizuku running on the watch."
            com.pluskey.watch.WatchInput.ACCESSIBILITY -> "Only the accessibility service reads the buttons; Shizuku never takes one over. The power button then still does its own job."
            else -> "Shizuku takes over buttons it can; the accessibility service covers the rest."
        })
        PercentSlider("Hold time for a long press", cfg.longPressMs, 250..1000, " ms") { v -> editWatch(scope) { it.copy(longPressMs = (v / 10) * 10) } }
        PercentSlider("Gap between presses", cfg.multiClickMs, 200..700, " ms") { v -> editWatch(scope) { it.copy(multiClickMs = (v / 10) * 10) } }
        SwitchRow("Vibrate when a press runs something", cfg.vibrate) { v -> editWatch(scope) { it.copy(vibrate = v) } }
    }
}

/** Icon for a watch action. */
private fun watchIcon(t: WatchActionType): Int = when (t) {
    WatchActionType.NONE -> R.drawable.ic_t_power_x
    WatchActionType.BACK, WatchActionType.HOME, WatchActionType.RECENTS -> R.drawable.ic_t_home
    WatchActionType.NOTIFICATIONS -> R.drawable.ic_t_bell
    WatchActionType.QUICK_SETTINGS -> R.drawable.ic_t_settings
    WatchActionType.SCREENSHOT -> R.drawable.ic_t_image
    WatchActionType.PLAY_PAUSE, WatchActionType.NEXT, WatchActionType.PREVIOUS,
    WatchActionType.PHONE_PLAY_PAUSE, WatchActionType.PHONE_NEXT, WatchActionType.PHONE_PREVIOUS -> R.drawable.ic_t_music
    WatchActionType.VOLUME_UP, WatchActionType.VOLUME_DOWN -> R.drawable.ic_t_volume
    WatchActionType.OPEN_APP -> R.drawable.ic_t_watch
    WatchActionType.TIMER, WatchActionType.STOPWATCH -> R.drawable.ic_t_timer
    WatchActionType.ASSISTANT -> R.drawable.ic_t_mic
    WatchActionType.FLASHLIGHT -> R.drawable.ic_t_sun
    WatchActionType.DND -> R.drawable.ic_t_dnd
    WatchActionType.QUICK_MENU -> R.drawable.ic_t_star
    WatchActionType.PHONE_TOGGLE -> R.drawable.ic_t_power
    WatchActionType.PHONE_FLOW -> R.drawable.ic_t_flow
    WatchActionType.PHONE_FLASHLIGHT -> R.drawable.ic_t_flashlight
    WatchActionType.FIND_PHONE -> R.drawable.ic_t_phone
    WatchActionType.PHONE_ACTION -> R.drawable.ic_t_phone
}

/** Where an action runs, shown under its name in the picker. */
private fun watchHint(t: WatchActionType): String = when (t) {
    WatchActionType.HOME -> "Go to the watch face"
    WatchActionType.OPEN_APP -> "An app on the watch"
    WatchActionType.FLASHLIGHT -> "Turns the watch screen into a white light"
    WatchActionType.QUICK_MENU -> "PlusKey's quick menu on the watch"
    WatchActionType.PHONE_TOGGLE -> "Flip one of your phone toggles"
    WatchActionType.PHONE_FLOW -> "Run one of your flows on the phone"
    WatchActionType.FIND_PHONE -> "Rings the phone loudly, even on silent"
    WatchActionType.PHONE_ACTION -> "Anything the Plus Key can do"
    else -> ""
}

/** Button showing a watch action, styled like the Plus Key's action buttons. */
@Composable
private fun WatchActionButton(a: WatchAction?, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier) {
        Text(a?.takeIf { it.type != WatchActionType.NONE }?.title() ?: "Nothing", maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }

/** Vibration on/off for one press (dim = follows the general setting). */
@Composable
private fun WatchVibe(b: WatchBinding, general: Boolean, onSet: (Boolean?) -> Unit) {
    val on = b.vibrate ?: general
    IconButton({ onSet((!on).takeIf { it != general }) }) {
        Icon(androidx.compose.ui.res.painterResource(if (on) R.drawable.ic_t_vibration else R.drawable.ic_t_vibration_x),
            if (on) "Vibrates" else "Doesn't vibrate", Modifier.size(20.dp),
            tint = if (b.vibrate != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One watch button, laid out like the Plus Key card: each press, its action and its vibration. */
@Composable
private fun WatchKeyRules(keyId: String) {
    val scope = rememberCoroutineScope()
    val cfg by PhoneWatch.store.state.collectAsState()
    val wv by PhoneWatch.watchVersion.collectAsState()
    val k = cfg.key(keyId) ?: return
    var picking by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    fun setVibe(b: WatchBinding, v: Boolean?) = editWatch(scope) { c ->
        c.copy(bindings = c.bindings.map { if (it.id == b.id) it.copy(vibrate = v) else it })
    }

    IconSection(R.drawable.ic_t_watch, k.label) {
        val b0 = wv?.buttons ?: ""
        if (k.needsShizuku && !b0.startsWith("held")) Text(
            if (b0.contains("holding turned off"))
                "Holding is turned off on the watch, so this button also does its own job. Turn it back on: watch → PlusKey → Settings → Hold buttons."
            else "The watch only shows apps this button going down, so its own action still runs and long presses can't be told apart. " +
                "Start Shizuku on the watch and allow PlusKey (watch: PlusKey → Settings → Shizuku) to take it over fully.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        WatchCodes.standard.forEach { (code, label) ->
            val b = cfg.binding(keyId, code)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(100.dp), style = MaterialTheme.typography.bodyMedium)
                WatchActionButton(b?.action, Modifier.weight(1f)) { picking = code }
                if (b != null) WatchVibe(b, cfg.vibrate) { setVibe(b, it) } else Spacer(Modifier.width(48.dp))
            }
        }

        val mine = cfg.bindings.filter { it.keyId == keyId && WatchCodes.standard.none { s -> s.first == it.code } }
        Text("Your patterns", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
        if (mine.isEmpty()) Hint("None yet. Add one and pick its shorts and longs.")
        mine.forEach { b ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(WatchCodes.show(b.code), Modifier.width(100.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                WatchActionButton(b.action, Modifier.weight(1f)) { picking = b.code }
                WatchVibe(b, cfg.vibrate) { setVibe(b, it) }
                TextButton({ editWatch(scope) { c -> c.copy(bindings = c.bindings.filterNot { it.id == b.id }) } },
                    contentPadding = PaddingValues(0.dp), modifier = Modifier.width(34.dp)) { Text("✕") }
            }
        }
        OutlinedButton({ building = true }, Modifier.fillMaxWidth()) { Text("Add a pattern") }
        Row {
            TextButton({ renaming = true }) { Text("Rename") }
            Spacer(Modifier.weight(1f))
            TextButton({ editWatch(scope) { c -> c.copy(keys = c.keys - k, bindings = c.bindings.filterNot { it.keyId == keyId }) } }) {
                Text("Remove button", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    picking?.let { code ->
        WatchActionPicker(true, onDismiss = { picking = null }) { a ->
            picking = null
            editWatch(scope) { c ->
                val old = c.bindings.firstOrNull { it.keyId == keyId && it.code == code }
                val rest = c.bindings.filterNot { it.keyId == keyId && it.code == code }
                c.copy(bindings = if (a == null || a.type == WatchActionType.NONE) rest
                    else rest + WatchBinding(keyId = keyId, code = code, action = a, vibrate = old?.vibrate))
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
    val groups = listOf(
        "On the watch" to listOf(WatchActionType.HOME, WatchActionType.BACK, WatchActionType.RECENTS, WatchActionType.NOTIFICATIONS,
            WatchActionType.QUICK_SETTINGS, WatchActionType.OPEN_APP, WatchActionType.QUICK_MENU, WatchActionType.FLASHLIGHT,
            WatchActionType.DND, WatchActionType.TIMER, WatchActionType.STOPWATCH, WatchActionType.ASSISTANT, WatchActionType.SCREENSHOT),
        "Music" to listOf(WatchActionType.PLAY_PAUSE, WatchActionType.NEXT, WatchActionType.PREVIOUS,
            WatchActionType.VOLUME_UP, WatchActionType.VOLUME_DOWN),
        "On the phone" to listOf(WatchActionType.PHONE_FLASHLIGHT, WatchActionType.FIND_PHONE, WatchActionType.PHONE_PLAY_PAUSE,
            WatchActionType.PHONE_NEXT, WatchActionType.PHONE_PREVIOUS, WatchActionType.PHONE_TOGGLE, WatchActionType.PHONE_FLOW,
            WatchActionType.PHONE_ACTION),
    )
    val labels = mapOf(
        WatchActionType.HOME to "Watch face", WatchActionType.PLAY_PAUSE to "Play / pause", WatchActionType.FLASHLIGHT to "Screen light",
        WatchActionType.PHONE_FLASHLIGHT to "Flashlight", WatchActionType.PHONE_PLAY_PAUSE to "Play / pause",
        WatchActionType.PHONE_NEXT to "Next track", WatchActionType.PHONE_PREVIOUS to "Previous track",
        WatchActionType.PHONE_TOGGLE to "A toggle", WatchActionType.PHONE_FLOW to "A flow", WatchActionType.PHONE_ACTION to "Any Plus Key action",
        WatchActionType.TIMER to "Start a timer", WatchActionType.OPEN_APP to "Open an app",
    )

    AlertDialog(onDismiss,
        title = { Text(stage?.let { labels[it] ?: it.label } ?: "What should it do?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                when (stage) {
                    null -> {
                        if (clear) item { PickRow("Nothing", "Clear this press", R.drawable.ic_t_power_x) { onPick(null) } }
                        groups.forEach { (g, types) ->
                            item {
                                Text(g, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                            }
                            items(types) { t ->
                                PickRow(labels[t] ?: t.label, watchHint(t), watchIcon(t), more = t in setOf(WatchActionType.OPEN_APP,
                                    WatchActionType.TIMER, WatchActionType.PHONE_TOGGLE, WatchActionType.PHONE_FLOW, WatchActionType.PHONE_ACTION)) {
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
private fun PickRow(t: String, sub: String = "", icon: Int = 0, more: Boolean = false, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != 0) {
            Icon(androidx.compose.ui.res.painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(t, style = MaterialTheme.typography.bodyLarge)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (more) Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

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
