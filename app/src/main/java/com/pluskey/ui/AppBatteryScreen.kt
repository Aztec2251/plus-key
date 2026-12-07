package com.pluskey.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.shell.AppOps
import com.pluskey.shell.AppOps.Mode
import com.pluskey.shell.AppOps.Op
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Scope(val label: String) { SELECTED("Selected"), EXCEPT("All except selected"), ALL("All apps") }
private enum class Show(val label: String) { ALL("All"), LIMITED("Limited"), FREE("No limits") }

private val iconCache = HashMap<String, ImageBitmap?>()

private suspend fun appIcon(ctx: Context, pkg: String): ImageBitmap? = iconCache[pkg] ?: withContext(Dispatchers.IO) {
    runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
}.also { iconCache[pkg] = it }

@Composable
private fun ChoiceRow(options: List<String>, selected: Int, enabled: Boolean = true, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, l ->
            FilterChip(
                i == selected, { onPick(i) },
                { Text(l, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                Modifier.weight(1f), enabled = enabled,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppBatteryScreen() {
    val ctx = LocalContext.current
    val apps by AppOps.apps.collectAsState()
    val modes by AppOps.modes.collectAsState()
    val busy by AppOps.busy.collectAsState()
    val progress by AppOps.progress.collectAsState()
    val result by AppOps.result.collectAsState()
    val error by AppOps.error.collectAsState()
    LaunchedEffect(Unit) { AppOps.load(ctx) }

    var query by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(false) }
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var scope by rememberSaveable { mutableStateOf(Scope.SELECTED) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val changes = remember { mutableStateMapOf<Op, Mode>() }
    var confirm by remember { mutableStateOf(false) }

    fun limited(pkg: String) = modes[pkg]?.values?.any { AppOps.blocked(it) } == true

    Text("Limits per app", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp))
    Text(
        "Stop apps from keeping the phone awake or working in the background. This goes through Shizuku, no root. " +
            "Blocking wakelocks can break alarms, downloads, music and messaging for that app. " +
            "Every change is read back from the system before it's shown as done.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    error?.let { Text(it, color = Color(0xFFFFB020)) }

    val all = apps
    if (all == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val universe = all.filter { (system || !it.system) && !it.protected }
    val selCount = universe.count { selected[it.pkg] == true }
    val targets = when (scope) {
        Scope.SELECTED -> universe.filter { selected[it.pkg] == true }
        Scope.EXCEPT -> universe.filter { selected[it.pkg] != true }
        Scope.ALL -> universe
    }

    // ----- bulk -----
    IconSection(com.pluskey.R.drawable.ic_t_battery, "Change many apps") {
        Text("Apply to", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Scope.entries.forEach { s ->
                FilterChip(scope == s, { scope = s }, { Text(if (s == Scope.SELECTED) "Selected ($selCount)" else s.label) })
            }
        }
        Text(
            "${targets.size} apps" + if (!system) " (system apps are left out unless Show system apps is on)" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Op.entries.forEach { op ->
            Text(op.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
            val cur = changes[op]
            ChoiceRow(listOf("Leave", "Allow", "Block", "Default"),
                when (cur) { null -> 0; Mode.ALLOW -> 1; Mode.BLOCK -> 2; Mode.DEFAULT -> 3 }, busy == null) { i ->
                if (i == 0) changes.remove(op) else changes[op] = listOf(Mode.ALLOW, Mode.BLOCK, Mode.DEFAULT)[i - 1]
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton({ Op.entries.forEach { changes[it] = Mode.BLOCK } }) { Text("Block all three") }
            TextButton({ Op.entries.forEach { changes[it] = Mode.DEFAULT } }) { Text("Reset all three") }
        }
        if (busy != null && progress > 0f) {
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ confirm = true }, Modifier.weight(1f), enabled = busy == null && changes.isNotEmpty() && targets.isNotEmpty()) {
                Text("Apply to ${targets.size} apps")
            }
            if (busy != null) OutlinedButton({ AppOps.cancel() }) { Text("Stop") }
        }
        busy?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Change ${targets.size} apps?") },
        text = {
            Text(changes.entries.sortedBy { it.key.ordinal }.joinToString("\n") { "${it.key.label}: ${it.value.label}" } +
                "\n\nPlusKey and Shizuku are never changed in bulk.")
        },
        confirmButton = { TextButton({ confirm = false; AppOps.apply(targets.map { it.pkg }, changes.toMap()) }) { Text("Apply") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )

    // ----- list -----
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search apps") }, singleLine = true)
    SwitchRow("Show system apps", system) { system = it }
    ChoiceRow(Show.entries.map { it.label }, show.ordinal) { show = Show.entries[it] }
    val shown = all.filter { a ->
        (system || !a.system) &&
            (query.isBlank() || a.label.contains(query, true) || a.pkg.contains(query, true)) &&
            when (show) { Show.ALL -> true; Show.LIMITED -> limited(a.pkg); Show.FREE -> !limited(a.pkg) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Apps: ${shown.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        TextButton({ shown.filterNot { it.protected }.forEach { selected[it.pkg] = true } }) { Text("Select shown") }
        TextButton({ selected.clear() }, enabled = selected.values.any { it }) { Text("Clear") }
    }
    Row {
        TextButton({ AppOps.refresh() }, enabled = busy == null) { Text("Read again") }
    }

    shown.forEach { a ->
        AppRow(a, modes[a.pkg].orEmpty(), selected[a.pkg] == true, open == a.pkg,
            onCheck = { selected[a.pkg] = it },
            onOpen = { open = if (open == a.pkg) null else a.pkg })
    }
}

@Composable
private fun AppRow(
    a: AppOps.App, m: Map<Op, String>, checked: Boolean, expanded: Boolean,
    onCheck: (Boolean) -> Unit, onOpen: () -> Unit,
) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(iconCache[a.pkg], a.pkg) { value = appIcon(ctx, a.pkg) }
    val limits = Op.entries.filter { AppOps.blocked(m[it]) }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (expanded) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 6.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked, onCheck, enabled = !a.protected)
                Box(Modifier.size(36.dp)) { icon?.let { Image(it, null, Modifier.size(36.dp)) } }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(a.pkg, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    when {
                        a.protected -> Text("Protected from bulk changes", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        limits.isNotEmpty() -> Text("Blocked: " + limits.joinToString(", ") { it.label.lowercase() },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (expanded) AppDetail(a)
        }
    }
}

/** One app at a time: exact modes from the system, each change read back. */
@Composable
private fun AppDetail(a: AppOps.App) {
    val scope = rememberCoroutineScope()
    var exact by remember(a.pkg) { mutableStateOf<Map<Op, String>?>(null) }
    var working by remember(a.pkg) { mutableStateOf<Op?>(null) }
    var note by remember(a.pkg) { mutableStateOf<String?>(null) }
    LaunchedEffect(a.pkg) {
        exact = AppOps.readOne(a.pkg)
        if (exact == null) note = "Couldn't read this app. Is Shizuku running?"
    }
    fun set(op: Op, mode: Mode) {
        if (working != null) return
        working = op
        scope.launch {
            val now = AppOps.setOne(a.pkg, op, mode)
            val ok = now != null && (if (mode == Mode.BLOCK) AppOps.blocked(now) else !AppOps.blocked(now))
            note = if (ok) "${op.label}: now $now" else "${op.label}: the system didn't accept it (reports ${now ?: "nothing"})"
            exact = AppOps.readOne(a.pkg) ?: exact
            working = null
        }
    }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (a.protected) Text("Blocking this app can stop PlusKey from working.", color = Color(0xFFFFB020),
            style = MaterialTheme.typography.bodySmall)
        Op.entries.forEach { op ->
            val mode = exact?.get(op)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(op.label, style = MaterialTheme.typography.labelLarge)
                    Text(op.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Mode: ${mode ?: "…"}", style = MaterialTheme.typography.bodySmall,
                    color = if (AppOps.blocked(mode)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            val sel = when {
                mode == null -> -1
                AppOps.blocked(mode) -> 1
                mode == "allow" -> 0
                else -> 2
            }
            ChoiceRow(listOf("Allow", "Block", "Default"), sel, working == null && exact != null) {
                set(op, Mode.entries[it])
            }
        }
        OutlinedButton({
            if (working == null) scope.launch {
                working = Op.WAKE_LOCK
                Op.entries.forEach { AppOps.setOne(a.pkg, it, Mode.DEFAULT) }
                exact = AppOps.readOne(a.pkg)
                note = if (exact?.values?.none { AppOps.blocked(it) } == true) "All three reset" else "Some didn't reset"
                working = null
            }
        }, Modifier.fillMaxWidth(), enabled = working == null) { Text("Reset all three to default") }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
