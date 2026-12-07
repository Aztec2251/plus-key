package com.pluskey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.flow.Blocks
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Block
import com.pluskey.model.Flow
import com.pluskey.model.Store
import com.pluskey.model.allBlocks

@Composable
fun FlowsScreen() {
    val cfg by Store.config.collectAsState()
    val running by FlowEngine.running.collectAsState()
    var editing by remember { mutableStateOf<Flow?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var reorder by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(setOf<String>()) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Automations built from blocks: when something happens, check conditions, then do things. Tap one to edit it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (cfg.flows.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No flows yet", fontWeight = FontWeight.SemiBold)
                    Text("Start from a template below, or a blank flow. Flows can also be run from the Plus Key (Run a flow) " +
                        "or from a toggle with the command @flow Name.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (cfg.flows.size > 4 || reorder) Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Search flows") })
            TextButton({ reorder = !reorder; query = "" }) { Text(if (reorder) "Done" else "Reorder") }
        }

        val shown = cfg.flows.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || it.folder.contains(query.trim(), ignoreCase = true) }
        // Flows without a folder first, then one collapsible group per folder.
        shown.groupBy { it.folder.trim() }.toSortedMap().forEach { (folder, list) ->
            if (folder.isNotEmpty()) Row(
                Modifier.fillMaxWidth().clickable { closed = if (folder in closed) closed - folder else closed + folder }.padding(top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(folder, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary)
                Text("${list.size}  " + if (folder in closed) "▾" else "▴", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (folder !in closed || query.isNotBlank()) list.forEach { f ->
                if (reorder) ReorderRow(f.name, first = f == cfg.flows.first(), last = f == cfg.flows.last()) { by ->
                    Store.update { c -> c.copy(flows = c.flows.moved(f, by)) }
                } else FlowCard(f, f.id in running) { editing = f }
            }
        }
        if (shown.isEmpty() && query.isNotBlank()) Text("No flows match.", style = MaterialTheme.typography.bodySmall)

        Box {
            Button({ addMenu = true }, Modifier.fillMaxWidth()) { Text("New flow") }
            DropdownMenu(addMenu, { addMenu = false }) {
                DropdownMenuItem({ Text("Blank flow") }, { addMenu = false; editing = Flow(name = "New flow") })
                HorizontalDivider()
                FlowTemplates.all.forEach { (name, make) ->
                    DropdownMenuItem({ Text(name) }, { addMenu = false; editing = make() })
                }
            }
        }

        ActivityLog()
    }

    editing?.let { f -> FlowEditor(f, isNew = cfg.flows.none { it.id == f.id }, onDismiss = { editing = null }) }
}

@Composable
private fun FlowCard(f: Flow, isRunning: Boolean, onEdit: () -> Unit) {
    val first = f.triggers.firstOrNull()?.let { Blocks[it.type] }
    val color = first?.cat?.color?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onEdit),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(first?.cat?.icon ?: R.drawable.ic_t_flow), null, Modifier.size(22.dp),
                tint = if (f.enabled) color else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(
                    (if (f.triggers.isEmpty()) "Runs by hand" else "When " + f.triggers.joinToString(" or ") { Blocks[it.type]?.label?.lowercase() ?: it.type }) +
                        " · ${f.steps.allBlocks().count()} blocks",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton({ if (isRunning) FlowEngine.stop(f.id) else FlowEngine.start(f, mapOf("trigger" to "Run"), manual = true) }) {
                Text(if (isRunning) "Stop" else "Run")
            }
            Spacer(Modifier.width(6.dp))
            Switch(f.enabled, { v -> Store.update { c -> c.copy(flows = c.flows.map { if (it.id == f.id) it.copy(enabled = v) else it }) } })
        }
    }
}

