package com.pluskey.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.material3.Switch
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pluskey.model.Store
import com.pluskey.model.TileIcon
import com.pluskey.model.Toggle
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.SettingsDiff
import com.pluskey.toggles.SettingsDiff.Key
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Find a setting wizard's state. Kept outside the screen: the user leaves PlusKey for the Settings app
 * between steps, and nothing should be lost if the page is rebuilt meanwhile.
 */
internal object Finder {
    enum class Step(val n: Int) { INTRO(0), NOISE(1), CHANGE(2), BACK(3), RESULTS(4) }

    class Found(val key: Key) {
        /** Every value seen, first = the original. */
        val values = mutableStateListOf<String?>()
        val names = mutableStateListOf<String>()
        /** Test result: true it worked, false it didn't, null not tested. */
        var works by mutableStateOf<Boolean?>(null)
        /** The user's answer to "what kind is it?": true = several options, false = on/off, null = not chosen yet. */
        var several by mutableStateOf<Boolean?>(null)
        val isSeveral get() = several ?: (values.size >= 3)
        /** The value it had before the user touched it (stays put when the list is reordered). */
        var original: String? = null
        fun add(v: String?) { if (values.isEmpty()) original = v; if (v !in values) { values += v; names += "" } }
        fun move(from: Int, to: Int) {
            if (from !in values.indices || to !in values.indices) return
            values.add(to, values.removeAt(from)); names.add(to, names.removeAt(from))
        }
    }

    var open by mutableStateOf(false)
    var step by mutableStateOf(Step.INTRO)
    var busy by mutableStateOf(false)
    var noiseDone by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    var match by mutableStateOf(SettingsDiff.Match.NONE)
    /** What PlusKey saw, shown with the results so a miss can be understood. */
    var report by mutableStateOf("")
    /** PlusKey was left while it was learning what changes by itself: that check has to start over. */
    var interrupted = false
    var optionReturns by mutableIntStateOf(0)
    val found = mutableStateListOf<Found>()
    /** The one picked from the list (results show it). */
    var selected by mutableIntStateOf(0)
    var progress by mutableFloatStateOf(0f)

    var noise: Set<Key> = emptySet()
    var base: Map<Key, String> = emptyMap()
    var changed: Map<Key, String> = emptyMap()
    /** Set when PlusKey goes to the background during a step that waits for the user. */
    var left = false

    /** On the results page, coming back from Settings adds the option that was set there. */
    val waiting get() = step == Step.CHANGE || step == Step.BACK || (step == Step.RESULTS && found.isNotEmpty())

    fun reset() {
        step = Step.INTRO; busy = false; noiseDone = 0; message = null; match = SettingsDiff.Match.NONE; optionReturns = 0
        found.clear(); selected = 0; noise = emptySet(); base = emptyMap(); changed = emptyMap(); left = false; interrupted = false; report = ""
    }

    /** Reads every source, one command each (a big combined read can hit the shell's time limit and get cut off). */
    private suspend fun snapshot(): Map<Key, String>? {
        if (!ShizukuBridge.awaitReady()) return null
        val all = HashMap<Key, String>()
        for (ns in SettingsDiff.SOURCES) {
            // A read that didn't finish is tried once more, then left out rather than compared half-read.
            val part = (1..2).firstNotNullOfOrNull {
                ShizukuBridge.exec(SettingsDiff.sourceCommand(ns))?.let { SettingsDiff.parseSource(ns, it) }
            }
            if (part != null) all.putAll(part)
        }
        return all.takeIf { it.isNotEmpty() }
    }

    private fun places(s: Map<Key, String>) = s.keys.map { it.ns }.toSet().size

