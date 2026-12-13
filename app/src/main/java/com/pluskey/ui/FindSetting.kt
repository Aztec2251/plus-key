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
private object Finder {
    enum class Step(val n: Int) { INTRO(0), NOISE(1), CHANGE(2), BACK(3), OPTIONS(4), RESULTS(5) }

    class Found(val key: Key) {
        /** Every value seen, first = the original. */
        val values = mutableStateListOf<String?>()
        val names = mutableStateListOf<String>()
        /** Test result: true it worked, false it didn't, null not tested. */
        var works by mutableStateOf<Boolean?>(null)
        fun add(v: String?) { if (v !in values) { values += v; names += "" } }
    }

    var open by mutableStateOf(false)
    var step by mutableStateOf(Step.INTRO)
    var busy by mutableStateOf(false)
    var noiseDone by mutableIntStateOf(0)
    var message by mutableStateOf<String?>(null)
    var exact by mutableStateOf(true)
    var optionReturns by mutableIntStateOf(0)
    val found = mutableStateListOf<Found>()
    var progress by mutableFloatStateOf(0f)

    var noise: Set<Key> = emptySet()
    var base: Map<Key, String> = emptyMap()
    var changed: Map<Key, String> = emptyMap()
    /** Set when PlusKey goes to the background during a step that waits for the user. */
    var left = false

    val waiting get() = step == Step.CHANGE || step == Step.BACK || step == Step.OPTIONS

    fun reset() {
        step = Step.INTRO; busy = false; noiseDone = 0; message = null; exact = true; optionReturns = 0
        found.clear(); noise = emptySet(); base = emptyMap(); changed = emptyMap(); left = false
    }

    private suspend fun snapshot(): Map<Key, String>? {
        if (!ShizukuBridge.awaitReady()) return null
        val out = ShizukuBridge.exec(SettingsDiff.snapshotCommand()) ?: return null
        return SettingsDiff.parseSnapshot(out).takeIf { it.isNotEmpty() }
    }

    fun startNoise() {
        if (busy) return
        busy = true; message = null; step = Step.NOISE; noiseDone = 0
        com.pluskey.flow.FlowEngine.scope.launch {
            val snaps = ArrayList<Map<Key, String>>()
            repeat(3) { i ->
                if (i > 0) delay(3000)
                val s = snapshot()
                if (s == null) { message = "Couldn't read the settings: Shizuku needs to be connected."; step = Step.INTRO; busy = false; return@launch }
                snaps += s
                noiseDone = i + 1
            }
            noise = SettingsDiff.noise(snaps)
            base = snaps.last()
            busy = false
            step = Step.CHANGE
        }
    }

