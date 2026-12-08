package com.pluskey.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pluskey.flow.BlockDef
import com.pluskey.flow.Blocks
import com.pluskey.flow.Cat
import com.pluskey.flow.FlowEngine
import com.pluskey.flow.Holds
import com.pluskey.flow.Kind
import com.pluskey.flow.PT
import com.pluskey.model.Action
import com.pluskey.model.Block
import com.pluskey.model.Concurrency
import com.pluskey.model.Flow
import com.pluskey.model.Slot
import com.pluskey.model.Store
import com.pluskey.model.add
import com.pluskey.model.duplicate
import com.pluskey.model.edit
import com.pluskey.model.move
import com.pluskey.model.remove
import com.pluskey.model.replace
import kotlinx.coroutines.launch

/** Where a new block goes. */
private data class Target(val parent: String?, val slot: Slot, val kind: Kind)

/** Full-screen editor: When (triggers) · Only if (conditions) · Do (blocks). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowEditor(initial: Flow, isNew: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var flow by remember { mutableStateOf(initial) }
    var picking by remember { mutableStateOf<Target?>(null) }
    var editing by remember { mutableStateOf<Block?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    var inQs by remember { mutableStateOf(initial.tileSlot >= 0) }

    fun save() {
        val slot = when {
            !inQs -> -1
            initial.tileSlot >= 0 -> initial.tileSlot
            else -> com.pluskey.toggles.Toggles.freeSlot()
        }
        if (inQs && slot < 0) android.widget.Toast.makeText(ctx, "All Quick Settings slots are in use", android.widget.Toast.LENGTH_SHORT).show()
        val f = flow.copy(name = flow.name.trim().ifEmpty { "Flow" }, folder = flow.folder.trim(), tileSlot = slot)
        flow = f
        Store.update { c -> c.copy(flows = if (c.flows.any { it.id == f.id }) c.flows.map { if (it.id == f.id) f else it } else c.flows + f) }
        com.pluskey.toggles.Toggles.syncTiles(ctx)
        com.pluskey.toggles.Toggles.updateSlot(ctx, slot)
        if (slot >= 0 && initial.tileSlot < 0) offerFlowTile(ctx, f)
    }

    val actions = BlockActions(
        edit = { editing = it },
        update = { b -> flow = flow.edit { it.replace(b.id) { b } } },
        remove = { id -> flow = flow.edit { it.remove(id) } },
        duplicate = { id -> flow = flow.edit { it.duplicate(id) } },
        move = { id, by -> flow = flow.edit { it.move(id, by) } },
        add = { parent, slot, kind -> picking = Target(parent, slot, kind) },
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().glassBackdrop(), color = Color.Transparent) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onDismiss) { Text("Cancel") }
                    Spacer(Modifier.weight(1f))
                    TextButton({ save(); FlowEngine.startById(flow.id) }) { Text("Save & run") }
                    Button({ save(); onDismiss() }) { Text("Save") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(flow.name, { flow = flow.copy(name = it) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Flow name") }, textStyle = MaterialTheme.typography.titleMedium)

                    Heading("When", "Any of these starts the flow. Leave empty to run it only by hand, from the Plus Key, or with @flow ${flow.name.trim()}.")
                    BlockList(flow.triggers, null, Slot.TRIGGERS, Kind.TRIGGER, actions, addLabel = "Add trigger")

                    Heading("Only if", "Optional. Every check must pass, or the flow doesn't run.")
                    BlockList(flow.conditions, null, Slot.CONDITIONS, Kind.CONDITION, actions, addLabel = "Add check")

                    Heading("Do", "Runs from top to bottom.")
                    BlockList(flow.steps, null, Slot.STEPS, Kind.ACTION, actions, addLabel = "Add block")

                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Text("If it's started again while running", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Concurrency.entries.forEach { c ->
                            FilterChip(flow.concurrency == c, { flow = flow.copy(concurrency = c) }, { Text(c.label) })
                        }
                    }
                    SwitchRow("Enabled (triggers can start it)", flow.enabled) { flow = flow.copy(enabled = it) }
                    val folders = Store.current.flows.map { it.folder }.filter { it.isNotBlank() }.distinct()
                    OutlinedTextField(flow.folder, { flow = flow.copy(folder = it) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Folder (optional)") }, supportingText = { Text("Groups flows on the Flows page") })
                    if (folders.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        folders.forEach { fo -> FilterChip(flow.folder.trim() == fo, { flow = flow.copy(folder = fo) }, { Text(fo) }) }
                    }
                    HapticChooser("Vibration when it starts on its own", flow.haptic) { flow = flow.copy(haptic = it) }
                    SwitchRow("Show in Quick Settings", inQs) { inQs = it }
                    OutlinedButton({ save(); pinShortcut(ctx, flow) }, Modifier.fillMaxWidth()) { Text("Add to home screen") }
                    RecentRuns(flow.id)
                    Text(
                        "Variables: type {name} in any text. Built in: {battery} {charging} {time} {date} {weekday} {app} {volume} {output} {trigger}. " +
                            "Triggers add their own, e.g. {notif_title} or {state}.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!isNew) TextButton({ confirmDelete = true }) { Text("Delete flow", color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }

        picking?.let { t ->
            BlockPicker(t.kind, onDismiss = { picking = null }) { def ->
                picking = null
                val b = Block(type = def.id)
                flow = flow.add(t.parent, t.slot, b)
                def.permission?.let { p -> if (ctx.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) permission.launch(p) }
                if (def.params.isNotEmpty()) editing = b
            }
        }

        editing?.let { b ->
            BlockEditor(b, flow, onDismiss = { editing = null }) { nb ->
                flow = flow.edit { it.replace(nb.id) { nb } }
                editing = null
            }
        }

        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${flow.name}?") },
            confirmButton = {
                TextButton({
                    FlowEngine.stop(flow.id)
                    Store.update { c ->
                        c.copy(
                            flows = c.flows.filterNot { it.id == flow.id },
                            bindings = c.bindings.filterNot { it.action.type == com.pluskey.model.ActionType.RUN_FLOW && it.action.pkg == flow.id },
                        )
                    }
                    confirmDelete = false
                    onDismiss()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Heading(title: String, sub: String) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private class BlockActions(
    val edit: (Block) -> Unit,
    val update: (Block) -> Unit,
    val remove: (String) -> Unit,
    val duplicate: (String) -> Unit,
    val move: (String, Int) -> Unit,
    val add: (String?, Slot, Kind) -> Unit,
)

@Composable
private fun BlockList(list: List<Block>, parent: String?, slot: Slot, kind: Kind, a: BlockActions, addLabel: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEachIndexed { i, b -> BlockCard(b, first = i == 0, last = i == list.lastIndex, a) }
        TextButton({ a.add(parent, slot, kind) }) { Text("+ $addLabel") }
    }
}

@Composable
private fun BlockCard(b: Block, first: Boolean, last: Boolean, a: BlockActions) {
    val ctx = LocalContext.current
    val def = Blocks[b.type]
    val color = def?.let { Color(it.cat.color) } ?: MaterialTheme.colorScheme.error
    var menu by remember { mutableStateOf(false) }
    val alpha = if (b.on) 1f else 0.45f

    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(color.copy(alpha = alpha)))
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.fillMaxWidth().clickable { if (def != null) a.edit(b) }.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(def?.cat?.icon ?: com.pluskey.R.drawable.ic_t_bug), null, Modifier.size(20.dp), tint = color.copy(alpha = alpha))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val not = def?.kind == Kind.CONDITION && b.p["not"] == "1"
                    Text((if (not) "NOT " else "") + (def?.label ?: "Unknown block (${b.type})") + (if (b.on) "" else " (off)"),
                        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
                    val sum = def?.let { summary(ctx, b, it) }.orEmpty()
                    if (sum.isNotEmpty()) Text(sum, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    TextButton({ menu = true }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                    DropdownMenu(menu, { menu = false }) {
                        if (def != null) DropdownMenuItem({ Text("Edit") }, { menu = false; a.edit(b) })
                        if (!first) DropdownMenuItem({ Text("Move up") }, { menu = false; a.move(b.id, -1) })
                        if (!last) DropdownMenuItem({ Text("Move down") }, { menu = false; a.move(b.id, 1) })
                        DropdownMenuItem({ Text("Duplicate") }, { menu = false; a.duplicate(b.id) })
                        DropdownMenuItem({ Text(if (b.on) "Turn off (skip it)" else "Turn on") }, { menu = false; a.update(b.copy(on = !b.on)) })
                        DropdownMenuItem({ Text("Delete", color = MaterialTheme.colorScheme.error) }, { menu = false; a.remove(b.id) })
                    }
                }
            }
            if (def != null && def.holds != Holds.NONE) {
                Column(Modifier.padding(start = 12.dp, end = 10.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    when (def.holds) {
                        Holds.IF -> {
                            Sub("If")
                            BlockList(b.cond, b.id, Slot.COND, Kind.CONDITION, a, "Add check")
                            Sub("Then")
                            BlockList(b.then, b.id, Slot.THEN, Kind.ACTION, a, "Add block")
                            Sub("Else")
                            BlockList(b.otherwise, b.id, Slot.ELSE, Kind.ACTION, a, "Add block")
                        }
                        Holds.WAIT -> {
                            Sub("Until")
                            BlockList(b.cond, b.id, Slot.COND, Kind.CONDITION, a, "Add check")
                        }
                        Holds.WHILE -> {
                            Sub("While")
                            BlockList(b.cond, b.id, Slot.COND, Kind.CONDITION, a, "Add check")
                            Sub("Do")
                            BlockList(b.then, b.id, Slot.THEN, Kind.ACTION, a, "Add block")
                        }
                        Holds.LOOP -> {
                            Sub("Do")
                            BlockList(b.then, b.id, Slot.THEN, Kind.ACTION, a, "Add block")
                        }
                        Holds.BRANCHES -> {
                            Sub("Branch A")
                            BlockList(b.then, b.id, Slot.THEN, Kind.ACTION, a, "Add block")
                            Sub("Branch B")
                            BlockList(b.otherwise, b.id, Slot.ELSE, Kind.ACTION, a, "Add block")
                        }
                        Holds.ASK -> {
                            Sub("If “" + (b.p["yes"] ?: "Yes") + "”")
                            BlockList(b.then, b.id, Slot.THEN, Kind.ACTION, a, "Add block")
                            Sub("If “" + (b.p["no"] ?: "No") + "”")
                            BlockList(b.otherwise, b.id, Slot.ELSE, Kind.ACTION, a, "Add block")
                        }
                        Holds.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun Sub(text: String) =
    Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---------- block summary ----------

private val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private fun days(v: String) = when (v) {
    "1234567", "" -> "every day"
    "12345" -> "weekdays"
    "67" -> "weekends"
    else -> v.mapNotNull { it.digitToIntOrNull()?.let { d -> dayNames.getOrNull(d - 1) } }.joinToString(" ")
}

fun summary(ctx: Context, b: Block, def: BlockDef): String = def.params.mapNotNull { p ->
    val v = b.p[p.key] ?: p.def
    when (p.type) {
        PT.BOOL -> if (v == "1") p.label.lowercase() else null
        PT.CHOICE -> p.options.firstOrNull { it.first == v }?.second
        PT.APP -> if (v.isEmpty()) (if (p.label.contains("optional") || p.label.contains("empty")) "any app" else "pick an app") else Apps.label(ctx, v)
        PT.TOGGLE -> Store.current.toggles.firstOrNull { it.id == v }?.title ?: "pick a toggle"
        PT.FLOW -> Store.current.flows.firstOrNull { it.id == v }?.name ?: "pick a flow"
        PT.DAYS -> days(v)
        PT.ACTION -> Blocks.decodeAction(v)?.let { describe(ctx, it) } ?: "pick an action"
        else -> v.takeIf { it.isNotBlank() }?.let { if (p.type == PT.NUMBER) "${p.label.substringBefore(" (")}: $it" else it.lines().first() }
    }
}.joinToString(" · ")

// ---------- picker ----------

@Composable
private fun BlockPicker(kind: Kind, onDismiss: () -> Unit, onPick: (BlockDef) -> Unit) {
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Cat?>(null) }
    val defs = Blocks.all.filter { it.kind == kind }
    val title = when (kind) { Kind.TRIGGER -> "Add trigger"; Kind.CONDITION -> "Add check"; Kind.ACTION -> "Add block" }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f).heightIn(max = 680.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    TextButton(onDismiss) { Text("Close") }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search") })
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (query.isNotBlank()) {
                        val q = query.trim().lowercase()
                        val hits = defs.filter { it.label.lowercase().contains(q) || it.desc.lowercase().contains(q) || it.cat.label.lowercase().contains(q) }
                        if (hits.isEmpty()) Text("Nothing matches.", Modifier.padding(8.dp))
                        hits.forEach { PickRow(it, showCat = true) { onPick(it) } }
                    } else {
                        Cat.entries.forEach { c ->
                            val inCat = defs.filter { it.cat == c }
                            if (inCat.isEmpty()) return@forEach
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { open = if (open == c) null else c }
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(painterResource(c.icon), null, Modifier.size(20.dp), tint = Color(c.color))
                                Spacer(Modifier.width(12.dp))
                                Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text("${inCat.size}  " + if (open == c) "▴" else "▾", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (open == c) Column(Modifier.padding(start = 20.dp)) { inCat.forEach { d -> PickRow(d, showCat = false) { onPick(d) } } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(d: BlockDef, showCat: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(d.cat.color)))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(d.label, style = MaterialTheme.typography.bodyLarge)
            val sub = listOfNotNull(d.cat.label.takeIf { showCat }, d.desc.takeIf { it.isNotEmpty() }).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------- block settings ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockEditor(initial: Block, flow: Flow, onDismiss: () -> Unit, onSave: (Block) -> Unit) {
    val ctx = LocalContext.current
    val def = Blocks[initial.type] ?: return
    var b by remember { mutableStateOf(initial) }
    var pickApp by remember { mutableStateOf<String?>(null) }
    var pickTime by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun v(key: String) = b.p[key] ?: Blocks.param(b.type, key)?.def ?: ""
    val mono = TextStyle(fontFamily = FontFamily.Monospace)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(def.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(def.cat.label + if (def.desc.isNotEmpty()) " · " + def.desc else "",
                    style = MaterialTheme.typography.bodySmall, color = Color(def.cat.color))
                def.params.forEach { p ->
                    when (p.type) {
                        PT.TEXT, PT.CODE, PT.NUMBER -> OutlinedTextField(
                            v(p.key), { b = b.with(p.key, it) }, Modifier.fillMaxWidth(),
                            label = { Text(p.label) },
                            singleLine = p.type == PT.NUMBER,
                            minLines = if (p.type == PT.CODE) 2 else 1,
                            textStyle = if (p.type == PT.CODE) mono else LocalTextStyleDefault(),
                            keyboardOptions = if (p.type == PT.NUMBER) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
                            supportingText = if (p.hint.isNotEmpty()) ({ Text(p.hint) }) else null,
                        )
                        PT.BOOL -> SwitchRow(p.label, v(p.key) == "1") { b = b.with(p.key, if (it) "1" else "0") }
                        PT.CHOICE -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                p.options.forEach { (k, label) -> FilterChip(v(p.key) == k, { b = b.with(p.key, k) }, { Text(label) }) }
                            }
                        }
                        PT.APP -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            OutlinedButton({ pickApp = p.key }, Modifier.fillMaxWidth()) {
                                Text(v(p.key).let { if (it.isEmpty()) "Any app" else Apps.label(ctx, it) })
                            }
                        }
                        PT.TOGGLE -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            val toggles = Store.current.toggles
                            if (toggles.isEmpty()) Text("Make a toggle on the Toggles page first.", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                toggles.forEach { t -> FilterChip(v(p.key) == t.id, { b = b.with(p.key, t.id) }, { Text(t.title) }) }
                            }
                        }
                        PT.FLOW -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            val flows = Store.current.flows.filter { it.id != flow.id }
                            if (flows.isEmpty()) Text("No other flows yet.", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                flows.forEach { f -> FilterChip(v(p.key) == f.id, { b = b.with(p.key, f.id) }, { Text(f.name) }) }
                            }
                        }
                        PT.TIME -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            OutlinedButton({ pickTime = p.key }, Modifier.fillMaxWidth()) { Text(v(p.key).ifEmpty { "Pick a time" }) }
                        }
                        PT.DAYS -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                dayNames.forEachIndexed { i, name ->
                                    val d = "${i + 1}"
                                    val cur = v(p.key)
                                    FilterChip(cur.contains(d), {
                                        val next = if (cur.contains(d)) cur.replace(d, "") else (cur + d).toList().sorted().joinToString("")
                                        b = b.with(p.key, next)
                                    }, { Text(name) })
                                }
                            }
                        }
                        PT.ACTION -> Column {
                            Text(p.label, style = MaterialTheme.typography.labelLarge)
                            ActionChooser(Blocks.decodeAction(v(p.key)) ?: Action(), Modifier.fillMaxWidth()) { b = b.with(p.key, Blocks.encodeAction(it)) }
                        }
                    }
                }
                if (def.kind == Kind.CONDITION) SwitchRow("Reverse it (passes when this is NOT true)", b.p["not"] == "1") {
                    b = b.with("not", if (it) "1" else "0")
                }
                if (def.params.any { it.type == PT.TEXT || it.type == PT.CODE }) Text(
                    "Text can include {variables}, e.g. {battery} or {output}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (def.kind != Kind.TRIGGER) {
                    OutlinedButton({
                        testing = true; testResult = null
                        scope.launch { testResult = FlowEngine.testBlock(b, flow); testing = false }
                    }, Modifier.fillMaxWidth(), enabled = !testing) { Text(if (testing) "Testing…" else "Test this block") }
                    testResult?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(b) }) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )

    pickApp?.let { key ->
        AppPickerDialog("Pick an app", everywhereOption = true, onPick = { pkg ->
            b = b.with(key, pkg ?: "")
            pickApp = null
        }, onDismiss = { pickApp = null })
    }
    pickTime?.let { key -> TimeDialog(v(key), onDismiss = { pickTime = null }) { b = b.with(key, it); pickTime = null } }
}

@Composable
private fun LocalTextStyleDefault() = androidx.compose.material3.LocalTextStyle.current

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(current: String, onDismiss: () -> Unit, onSet: (String) -> Unit) {
    val parts = current.split(':')
    val state = rememberTimePickerState(parts.getOrNull(0)?.toIntOrNull() ?: 7, parts.getOrNull(1)?.toIntOrNull() ?: 0, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state) },
        confirmButton = { TextButton({ onSet("%02d:%02d".format(state.hour, state.minute)) }) { Text("Set") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RecentRuns(id: String) {
    val runs by FlowEngine.runs.collectAsState()
    val list = runs[id].orEmpty()
    if (list.isEmpty()) return
    val fmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
    Text("Recent runs", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
    list.forEach { r ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
            Text("${fmt.format(java.util.Date(r.at))} · ${r.trigger} · ${r.result}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            val detail = r.lines + r.vars.entries.take(12).map { (k, v) -> "{$k} = $v" }
            if (detail.isNotEmpty()) Text(detail.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Android 13+: offer to drop the flow's tile straight into Quick Settings. */
