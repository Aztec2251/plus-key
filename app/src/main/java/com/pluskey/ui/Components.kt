package com.pluskey.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import com.pluskey.R
import com.pluskey.engine.Recorder
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------- installed apps ----------

data class AppInfo(val pkg: String, val label: String)

object Apps {
    @Volatile private var cache: List<AppInfo>? = null

    suspend fun load(ctx: Context): List<AppInfo> = cache ?: withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL,
        ).map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
            .also { cache = it }
    }

    fun label(ctx: Context, pkg: String): String =
        cache?.firstOrNull { it.pkg == pkg }?.label
            ?: runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
}

@Composable
fun AppPickerDialog(title: String, everywhereOption: Boolean = false, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var apps by remember { mutableStateOf<List<AppInfo>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = Apps.load(ctx) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
                val list = apps
                if (list == null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        if (everywhereOption && query.isEmpty()) item {
                            Text("Everywhere (any app)", Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 12.dp),
                                color = MaterialTheme.colorScheme.primary)
                        }
                        items(list.filter { query.isEmpty() || it.label.contains(query, true) || it.pkg.contains(query, true) }) { app ->
                            Text(app.label, Modifier.fillMaxWidth().clickable { onPick(app.pkg) }.padding(vertical = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---------- actions ----------

fun describe(ctx: Context, a: Action): String = when (a.type) {
    ActionType.OPEN_APP -> "Open " + (if (a.pkg.isEmpty()) "app" else Apps.label(ctx, a.pkg))
    ActionType.SPOTIFY -> if (a.pkg.isEmpty()) a.type.label else Apps.label(ctx, a.pkg) + " play / pause"
    ActionType.TAP -> "Tap ${a.x1}, ${a.y1}"
    ActionType.SWIPE -> "Swipe ${a.x1},${a.y1} → ${a.x2},${a.y2}"
    ActionType.SHELL -> "Shell: ${a.text}"
    ActionType.TOGGLE -> "Flip " + (com.pluskey.model.Store.current.toggles.firstOrNull { it.id == a.pkg }?.title ?: "toggle")
    ActionType.RUN_FLOW -> "Run " + (com.pluskey.model.Store.current.flows.firstOrNull { it.id == a.pkg }?.name ?: "flow")
    ActionType.SCRIPT -> "Script: " + (com.pluskey.model.Store.current.scripts.firstOrNull { it.id == a.pkg }?.name ?: "missing")
    else -> a.type.label
}

/** Icon for an action: the app's own icon for apps, the toggle's icon for toggles. */
fun actionIcon(a: Action): String {
    val cfg = com.pluskey.model.Store.current
    fun r(id: Int) = "res:$id"
    return when (a.type) {
        ActionType.OPEN_APP -> if (a.pkg.isNotEmpty()) "app:${a.pkg}" else r(com.pluskey.R.drawable.ic_t_home)
        ActionType.SPOTIFY -> "app:" + a.pkg.ifEmpty { cfg.musicPkg }
        ActionType.SMART_MEDIA, ActionType.PLAY_PAUSE, ActionType.NEXT, ActionType.PREVIOUS -> r(com.pluskey.R.drawable.ic_t_music)
        ActionType.FLASHLIGHT -> r(com.pluskey.R.drawable.ic_t_flashlight)
        ActionType.CAMERA -> r(com.pluskey.R.drawable.ic_t_camera)
        ActionType.VOLUME_UP, ActionType.VOLUME_DOWN -> r(com.pluskey.R.drawable.ic_t_volume)
        ActionType.MUTE -> r(com.pluskey.R.drawable.ic_t_volume_off)
        ActionType.TAP, ActionType.SWIPE -> r(com.pluskey.R.drawable.ic_t_monitor)
        ActionType.BACK, ActionType.HOME, ActionType.RECENTS -> r(com.pluskey.R.drawable.ic_t_home)
        ActionType.NOTIFICATIONS -> r(com.pluskey.R.drawable.ic_t_bell)
        ActionType.SCREENSHOT -> r(com.pluskey.R.drawable.ic_t_image)
        ActionType.LOCK -> r(com.pluskey.R.drawable.ic_t_lock)
        ActionType.SHELL -> r(com.pluskey.R.drawable.ic_t_code)
        ActionType.TOGGLE -> cfg.toggles.firstOrNull { it.id == a.pkg }
            ?.let { r(it.iconFor(com.pluskey.toggles.Toggles.isOn(it)).res) } ?: r(com.pluskey.R.drawable.ic_t_power)
        ActionType.RUN_FLOW -> r(com.pluskey.R.drawable.ic_t_flow)
        ActionType.QUICK_MENU -> r(com.pluskey.R.drawable.ic_more)
        ActionType.RINGER_CYCLE, ActionType.RINGER_SOUND -> r(com.pluskey.R.drawable.ic_t_bell)
        ActionType.RINGER_VIBRATE -> r(com.pluskey.R.drawable.ic_t_vibration)
        ActionType.RINGER_SILENT -> r(com.pluskey.R.drawable.ic_t_bell_off)
        ActionType.SCRIPT -> r(com.pluskey.R.drawable.ic_terminal)
        ActionType.NONE -> ""
    }
}

/** Short label for the quick menu, plus a live second line (toggle state, ringer mode…). */
fun quickLabel(ctx: Context, a: Action): Pair<String, String> {
    val cfg = com.pluskey.model.Store.current
    return when (a.type) {
        ActionType.OPEN_APP -> Apps.label(ctx, a.pkg) to ""
        ActionType.SPOTIFY -> Apps.label(ctx, a.pkg.ifEmpty { cfg.musicPkg }) to "Play / pause"
        ActionType.TOGGLE -> cfg.toggles.firstOrNull { it.id == a.pkg }?.let { t ->
            t.title to when {
                t.isCycle -> com.pluskey.toggles.Toggles.value.value[t.id]?.let { t.labelFor(it) } ?: ""
                t.oneShot -> ""
                else -> if (com.pluskey.toggles.Toggles.isOn(t)) "On" else "Off"
            }
        } ?: ("Toggle" to "")
        ActionType.RUN_FLOW -> (cfg.flows.firstOrNull { it.id == a.pkg }?.name ?: "Flow") to
            (if (a.pkg in com.pluskey.flow.FlowEngine.running.value) "Running" else "")
        ActionType.RINGER_CYCLE -> "Ringer" to when (ctx.getSystemService(android.media.AudioManager::class.java).ringerMode) {
            android.media.AudioManager.RINGER_MODE_NORMAL -> "Sound"; android.media.AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"; else -> "Silent"
        }
        ActionType.FLASHLIGHT -> "Flashlight" to ""
        else -> describe(ctx, a) to ""
    }
}

/** Actions that ask for something more (an app, a toggle, coordinates…) once picked. */
private val needsChoice = setOf(ActionType.OPEN_APP, ActionType.TOGGLE, ActionType.RUN_FLOW, ActionType.SCRIPT,
    ActionType.TAP, ActionType.SWIPE, ActionType.SHELL)

/** The picker's sections, most used first. Every action type is in exactly one. */
internal val actionGroups: List<Pair<String, List<ActionType>>> = listOf(
    "Popular" to listOf(ActionType.NONE, ActionType.SMART_MEDIA, ActionType.FLASHLIGHT, ActionType.CAMERA,
        ActionType.OPEN_APP, ActionType.QUICK_MENU),
    "Music" to listOf(ActionType.SPOTIFY, ActionType.PLAY_PAUSE, ActionType.NEXT, ActionType.PREVIOUS,
        ActionType.VOLUME_UP, ActionType.VOLUME_DOWN, ActionType.MUTE),
    "Ringer" to listOf(ActionType.RINGER_CYCLE, ActionType.RINGER_SOUND, ActionType.RINGER_VIBRATE, ActionType.RINGER_SILENT),
    "Screen" to listOf(ActionType.SCREENSHOT, ActionType.LOCK, ActionType.NOTIFICATIONS, ActionType.BACK, ActionType.HOME,
        ActionType.RECENTS, ActionType.TAP, ActionType.SWIPE),
    "PlusKey" to listOf(ActionType.TOGGLE, ActionType.RUN_FLOW, ActionType.SCRIPT, ActionType.SHELL),
)

fun actionIcon(t: ActionType): Int = when (t) {
    ActionType.NONE -> R.drawable.ic_close
    ActionType.SMART_MEDIA, ActionType.PLAY_PAUSE -> R.drawable.ic_play
    ActionType.SPOTIFY, ActionType.NEXT, ActionType.PREVIOUS -> R.drawable.ic_t_music
    ActionType.FLASHLIGHT -> R.drawable.ic_t_flashlight
    ActionType.CAMERA -> R.drawable.ic_t_camera
    ActionType.OPEN_APP -> R.drawable.ic_t_apps
    ActionType.VOLUME_UP, ActionType.VOLUME_DOWN -> R.drawable.ic_t_volume
    ActionType.MUTE -> R.drawable.ic_t_volume_off
    ActionType.TAP, ActionType.SWIPE -> R.drawable.ic_t_monitor
    ActionType.BACK -> R.drawable.ic_back
    ActionType.HOME -> R.drawable.ic_t_home
    ActionType.RECENTS -> R.drawable.ic_history
    ActionType.NOTIFICATIONS, ActionType.RINGER_SOUND -> R.drawable.ic_t_bell
    ActionType.SCREENSHOT -> R.drawable.ic_t_image
    ActionType.LOCK -> R.drawable.ic_t_lock
    ActionType.SHELL -> R.drawable.ic_terminal
    ActionType.TOGGLE -> R.drawable.ic_t_power
    ActionType.RUN_FLOW -> R.drawable.ic_t_flow
    ActionType.QUICK_MENU -> R.drawable.ic_menu
    ActionType.RINGER_CYCLE -> R.drawable.ic_t_sync
    ActionType.RINGER_VIBRATE -> R.drawable.ic_t_vibration
    ActionType.RINGER_SILENT -> R.drawable.ic_t_bell_off
    ActionType.SCRIPT -> R.drawable.ic_t_code
}

/** Button showing the current action; tapping it opens the actions, grouped, with the current one ticked. */
@Composable
fun ActionChooser(action: Action, modifier: Modifier = Modifier, onChange: (Action) -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var pickApp by remember { mutableStateOf(false) }
    var params by remember { mutableStateOf<ActionType?>(null) }
    var pickToggle by remember { mutableStateOf(false) }
    var pickFlow by remember { mutableStateOf(false) }
    var pickScript by remember { mutableStateOf(false) }

    Box(modifier) {
        OutlinedButton({ menu = true }, Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 10.dp)) {
            Icon(painterResource(actionIcon(action.type)), null, Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(describe(ctx, action), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(painterResource(com.pluskey.R.drawable.ic_expand), null, Modifier.size(20.dp))
        }
        if (menu) androidx.compose.ui.window.Dialog({ menu = false }) {
        androidx.compose.material3.Surface(
            Modifier.fillMaxWidth().heightIn(max = 600.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(vertical = 12.dp)) {
            Text("What should it do?", Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleLarge)
            fun choose(t: ActionType) {
                menu = false
                when (t) {
                    ActionType.OPEN_APP -> pickApp = true
                    ActionType.TOGGLE -> pickToggle = true
                    ActionType.RUN_FLOW -> pickFlow = true
                    ActionType.SCRIPT -> pickScript = true
                    ActionType.TAP, ActionType.SWIPE, ActionType.SHELL -> params = t
                    else -> onChange(Action(t))
                }
            }
            actionGroups.forEachIndexed { gi, (group, types) ->
                if (gi > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(group, Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                types.forEach { t ->
                    val selected = t == action.type
                    DropdownMenuItem(
                        text = {
                            Text(t.label + if (t in needsChoice) "…" else "",
                                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else null)
                        },
                        onClick = { choose(t) },
                        leadingIcon = {
                            Icon(painterResource(actionIcon(t)), null, Modifier.size(20.dp),
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingIcon = if (selected) {
                            { Icon(painterResource(com.pluskey.R.drawable.ic_check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                        } else null,
                    )
                }
            }
        }
        }
        }
    }

    if (pickApp) AppPickerDialog("Open which app?", onPick = { pkg ->
        pickApp = false
        if (pkg != null) onChange(Action(ActionType.OPEN_APP, pkg = pkg))
    }, onDismiss = { pickApp = false })

    if (pickToggle) {
        val toggles = com.pluskey.model.Store.current.toggles
        AlertDialog(
            onDismissRequest = { pickToggle = false },
            title = { Text("Which toggle?") },
            text = {
                Column {
                    if (toggles.isEmpty()) Text("Make one on the Toggles page first.")
                    toggles.forEach { t ->
                        Text(t.title, Modifier.fillMaxWidth().clickable {
                            pickToggle = false
                            onChange(Action(ActionType.TOGGLE, pkg = t.id))
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton({ pickToggle = false }) { Text("Cancel") } },
        )
    }

    if (pickFlow) {
        val flows = com.pluskey.model.Store.current.flows
        AlertDialog(
            onDismissRequest = { pickFlow = false },
            title = { Text("Which flow?") },
            text = {
                Column {
                    if (flows.isEmpty()) Text("Make one on the Flows page first.")
                    flows.forEach { f ->
                        Text(f.name, Modifier.fillMaxWidth().clickable {
                            pickFlow = false
                            onChange(Action(ActionType.RUN_FLOW, pkg = f.id))
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton({ pickFlow = false }) { Text("Cancel") } },
        )
    }

    if (pickScript) {
        val scripts = com.pluskey.model.Store.current.scripts
        AlertDialog(
            onDismissRequest = { pickScript = false },
            title = { Text("Which script?") },
            text = {
                Column {
                    if (scripts.isEmpty()) Text("Save one on the Terminal page first (Save as script).")
                    scripts.forEach { s ->
                        Text(s.name, Modifier.fillMaxWidth().clickable {
                            pickScript = false
                            onChange(Action(ActionType.SCRIPT, pkg = s.id))
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton({ pickScript = false }) { Text("Cancel") } },
        )
    }

    params?.let { t ->
        ParamsDialog(t, action.takeIf { it.type == t } ?: Action(t), onDone = { params = null; onChange(it) }, onDismiss = { params = null })
    }
}

@Composable
private fun ParamsDialog(type: ActionType, initial: Action, onDone: (Action) -> Unit, onDismiss: () -> Unit) {
    var x1 by remember { mutableStateOf(initial.x1.toString()) }
    var y1 by remember { mutableStateOf(initial.y1.toString()) }
    var x2 by remember { mutableStateOf(initial.x2.toString()) }
    var y2 by remember { mutableStateOf(initial.y2.toString()) }
    var dur by remember { mutableStateOf(initial.durationMs.toString()) }
    var text by remember { mutableStateOf(initial.text) }

    @Composable
    fun num(label: String, v: String, set: (String) -> Unit, m: Modifier) = OutlinedTextField(
        v, { s -> set(s.filter(Char::isDigit).take(5)) }, m, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(type.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (type == ActionType.SHELL) {
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Command") })
                    Text("Runs as the shell user via Shizuku, e.g. input keyevent 85", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Screen coordinates in pixels. Tip: Developer options → Pointer location shows them.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        num(if (type == ActionType.SWIPE) "From X" else "X", x1, { x1 = it }, Modifier.weight(1f))
                        num(if (type == ActionType.SWIPE) "From Y" else "Y", y1, { y1 = it }, Modifier.weight(1f))
                    }
                    if (type == ActionType.SWIPE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            num("To X", x2, { x2 = it }, Modifier.weight(1f))
                            num("To Y", y2, { y2 = it }, Modifier.weight(1f))
                        }
                        num("Duration ms", dur, { dur = it }, Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                onDone(Action(type, x1 = x1.toIntOrNull() ?: 0, y1 = y1.toIntOrNull() ?: 0, x2 = x2.toIntOrNull() ?: 0,
                    y2 = y2.toIntOrNull() ?: 0, durationMs = dur.toIntOrNull() ?: 250, text = text.trim()))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---------- key recording ----------

@Composable
fun RecordDialog(prompt: String, warning: String?, onResult: (Recorder.Result) -> Unit, onDismiss: () -> Unit) {
    DisposableEffect(Unit) {
        Recorder.start(onResult)
        onDispose { Recorder.cancel() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Listening…") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(prompt)
                warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---------- timing ----------

@Composable
fun TimingSlider(label: String, value: Int, range: IntRange, onSet: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${v.toInt()} ms", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = v,
            onValueChange = { v = (it / 10).toInt() * 10f },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = { onSet(v.toInt()) },
        )
    }
}

@Composable
fun Gap() = Spacer(Modifier.width(8.dp))