@Composable
private fun ActivityLog() {
    val log by FlowEngine.log.collectAsState()
    var open by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Activity", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (open && log.isNotEmpty()) TextButton({ FlowEngine.clearLog() }) { Text("Clear") }
                TextButton({ open = !open }) { Text(if (open) "Hide" else "Show") }
            }
            if (open) Text(
                if (log.isEmpty()) "Nothing has run yet." else log.take(40).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else Text(log.firstOrNull() ?: "Nothing has run yet.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Ready-made flows that show how the pieces fit together. */
object FlowTemplates {
    private fun b(type: String, vararg p: Pair<String, String>, cond: List<Block> = emptyList(), then: List<Block> = emptyList(),
                  otherwise: List<Block> = emptyList()) = Block(type = type, p = p.toMap(), cond = cond, then = then, otherwise = otherwise)

    val all: List<Pair<String, () -> Flow>> = listOf(
        "Bedtime: quiet at 11 pm" to {
            Flow(name = "Bedtime", triggers = listOf(b("t_time", "time" to "23:00", "days" to "1234567")), steps = listOf(
                b("a_dnd", "state" to "on"), b("a_brightness", "mode" to "level", "level" to "10"), b("a_dark", "state" to "on"),
            ))
        },
        "Headphones in: play music" to {
            Flow(name = "Headphones music", triggers = listOf(b("t_headphones", "state" to "connected")), steps = listOf(
                b("f_wait", "sec" to "1"),
                b("f_if", cond = listOf(b("c_music", "not" to "1")), then = listOf(b("a_smart_media"))),
            ))
        },
        "Face down: silence" to {
            Flow(name = "Face down", triggers = listOf(b("t_flip", "state" to "down"), b("t_flip", "state" to "up")), steps = listOf(
                b("f_if", cond = listOf(b("c_var", "a" to "{state}", "op" to "eq", "b" to "down")),
                    then = listOf(b("a_ringer", "state" to "vibrate"), b("a_vibrate", "style" to "DOUBLE", "strength" to "60")),
                    otherwise = listOf(b("a_ringer", "state" to "normal"))),
            ))
        },
        "Low battery: saver on" to {
            Flow(name = "Low battery", triggers = listOf(b("t_battery", "dir" to "below", "level" to "20")),
                conditions = listOf(b("c_charging", "not" to "1")), steps = listOf(
                    b("a_saver", "state" to "on"),
                    b("a_notify", "title" to "Battery at {battery}%", "text" to "Battery saver is on.", "silent" to "1"),
                ))
        },
        "Smart charge limit" to {
            Flow(name = "Smart charge limit", folder = "Battery",
                triggers = listOf(b("t_charger", "state" to "connected"), b("t_interval", "minutes" to "30")),
                conditions = listOf(b("c_charging")), steps = listOf(
                    b("f_if", cond = listOf(b("c_alarm", "hours" to "2")),
                        then = listOf(b("a_setting", "ns" to "system", "key" to "regular_charge_protection_open_power_level", "value" to "100")),
                        otherwise = listOf(b("a_setting", "ns" to "system", "key" to "regular_charge_protection_open_power_level", "value" to "80"))),
                ))
        },
        "Copy verification codes" to {
            Flow(name = "Copy codes", triggers = listOf(b("t_notification", "text" to "code")), steps = listOf(
                b("a_read_notif", "app" to "", "pattern" to "\\b(\\d{4,8})\\b"),
                b("f_if", cond = listOf(b("c_var", "a" to "{found}", "op" to "empty", "not" to "1")), then = listOf(
                    b("a_clipboard", "text" to "{found}"), b("a_toast", "text" to "Copied code {found}"),
                )),
            ))
        },
        "Now playing on headphones" to {
            Flow(name = "Now playing", triggers = listOf(b("t_media", "state" to "playing")), conditions = listOf(b("c_headphones")), steps = listOf(
                b("f_wait", "sec" to "1"), b("a_toast", "text" to "{song} · {artist}"),
            ))
        },
        "Shake: flashlight" to {
            Flow(name = "Shake for light", triggers = listOf(b("t_shake", "sensitivity" to "medium")),
                conditions = listOf(b("c_screen")), steps = listOf(b("a_torch", "state" to "flip")))
        },
    )
}
