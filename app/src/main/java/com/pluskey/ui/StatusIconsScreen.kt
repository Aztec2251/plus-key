package com.pluskey.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.IconRule
import com.pluskey.model.LinkState
import com.pluskey.model.StatusIconsCfg
import com.pluskey.model.Store
import com.pluskey.toggles.StatusBarIcons
import kotlinx.coroutines.launch

private fun saveIcons(f: (StatusIconsCfg) -> StatusIconsCfg) = Store.update { it.copy(statusIcons = f(it.statusIcons)) }

private fun linkText(l: StatusBarIcons.Link, what: String) = when (l) {
    StatusBarIcons.Link.CONNECTED -> "$what connected"
    StatusBarIcons.Link.ON -> "$what on"
    StatusBarIcons.Link.OFF -> "$what off"
}

@Composable
private fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatusIconsScreen() {
    val cfg by Store.config.collectAsState()
    val c = cfg.statusIcons
    val now by StatusBarIcons.now.collectAsState()
    val scope = rememberCoroutineScope()
    val usesBt = c.rules.any { it.bt != LinkState.ANY }
    var btOk by remember { mutableStateOf(StatusBarIcons.btAllowed()) }
    val askBt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        btOk = ok
        StatusBarIcons.refresh()
    }
    LaunchedEffect(Unit) { StatusBarIcons.refresh() }
    val slots = StatusBarIcons.SLOTS + c.extraSlots.filter { s -> StatusBarIcons.SLOTS.none { it.first == s } }.map { it to it }

    IconSection(R.drawable.ic_t_wifi, "Status bar icons") {
        SwitchRow("Turn on", c.enabled) { v -> saveIcons { it.copy(enabled = v) } }
        Hint("Pick which icons show in the status bar for each Wi-Fi and Bluetooth situation. The first situation that " +
            "matches is used. It follows the actual state (rechecked a moment after every change), so switching between " +
            "Wi-Fi and mobile data always ends on the right icons. Turning this off puts every icon it hid back.")
        now?.let { n ->
            Text("Now: ${linkText(n.wifi, "Wi-Fi")} · ${linkText(n.bt, "Bluetooth")}", fontWeight = FontWeight.SemiBold)
            if (n.rule != null) Hint("Using \"${n.rule}\" — hiding " +
                (if (n.hidden.isEmpty()) "nothing" else n.hidden.joinToString { h -> slots.firstOrNull { it.first == h }?.second ?: h }))
            n.error?.let { Hint(it, MaterialTheme.colorScheme.error) }
        }
        Hint("Wi-Fi counts as connected when the phone is actually using it. Joined but with no internet (so it's on mobile data) counts as on.")
        if (usesBt && !btOk) {
            Hint("To tell whether a Bluetooth device is connected, PlusKey needs Bluetooth access.", MaterialTheme.colorScheme.error)
            FilledTonalButton({ askBt.launch(android.Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Allow Bluetooth access") }
        }
    }

    c.rules.forEachIndexed { i, rule ->
        RuleCard(rule, i, c.rules.size, slots,
            onChange = { r -> saveIcons { s -> s.copy(rules = s.rules.map { if (it.id == r.id) r else it }) } },
            onMove = { d -> saveIcons { s ->
                val l = s.rules.toMutableList(); val j = (i + d).coerceIn(0, l.lastIndex); l.add(j, l.removeAt(i)); s.copy(rules = l)
            } },
            onDelete = { saveIcons { s -> s.copy(rules = s.rules.filterNot { it.id == rule.id }) } })
    }
    OutlinedButton({ saveIcons { it.copy(rules = it.rules + IconRule(name = "Situation ${it.rules.size + 1}")) } }, Modifier.fillMaxWidth()) {
        Text("+ Add a situation")
    }

    IconSection(R.drawable.ic_t_settings, "Everything else") {
        Hint("When no situation matches. Tap an icon to hide or show it.")
        IconPicker(c.otherwise, slots) { h -> saveIcons { it.copy(otherwise = h) } }
    }

    IconSection(R.drawable.ic_terminal, "Icon names") {
        Hint("Icons are hidden by their name in SystemUI. ColorOS may use its own names for some, or ignore hiding some icons. " +
            "If an icon doesn't hide, read this phone's names and use those.")
        var reading by remember { mutableStateOf(false) }
        var msg by remember { mutableStateOf<String?>(null) }
        FilledTonalButton({
            reading = true
            scope.launch {
                val found = StatusBarIcons.phoneSlots()
                reading = false
                if (found == null) { msg = "Couldn't read them: Shizuku isn't connected."; return@launch }
                val new = found.filter { f -> StatusBarIcons.SLOTS.none { it.first == f } && f !in c.extraSlots }
                if (found.isEmpty()) msg = "This phone didn't list its icon names. You can still add a name by hand below."
                else {
                    msg = "Found ${found.size}: ${found.joinToString()}." + if (new.isEmpty()) "" else " Added ${new.size} new to the pickers."
                    saveIcons { it.copy(extraSlots = it.extraSlots + new) }
                }
            }
        }, enabled = !reading) { Text(if (reading) "Reading…" else "Read this phone's icon names") }
        msg?.let { Hint(it) }
        var name by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Add a name by hand") }, singleLine = true)
            TextButton({
                val n = name.trim()
                if (n.isNotEmpty() && n !in c.extraSlots) saveIcons { it.copy(extraSlots = it.extraSlots + n) }
                name = ""
            }) { Text("Add") }
        }
        if (c.extraSlots.isNotEmpty()) TextButton({ saveIcons { it.copy(extraSlots = emptyList()) } }) { Text("Clear added names") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleCard(
    rule: IconRule, index: Int, count: Int, slots: List<Pair<String, String>>,
    onChange: (IconRule) -> Unit, onMove: (Int) -> Unit, onDelete: () -> Unit,
) {
    IconSection(R.drawable.ic_t_flow, rule.name.ifBlank { "Situation ${index + 1}" }) {
        androidx.compose.material3.OutlinedTextField(rule.name, { onChange(rule.copy(name = it)) }, Modifier.fillMaxWidth(),
            label = { Text("Name") }, singleLine = true)
        Text("Wi-Fi", style = MaterialTheme.typography.labelLarge)
        StateChips(rule.wifi) { onChange(rule.copy(wifi = it)) }
        Text("Bluetooth", style = MaterialTheme.typography.labelLarge)
        StateChips(rule.bt) { onChange(rule.copy(bt = it)) }
        Text("Icons", style = MaterialTheme.typography.labelLarge)
        IconPicker(rule.hide, slots) { onChange(rule.copy(hide = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton({ onMove(-1) }, enabled = index > 0) { Text("Move up") }
            TextButton({ onMove(1) }, enabled = index < count - 1) { Text("Move down") }
            Spacer(Modifier.weight(1f))
            TextButton(onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateChips(value: LinkState, onPick: (LinkState) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LinkState.entries.forEach { s -> FilterChip(value == s, { onPick(s) }, { Text(s.label) }) }
    }
}

/** Lit chip = icon shows; dim chip = hidden. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconPicker(hidden: List<String>, slots: List<Pair<String, String>>, onChange: (List<String>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Hint(if (hidden.isEmpty()) "Showing every icon." else "Hiding ${hidden.size}. Highlighted icons show.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            slots.forEach { (slot, label) ->
                val shown = slot !in hidden
                FilterChip(shown, { onChange(if (shown) hidden + slot else hidden - slot) }, { Text(label) })
            }
        }
    }
}