    fun startNoise() {
        if (busy) return
        busy = true; message = null; step = Step.NOISE; noiseDone = 0
        com.pluskey.flow.FlowEngine.scope.launch {
            val snaps = ArrayList<Map<Key, String>>()
            var tries = 0
            while (true) {
                interrupted = false
                snaps.clear(); noiseDone = 0
                repeat(2) { i ->
                    if (i > 0) delay(2500)
                    val s = snapshot()
                    if (s == null) { message = "Couldn't read the settings: Shizuku needs to be connected."; step = Step.INTRO; busy = false; return@launch }
                    snaps += s
                    noiseDone = i + 1
                }
                // A change made now would be taken for noise and ignored later, so start over.
                if (!interrupted || ++tries >= 3) break
                message = "You left PlusKey before it was ready, so it's checking again. Wait for step 3 before changing anything."
            }
            noise = SettingsDiff.noise(snaps)
            base = snaps.last()
            report = "Read ${base.size} values from ${places(base)} places; ${noise.size} change by themselves."
            busy = false
            step = Step.CHANGE
        }
    }

    /** The user came back from the Settings app (or tapped the button). */
    fun capture() {
        if (busy || !waiting) return
        busy = true; message = null
        com.pluskey.flow.FlowEngine.scope.launch {
            // Many Settings apps save a change a moment after you leave them, so look a few times before giving up.
            delay(600)
            val tries = 4
            for (attempt in 1..tries) {
                if (attempt > 1) delay(1200)
                val last = attempt == tries
                val s = snapshot()
                if (s == null) { busy = false; message = "Couldn't read the settings: Shizuku needs to be connected."; return@launch }
                when (step) {
                    Step.CHANGE -> {
                        // On the last look, a key that also changes by itself counts too (the setting might be one of those).
                        val moved = SettingsDiff.changedKeys(base, s, noise)
                            .ifEmpty { if (last) SettingsDiff.changedKeys(base, s, emptySet()) else emptyList() }
                        if (moved.isEmpty() && !last) continue
                        if (moved.isEmpty()) message = "Nothing changed yet. Change the setting, then come back."
                        else { changed = s; step = Step.BACK; report += " ${moved.size} changed when you changed it." }
                    }
                    Step.BACK -> {
                        val r = SettingsDiff.candidates(base, changed, s, noise)
                        // Not back where it started yet: give the Settings app a moment more.
                        if (r.match != SettingsDiff.Match.EXACT && r.match != SettingsDiff.Match.EXACT_NOISY && !last) continue
                        match = r.match
                        report += " ${SettingsDiff.changedKeys(changed, s, noise).size} changed when you changed it back."
                        found.clear(); selected = 0
                        // Settings first: they're the likeliest, and a long list of one-way changes is mostly counters.
                        // (Read-only system properties were already left out by candidates().)
                        r.list.sortedBy { SettingsDiff.SOURCES.indexOf(it.key.ns) }.take(12)
                            .forEach { c -> found += Found(c.key).apply { add(c.before); add(c.after); add(s[c.key]) } }
                        step = Step.RESULTS
                    }
                    Step.RESULTS -> {
                        if (found.none { s[it.key] !in it.values } && !last) continue
                        found.forEach { it.add(s[it.key]) }
                        optionReturns++
                    }
                    else -> {}
                }
                break
            }
            busy = false
        }
    }
}