private fun offerFlowTile(ctx: Context, f: Flow) {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    runCatching {
        ctx.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            com.pluskey.toggles.Toggles.tileComponent(ctx, f.tileSlot), f.name,
            android.graphics.drawable.Icon.createWithResource(ctx, com.pluskey.R.drawable.ic_t_flow), ctx.mainExecutor,
        ) { }
    }
}

/** Asks the launcher to pin a shortcut that runs the flow. */
private fun pinShortcut(ctx: Context, f: Flow) {
    val sm = ctx.getSystemService(android.content.pm.ShortcutManager::class.java)
    if (!sm.isRequestPinShortcutSupported) {
        android.widget.Toast.makeText(ctx, "Your launcher doesn't support shortcuts", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val intent = android.content.Intent(ctx, RunFlowActivity::class.java)
        .setAction(android.content.Intent.ACTION_VIEW).putExtra(RunFlowActivity.EXTRA, f.id)
    val info = android.content.pm.ShortcutInfo.Builder(ctx, "flow_" + f.id)
        .setShortLabel(f.name.take(24)).setLongLabel(f.name)
        .setIcon(android.graphics.drawable.Icon.createWithResource(ctx, com.pluskey.R.mipmap.ic_launcher))
        .setIntent(intent).build()
    runCatching { sm.requestPinShortcut(info, null) }
}
