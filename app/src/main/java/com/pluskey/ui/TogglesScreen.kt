package com.pluskey.ui

import android.app.StatusBarManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon as M3Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pluskey.model.Store
import com.pluskey.model.TileIcon
import com.pluskey.model.Toggle
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TogglesScreen(tick: Int) {
    val cfg by Store.config.collectAsState()
    var editing by remember { mutableStateOf<Toggle?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var reorder by remember { mutableStateOf(false) }

    // Re-read real states whenever the app comes back to the front.
    LaunchedEffect(tick) { Store.current.toggles.forEach { Toggles.refresh(it) } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Shell-command switches, run through Shizuku. Tap one to edit it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (cfg.toggles.size > 4 || reorder) Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Search toggles") })
            TextButton({ reorder = !reorder; query = "" }) { Text(if (reorder) "Done" else "Reorder") }
        }

        val shown = cfg.toggles.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
        shown.forEach { t ->
            if (reorder) ReorderRow(t.title, first = t == cfg.toggles.first(), last = t == cfg.toggles.last()) { by ->
                Store.update { c -> c.copy(toggles = c.toggles.moved(t, by)) }
            } else ToggleRow(t) { editing = t }
        }
        if (shown.isEmpty() && query.isNotBlank()) Text("No toggles match.", style = MaterialTheme.typography.bodySmall)

        Box {
            Button({ addMenu = true }, Modifier.fillMaxWidth()) { Text("New toggle") }
            if (addMenu) androidx.compose.ui.window.Dialog({ addMenu = false }) {
                androidx.compose.material3.Surface(
                    Modifier.fillMaxWidth().heightIn(max = 600.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                        Text("New toggle", Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleLarge)
                        @Composable
                        fun item(icon: Int, label: String, onClick: () -> Unit) = DropdownMenuItem(
                            { Text(label) }, onClick,
                            leadingIcon = { M3Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        )
                        item(com.pluskey.R.drawable.ic_terminal, "Blank: my own command") {
                            addMenu = false
                            editing = Toggle(title = "", onCmd = "")
                        }
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text("Ready-made", Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Toggles.presets.forEach { p ->
                            item(p.icon.res, p.title) { addMenu = false; editing = p.copy(id = java.util.UUID.randomUUID().toString()) }
                        }
                    }
                }
            }
        }
        FindSettingButton()
    }

    editing?.let { t ->
        ToggleEditor(t, isNew = cfg.toggles.none { it.id == t.id }, onDismiss = { editing = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToggleRow(t: Toggle, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val states by Toggles.on.collectAsState()
    val outputs by Toggles.output.collectAsState()
    val values by Toggles.value.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val result = outputs[t.id]

    Card(
        Modifier.fillMaxWidth().anchor("toggle:${t.id}").clickable(onClick = onEdit),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                M3Icon(painterResource(t.iconFor(states[t.id] == true).res), null, Modifier.size(22.dp),
                    tint = if (t.isCycle || t.oneShot || states[t.id] == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    if (t.tileSlot >= 0) Text("In Quick Settings", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (t.isCycle) {
                    Text(values[t.id]?.let { t.labelFor(it) } ?: "?", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                } else if (t.oneShot) {
                    FilledTonalButton({ busy = true; scope.launch { Toggles.set(ctx, t, true); busy = false } }, enabled = !busy) {
                        Text(if (busy) "…" else "Run")
                    }
                } else {
                    Switch(states[t.id] == true, { v -> busy = true; scope.launch { Toggles.set(ctx, t, v); busy = false } }, enabled = !busy)
                }
            }
            if (t.isCycle) {
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    t.values.forEach { v ->
                        FilterChip(values[t.id] == v, {
                            if (!busy) { busy = true; scope.launch { Toggles.setValue(ctx, t, v); busy = false } }
                        }, { Text(t.labelFor(v)) })
                    }
                }
            }
            if (result != null && (!result.ok || (t.oneShot && result.output.isNotEmpty()))) {
                Text(
                    (if (result.ok) "" else "Failed: ") + result.output.ifEmpty { "(no output)" },
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (result.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    maxLines = 4, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToggleEditor(initial: Toggle, isNew: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf(initial.title) }
    var onCmd by remember { mutableStateOf(initial.onCmd) }
    var offCmd by remember { mutableStateOf(initial.offCmd) }
    var statusCmd by remember { mutableStateOf(initial.statusCmd) }
    var onMatch by remember { mutableStateOf(initial.onMatch) }
    var icon by remember { mutableStateOf(initial.icon) }
    var offIcon by remember { mutableStateOf(initial.offIcon) }
    var haptic by remember { mutableStateOf(initial.haptic) }
    var inQs by remember { mutableStateOf(initial.tileSlot >= 0) }
    var options by remember { mutableStateOf(initial.values.joinToString(", ")) }
    var suffix by remember { mutableStateOf(initial.suffix) }
    var statusBar by remember { mutableStateOf(initial.statusBar) }
    val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    val cycle = options.isNotBlank()
    val mono = TextStyle(fontFamily = FontFamily.Monospace)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New toggle" else "Edit toggle") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
                OutlinedTextField(options, { options = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Options (optional)") },
                    supportingText = { Text("e.g. 80, 85, 90 makes a tile that steps through them; use {value} in the command ({qvalue} adds quotes)") })
                if (cycle) OutlinedTextField(suffix, { suffix = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Unit shown after value (optional)") })
                OutlinedTextField(onCmd, { onCmd = it }, Modifier.fillMaxWidth(), label = { Text(if (cycle) "Command" else "On command") }, textStyle = mono,
                    supportingText = { Text("Shell command, or @flow Name to run a flow") })
                if (!cycle) OutlinedTextField(offCmd, { offCmd = it }, Modifier.fillMaxWidth(), label = { Text("Off command") }, textStyle = mono,
                    supportingText = { Text("Leave empty for a one-tap button instead of a switch") })
                if (cycle) {
                    OutlinedTextField(statusCmd, { statusCmd = it }, Modifier.fillMaxWidth(), label = { Text("Status command (optional)") },
                        textStyle = mono, supportingText = { Text("Prints the current value, e.g. settings get …") })
                } else if (offCmd.isNotBlank()) {
                    OutlinedTextField(statusCmd, { statusCmd = it }, Modifier.fillMaxWidth(), label = { Text("Status command (optional)") },
                        textStyle = mono, supportingText = { Text("Reads the real state, e.g. settings get global …") })
                    if (statusCmd.isNotBlank()) {
                        OutlinedTextField(onMatch, { onMatch = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = mono,
                            label = { Text("It's on when output contains") })
                    }
                }
                val isSwitch = !cycle && offCmd.isNotBlank()
                Text(if (isSwitch && offIcon != null) "Icon when on" else "Icon", style = MaterialTheme.typography.labelLarge)
                IconPicker(icon) { picked ->
                    // With "different icon when off", picking either half sets the matching pair.
                    if (isSwitch && offIcon != null) {
                        val (on, off) = TileIcon.pair(picked)
                        icon = on; offIcon = off
                    } else icon = picked
                }
                if (isSwitch) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Different icon when off", Modifier.weight(1f))
                        Switch(offIcon != null, { v ->
                            if (v) { val (on, off) = TileIcon.pair(icon); icon = on; offIcon = off } else offIcon = null
                        })
                    }
                    offIcon?.let { off ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("On", style = MaterialTheme.typography.labelLarge)
                            M3Icon(painterResource(icon.res), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text("Off", style = MaterialTheme.typography.labelLarge)
                            M3Icon(painterResource(off.res), null, Modifier.size(28.dp))
                        }
                        Text("Matched automatically: the off icon is the same picture, crossed out or quieter.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (cycle) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show value in status bar", Modifier.weight(1f))
                    Switch(statusBar, { v ->
                        statusBar = v
                        if (v && Build.VERSION.SDK_INT >= 33) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show in Quick Settings", Modifier.weight(1f))
                    Switch(inQs, { inQs = it })
                }
                if (inQs) HapticChooser("Vibration when tapped", haptic) { haptic = it }
            }
        },
        confirmButton = {
            TextButton({
                val slot = when {
                    !inQs -> -1
                    initial.tileSlot >= 0 -> initial.tileSlot
                    else -> Toggles.freeSlot()
                }
                if (inQs && slot < 0) {
                    Toast.makeText(ctx, "All ${Toggles.TILE_SLOTS} tile slots are in use", Toast.LENGTH_SHORT).show()
                }
                val vals = options.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val t = (if (vals.isNotEmpty()) initial.copy(
                    title = title.trim(), onCmd = onCmd.trim(), offCmd = "", statusCmd = statusCmd.trim(), onMatch = "",
                    icon = icon, tileSlot = slot, values = vals, suffix = suffix.trim(), statusBar = statusBar, offIcon = null,
                    // Names belong to the options they were given for.
                    names = if (vals == initial.values) initial.names else emptyList(),
                ) else initial.copy(
                    title = title.trim(), onCmd = onCmd.trim(), offCmd = offCmd.trim(),
                    statusCmd = if (offCmd.isBlank()) "" else statusCmd.trim(),
                    onMatch = if (offCmd.isBlank() || statusCmd.isBlank()) "" else onMatch.trim(),
                    icon = icon, tileSlot = slot, values = emptyList(), suffix = "", names = emptyList(),
                    offIcon = if (offCmd.isBlank()) null else offIcon,
                )).copy(haptic = haptic)
                Store.update { c ->
                    c.copy(toggles = if (c.toggles.any { it.id == t.id }) c.toggles.map { if (it.id == t.id) t else it } else c.toggles + t)
                }
                Toggles.syncTiles(ctx)
                Toggles.updateTile(ctx, t)
                com.pluskey.toggles.StatusIcon.update(ctx, t)
                if (slot >= 0 && initial.tileSlot < 0) offerTile(ctx, t)
                onDismiss()
            }, enabled = title.isNotBlank() && onCmd.isNotBlank()) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton({
                    Store.update { c ->
                        com.pluskey.toggles.StatusIcon.update(ctx, initial.copy(statusBar = false))
                        c.copy(
                            toggles = c.toggles.filterNot { it.id == initial.id },
                            bindings = c.bindings.filterNot { it.action.type == com.pluskey.model.ActionType.TOGGLE && it.action.pkg == initial.id },
                        )
                    }
                    Toggles.syncTiles(ctx)
                    onDismiss()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Android 13+: system prompt to drop the tile straight into Quick Settings. */
private fun offerTile(ctx: Context, t: Toggle) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    runCatching {
        ctx.getSystemService(StatusBarManager::class.java).requestAddTileService(
            Toggles.tileComponent(ctx, t.tileSlot), t.title,
            Icon.createWithResource(ctx, Toggles.iconFor(t)), ctx.mainExecutor,
        ) { }
    }
}

/** Grid of icons with names under the selected one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconPicker(selected: TileIcon, onPick: (TileIcon) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TileIcon.entries.filterNot { it.hidden }.forEach { i ->
                FilterChip(selected == i, { onPick(i) }, {
                    M3Icon(painterResource(i.res), i.label, Modifier.size(18.dp))
                })
            }
        }
        Text("Selected: " + selected.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Moves [item] up (-1) or down (+1) in the list. */
fun <T> List<T>.moved(item: T, by: Int): List<T> {
    val i = indexOf(item); val j = i + by
    if (i < 0 || j !in indices) return this
    return toMutableList().also { val x = it.removeAt(i); it.add(j, x) }
}

@Composable
fun ReorderRow(title: String, first: Boolean, last: Boolean, onMove: (Int) -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            TextButton({ onMove(-1) }, enabled = !first) { Text("▲") }
            TextButton({ onMove(1) }, enabled = !last) { Text("▼") }
        }
    }
}

/** "Default" or one of the vibration styles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HapticChooser(label: String, value: com.pluskey.model.HapticStyle?, onChange: (com.pluskey.model.HapticStyle?) -> Unit) {
    val ctx = LocalContext.current
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(value == null, { onChange(null) }, { Text("Default") })
            com.pluskey.model.HapticStyle.entries.forEach { h ->
                FilterChip(value == h, { onChange(h); com.pluskey.service.Haptics.play(ctx, h) }, { Text(h.label) })
            }
        }
    }
}