/** The "Create from a phone setting" button on the Toggles page, and the wizard it opens. */
@Composable
fun FindSettingButton() {
    if (!com.pluskey.Features.findSetting) return
    OutlinedButton({ Finder.reset(); Finder.open = true }, Modifier.fillMaxWidth().anchor("card:Find a setting")) {
        Text("Create from a phone setting")
    }
    Text("⚠ Experimental: it may miss the setting or pick the wrong one. Test a toggle before you rely on it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (Finder.open) FindSettingWizard()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindSettingWizard() {
    val ctx = LocalContext.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    // Leaving for the Settings app and coming back is how each step is detected.
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE && Finder.waiting) Finder.left = true
            if (e == Lifecycle.Event.ON_PAUSE && Finder.step == Finder.Step.NOISE) Finder.interrupted = true
            if (e == Lifecycle.Event.ON_RESUME && Finder.left) { Finder.left = false; Finder.capture() }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val step = Finder.step
    fun close() { Finder.open = false }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("Find a setting") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator({ step.n / 4f }, Modifier.fillMaxWidth())
                Text("Step ${step.n + 1} of 5", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (step) {
                    Finder.Step.INTRO -> {
                        Text("Turn almost any switch or option in your phone's Settings app into a PlusKey toggle.")
                        Text("First PlusKey watches the settings for a few seconds while you do nothing, to learn which ones change by " +
                            "themselves. Then you change the setting and change it back, and PlusKey finds the one that followed you.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Finder.Step.NOISE -> {
                        Text("Learning what changes by itself… don't touch anything for a moment.")
                        LinearProgressIndicator({ Finder.noiseDone / 2f }, Modifier.fillMaxWidth())
                        Text("Snapshot ${Finder.noiseDone} of 2. Stay in PlusKey until it asks you to change the setting.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Finder.Step.CHANGE -> WaitStep("Change the setting in your phone's Settings app, then come back to PlusKey.", ctx)
                    Finder.Step.BACK -> WaitStep("Now change it back to how it was, then come back to PlusKey.", ctx)
                    Finder.Step.RESULTS -> Results(ctx, ::close)
                }
                if (Finder.busy && step != Finder.Step.NOISE) LinearProgressIndicator(Modifier.fillMaxWidth())
                Finder.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when (step) {
                Finder.Step.INTRO -> TextButton({ Finder.startNoise() }, enabled = !Finder.busy) { Text("Start") }
                Finder.Step.CHANGE, Finder.Step.BACK -> TextButton({ Finder.capture() }, enabled = !Finder.busy) { Text("I changed it") }
                else -> {}
            }
        },
        dismissButton = { TextButton({ close() }) { Text(if (step == Finder.Step.RESULTS) "Close" else "Cancel") } },
    )
}

@Composable
private fun OpenSettings(ctx: Context) {
    OutlinedButton({
        runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }, Modifier.fillMaxWidth()) { Text("Open the Settings app") }
}

@Composable
private fun WaitStep(text: String, ctx: Context) {
    Text(text, fontWeight = FontWeight.SemiBold)
    Text("PlusKey notices when you come back. If you changed it without leaving (split screen, quick settings), tap I changed it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OpenSettings(ctx)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Results(ctx: Context, close: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var testing by remember { mutableStateOf<Pair<Finder.Found, String?>?>(null) }
    if (Finder.found.isEmpty()) {
        Text("No setting followed your changes.", fontWeight = FontWeight.SemiBold)
        Text("Some features don't keep their state anywhere PlusKey can read and change (the settings store, system " +
            "properties, device config, overlays and app on/off states), so they can't be found this way. Try again, making the change in the Settings app " +
            "itself, or use a toggle with your own command.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Report()
        return
    }
    Text(if (Finder.found.size == 1) "Found it." else "These ${Finder.found.size} settings followed your changes. Pick one and test it.",
        fontWeight = FontWeight.SemiBold)
    when (Finder.match) {
        SettingsDiff.Match.EXACT_NOISY -> "These also changed by themselves while PlusKey was getting ready, so test before you keep one."
        SettingsDiff.Match.CLOSE -> "None went back exactly to how they were, so these are the closest matches."
        SettingsDiff.Match.ONE_WAY -> "These changed when you changed the setting but didn't change back. Test them to see if one is it."
        else -> null
    }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

    if (Finder.found.size > 1) CandidatePills()
    Finder.found.getOrNull(Finder.selected)?.let { f -> PickedCard(ctx, f, close) { v -> testing = f to v } }

    Report()

    testing?.let { (f, v) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Did it work?") },
            text = { Text("${f.key.key} is now ${SettingsDiff.shown(v)}. Check the phone: did the setting change the way you expected?") },
            confirmButton = { TextButton({ f.works = true; testing = null }) { Text("Yes") } },
            dismissButton = { TextButton({
                f.works = false; testing = null
                // Put the original value back.
                scope.launch { Toggles.exec(SettingsDiff.putCommand(f.key.ns, f.key.key, f.original)) }
            }) { Text("No, undo it") } },
        )
    }
}

/** The picked setting: a small Toggle/Options switch, its values (tap or hold one to name it, Test to try it),
 *  "Add a value" to type one in, and Done. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PickedCard(ctx: Context, f: Finder.Found, close: () -> Unit, onTest: (String?) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var renaming by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(SettingsDiff.label(f.key.ns), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(if (f.isSeveral) "Options" else "Toggle", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                Switch(f.isSeveral, { f.several = it }, Modifier.scale(0.8f))
            }
            Text(f.key.key, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.SemiBold)
            f.works?.let { Text(if (it) "✓ Works" else "✕ Didn't work", color = if (it) androidx.compose.ui.graphics.Color(0xFF5BD68A)
                else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge) }

            // Drag a row by its handle to reorder; rows are keyed by value so the dragged one stays under the finger.
            var dragIdx by remember { mutableStateOf<Int?>(null) }
            var dragDy by remember { mutableStateOf(0f) }
            var rowH by remember { mutableStateOf(1f) }
            f.values.forEachIndexed { i, v ->
              androidx.compose.runtime.key(v) {
                val named = f.names.getOrElse(i) { "" }
                val lifted = dragIdx == i
                Row(Modifier.fillMaxWidth()
                    .onSizeChanged { rowH = it.height.toFloat().coerceAtLeast(1f) }
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer { translationY = if (lifted) dragDy else 0f; shadowElevation = if (lifted) 8f else 0f }
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (lifted) MaterialTheme.colorScheme.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Transparent)
                    .combinedClickable(onClick = { renaming = i }, onLongClick = { renaming = i }),
                    verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(com.pluskey.R.drawable.ic_drag), "Drag to reorder",
                        Modifier.padding(start = 2.dp).size(36.dp).padding(6.dp).pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { dragIdx = f.values.indexOf(v); dragDy = 0f },
                                onDragEnd = { dragIdx = null; dragDy = 0f },
                                onDragCancel = { dragIdx = null; dragDy = 0f },
                            ) { change, amount ->
                                change.consume()
                                val at = dragIdx ?: return@detectDragGestures
                                dragDy += amount.y
                                if (dragDy > rowH / 2 && at < f.values.lastIndex) { f.move(at, at + 1); dragIdx = at + 1; dragDy -= rowH }
                                else if (dragDy < -rowH / 2 && at > 0) { f.move(at, at - 1); dragIdx = at - 1; dragDy += rowH }
                            }
                        }, tint = muted)
                    Column(Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 4.dp)) {
                        Text(named.ifBlank { SettingsDiff.shown(v) }, style = if (named.isBlank())
                            MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge)
                        val sub = listOfNotNull(if (named.isNotBlank()) SettingsDiff.shown(v) else null, if (v == f.original) "original" else null)
                        if (sub.isNotEmpty()) Text(sub.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    TextButton({
                        scope.launch { Toggles.exec(SettingsDiff.putCommand(f.key.ns, f.key.key, v)) }
                        onTest(v)
                    }) { Text("Test") }
                }
              }
            }
            if (f.isSeveral) TextButton({ adding = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
                Text("+ Add a value")
            }
            Text(if (f.isSeveral) "Tap a value to name it, drag ⠿ to reorder."
                else "Tap a value to name it, drag ⠿ to reorder. The top two are used: the second one is on.",
                style = MaterialTheme.typography.bodySmall, color = muted)
            Button({ if (f.isSeveral) makeCycler(ctx, f) else makeSwitch(ctx, f); close() }, Modifier.fillMaxWidth(),
                enabled = f.values.size >= 2) { Text("Done") }
        }
    }

    renaming?.let { i ->
        var text by remember(i) { mutableStateOf(f.names.getOrElse(i) { "" }) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name this value") },
            text = { OutlinedTextField(text, { text = it.take(24) }, singleLine = true,
                label = { Text(SettingsDiff.shown(f.values.getOrNull(i))) }, placeholder = { Text("e.g. High") }) },
            confirmButton = { TextButton({ if (i < f.names.size) f.names[i] = text.trim(); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } })
    }
    if (adding) {
        // Wait for the user to change the setting in the Settings app; the results step adds the new value when they come back.
        val start = remember { f.values.size }
        androidx.compose.runtime.LaunchedEffect(f.values.size) { if (f.values.size > start) adding = false }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a value") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Waiting for you to change it…", fontWeight = FontWeight.SemiBold)
                }
                Text("Set the next option in the Settings app, then come back here. The new value is added for you.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OpenSettings(ctx)
                TextButton({ adding = false; custom = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                    Text("Type a custom value")
                }
            } },
            confirmButton = { TextButton({ adding = false }) { Text("Cancel") } })
    }
    if (custom) {
        var value by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("Custom value") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Only add a value if you know this setting accepts it. Your phone may ignore values it doesn't " +
                    "accept, so PlusKey can't promise a typed-in value will work. Use Test to check it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                OutlinedTextField(value, { value = it }, singleLine = true, label = { Text("Value") })
                OutlinedTextField(name, { name = it.take(24) }, singleLine = true, label = { Text("Name (optional)") })
            } },
            confirmButton = { TextButton({
                val v = value.trim()
                if (v !in f.values) { f.values += v; f.names += name.trim() }
                custom = false
            }, enabled = value.isNotBlank()) { Text("Add") } },
            dismissButton = { TextButton({ custom = false }) { Text("Cancel") } })
    }
}

/** The settings that followed the user, as pills: tap one to pick it. */
@Composable
private fun CandidatePills() {
    val primary = MaterialTheme.colorScheme.primary
    Finder.found.forEachIndexed { i, f ->
        val sel = i == Finder.selected
        androidx.compose.material3.Surface(
            onClick = { Finder.selected = i },
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            color = if (sel) primary.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(if (sel) 2.dp else 1.dp,
                if (sel) primary else MaterialTheme.colorScheme.outline),
        ) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(SettingsDiff.label(f.key.ns) + when (f.works) { true -> "  ✓ works"; false -> "  ✕ didn't work"; null -> "" },
                        style = MaterialTheme.typography.labelSmall, color = primary)
                    Text(f.key.key, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = if (sel) FontWeight.SemiBold else null, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(f.values.joinToString("  →  ") { SettingsDiff.shown(it) }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (sel) androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(com.pluskey.R.drawable.ic_check), null,
                    Modifier.padding(start = 8.dp), tint = primary)
            }
        }
    }
}

/** What PlusKey read and saw change, in small print. */
@Composable
private fun Report() {
    if (Finder.report.isNotBlank()) Text(Finder.report.trim(), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun name(f: Finder.Found, i: Int) = f.names.getOrElse(i) { "" }.trim()

private fun save(ctx: Context, t: Toggle) {
    Store.update { c -> c.copy(toggles = c.toggles + t) }
    Toggles.watch(ctx)
    com.pluskey.flow.FlowEngine.scope.launch { Toggles.refresh(t) }
    Nav.go(Page.TOGGLES, "toggle:${t.id}")
}

/**
 * Two values: a switch. "On" is the value the user moved to (the second one), unless they named the first
 * one "on" or the second "off".
 */
private fun makeSwitch(ctx: Context, f: Finder.Found) {
    val (a, b) = f.values[0] to f.values[1]
    val flip = name(f, 0).equals("on", true) || name(f, 1).equals("off", true)
    val (on, off) = if (flip) a to b else b to a
    val c = SettingsDiff.switchCommands(f.key.ns, f.key.key, on, off)
    save(ctx, Toggle(title = SettingsDiff.niceName(f.key.key), onCmd = c.on, offCmd = c.off, statusCmd = c.status, onMatch = c.onMatch,
        icon = TileIcon.SETTINGS))
}

/** Three or more values: an option stepper, with the user's names. */
private fun makeCycler(ctx: Context, f: Finder.Found) {
    val (cmd, status) = SettingsDiff.cyclerCommands(f.key.ns, f.key.key, f.values.toList())
    save(ctx, Toggle(title = SettingsDiff.niceName(f.key.key), onCmd = cmd, statusCmd = status, icon = TileIcon.SETTINGS,
        values = f.values.map { SettingsDiff.shown(it) }, names = f.values.indices.map { name(f, it) }))
}