    /** The user came back from the Settings app (or tapped the button). */
    fun capture() {
        if (busy || !waiting) return
        busy = true; message = null
        com.pluskey.flow.FlowEngine.scope.launch {
            val s = snapshot()
            busy = false
            if (s == null) { message = "Couldn't read the settings: Shizuku needs to be connected."; return@launch }
            when (step) {
                Step.CHANGE -> {
                    val moved = (s.keys + base.keys).count { it !in noise && s[it] != base[it] }
                    if (moved == 0) message = "Nothing changed yet. Change the setting, then come back."
                    else { changed = s; step = Step.BACK }
                }
                Step.BACK -> {
                    val r = SettingsDiff.candidates(base, changed, s, noise)
                    exact = r.exact
                    found.clear()
                    r.list.forEach { c -> found += Found(c.key).apply { add(c.before); add(c.after); add(s[c.key]) } }
                    step = if (found.isEmpty()) Step.RESULTS else Step.OPTIONS
                }
                Step.OPTIONS -> {
                    found.forEach { it.add(s[it.key]) }
                    optionReturns++
                }
                else -> {}
            }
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
                LinearProgressIndicator({ step.n / 5f }, Modifier.fillMaxWidth())
                Text("Step ${minOf(step.n + 1, 6)} of 6", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (step) {
                    Finder.Step.INTRO -> {
                        Text("Turn almost any switch or option in your phone's Settings app into a PlusKey toggle.")
                        Text("First PlusKey watches the settings for a few seconds while you do nothing, to learn which ones change by " +
                            "themselves. Then you change the setting and change it back, and PlusKey finds the one that followed you.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Finder.Step.NOISE -> {
                        Text("Learning what changes by itself… don't touch anything for a moment.")
                        LinearProgressIndicator({ Finder.noiseDone / 3f }, Modifier.fillMaxWidth())
                        Text("Snapshot ${Finder.noiseDone} of 3", style = MaterialTheme.typography.bodySmall)
                    }
                    Finder.Step.CHANGE -> WaitStep("Change the setting in your phone's Settings app, then come back to PlusKey.", ctx)
                    Finder.Step.BACK -> WaitStep("Now change it back to how it was, then come back to PlusKey.", ctx)
                    Finder.Step.OPTIONS -> {
                        Text("Step through its other options (optional)", fontWeight = FontWeight.SemiBold)
                        Text("If it has more than two choices (like 80%, 85%, 90%), set each one in the Settings app and come back after each. " +
                            "Otherwise tap Done.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OpenSettings(ctx)
                        Finder.found.take(3).forEach { f ->
                            Text("${f.key}: ${f.values.joinToString(", ") { SettingsDiff.shown(it) }}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                        }
                        if (Finder.optionReturns > 0) Text("Options recorded: ${Finder.optionReturns}", style = MaterialTheme.typography.bodySmall)
                    }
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
                Finder.Step.OPTIONS -> TextButton({ Finder.step = Finder.Step.RESULTS }, enabled = !Finder.busy) { Text("Done") }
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
        Text("Some features don't keep their state in the phone's settings store (the one PlusKey can read and change), " +
            "so they can't be found this way. Try another setting, or use a toggle with your own command.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(if (Finder.found.size == 1) "Found it." else "These ${Finder.found.size} settings followed your changes. Test one to see which does the job.",
        fontWeight = FontWeight.SemiBold)
    if (!Finder.exact) Text("None went back exactly to how they were, so these are the closest matches.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Name each value if you like (e.g. 80% / 85% / 90%). For a toggle, the value you changed it to counts as on; " +
        "name the original one \"On\" to swap them.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)

    Finder.found.forEach { f ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(f.key.ns, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(f.key.key, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), fontWeight = FontWeight.SemiBold)
                f.works?.let { Text(if (it) "✓ Works" else "✕ Didn't work", color = if (it) androidx.compose.ui.graphics.Color(0xFF5BD68A)
                    else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge) }
                f.values.forEachIndexed { i, v ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(SettingsDiff.shown(v) + if (i == 0) "  (original)" else "",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                            OutlinedTextField(f.names.getOrElse(i) { "" }, { f.names[i] = it.take(24) }, Modifier.fillMaxWidth(),
                                singleLine = true, placeholder = { Text("Name (optional)") })
                        }
                        TextButton({
                            scope.launch { Toggles.exec(SettingsDiff.putCommand(f.key.ns, f.key.key, v)) }
                            testing = f to v
                        }) { Text("Test") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (f.values.size == 2) Button({ makeSwitch(ctx, f); close() }, Modifier.weight(1f)) { Text("Make toggle") }
                    if (f.values.size >= 3) Button({ makeCycler(ctx, f); close() }, Modifier.weight(1f)) { Text("Make cycler") }
                }
                if (f.values.size < 2) Text("Only one value was seen, so there's nothing to switch between.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    testing?.let { (f, v) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Did it work?") },
            text = { Text("${f.key.key} is now ${SettingsDiff.shown(v)}. Check the phone: did the setting change the way you expected?") },
            confirmButton = { TextButton({ f.works = true; testing = null }) { Text("Yes") } },
            dismissButton = { TextButton({
                f.works = false; testing = null
                // Put the original value back.
                scope.launch { Toggles.exec(SettingsDiff.putCommand(f.key.ns, f.key.key, f.values.firstOrNull())) }
            }) { Text("No, undo it") } },
        )
    }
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
