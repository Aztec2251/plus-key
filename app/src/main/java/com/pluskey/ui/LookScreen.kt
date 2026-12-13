package com.pluskey.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.Look
import com.pluskey.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun saveLook(f: (Look) -> Look) = Store.update { it.copy(look = f(it.look)) }

private val accents = listOf(
    0xFFFF5A3C, 0xFFFF2D55, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE,
    0xFF30B0FF, 0xFF0A84FF, 0xFF5E5CE6, 0xFFBF5AF2, 0xFFFF6FB5, 0xFFE5E5EA,
)

/** Background light presets: name, three lights, base. */
private val presets = listOf(
    Triple("Ember", listOf(0xFFFF4A2E, 0xFF5B4BFF, 0xFF26C6B0), 0xFF09090D),
    Triple("Ocean", listOf(0xFF0A84FF, 0xFF00C7BE, 0xFF5E5CE6), 0xFF060A10),
    Triple("Forest", listOf(0xFF34C759, 0xFF0F7B5F, 0xFFB5E550), 0xFF060B08),
    Triple("Grape", listOf(0xFFBF5AF2, 0xFFFF2D55, 0xFF5E5CE6), 0xFF0B070F),
    Triple("Sunset", listOf(0xFFFF9500, 0xFFFF2D55, 0xFFFFCC00), 0xFF0E0806),
    Triple("Mono", listOf(0xFF8E8E93, 0xFF48484A, 0xFF636366), 0xFF08080A),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val look by Store.config.collectAsState().let { s -> remember(s.value.look) { mutableStateOf(s.value.look) } }
    var picking by remember { mutableStateOf<Pair<String, (Long) -> Unit>?>(null) }
    var pickingColor by remember { mutableStateOf(0L) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.filesDir.listFiles { f -> f.name.startsWith("background_") }?.forEach { it.delete() }
                    val out = File(ctx.filesDir, "background_${System.currentTimeMillis()}")
                    ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { i.copyTo(it) } }
                    out.path
                }.getOrNull()
            }
            if (path != null) saveLook { it.copy(image = path) }
        }
    }

    fun pick(title: String, current: Long, set: (Long) -> Unit) { pickingColor = current; picking = title to set }

    IconSection(R.drawable.ic_t_palette, "Accent color") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            accents.forEach { c -> Swatch(c, look.accent == c) { saveLook { it.copy(accent = c) } } }
            Swatch(look.accent, look.accent !in accents, custom = true) { pick("Accent color", look.accent) { c -> saveLook { it.copy(accent = c) } } }
        }
        Text("Buttons, switches, highlights and the selected tab.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    IconSection(R.drawable.ic_t_image, "Background") {
        if (look.image.isNotEmpty()) {
            Text("Picture", style = MaterialTheme.typography.labelLarge)
            PercentSlider("Darken", look.imageDim, 0..90, "%") { v -> saveLook { it.copy(imageDim = v) } }
            PercentSlider("Blur", look.imageBlur, 0..30, " dp") { v -> saveLook { it.copy(imageBlur = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ pickImage.launch(arrayOf("image/*")) }, Modifier.weight(1f)) { Text("Change picture") }
                OutlinedButton({
                    File(look.image).delete()
                    saveLook { it.copy(image = "") }
                }, Modifier.weight(1f)) { Text("Remove") }
            }
        } else {
            Button({ pickImage.launch(arrayOf("image/*")) }, Modifier.fillMaxWidth()) { Text("Use a picture as the background") }
            Text("Colored lights", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.forEach { (name, glow, base) ->
                    FilterChip(look.glow == glow && look.base == base, { saveLook { it.copy(glow = glow, base = base) } }, { Text(name) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Your own", style = MaterialTheme.typography.bodyMedium)
                look.glow.forEachIndexed { i, c ->
                    Swatch(c, false, custom = true) {
                        pick("Light ${i + 1}", c) { n -> saveLook { l -> l.copy(glow = l.glow.toMutableList().also { it[i] = n }) } }
                    }
                }
                Swatch(look.base, false, custom = true) { pick("Base color", look.base) { n -> saveLook { it.copy(base = n) } } }
            }
            PercentSlider("Light brightness", look.glowStrength, 0..100, "%") { v -> saveLook { it.copy(glowStrength = v) } }
        }
    }

    IconSection(R.drawable.ic_t_flashlight, "Button light") {
        Text("Color, brightness and fade apply to every button's light. Each button's side and position are on its card on the Plus Key page.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Light up the edge when the Plus Key is pressed", look.lightOn) { v -> saveLook { it.copy(lightOn = v) } }
        LightSettings(look) { title, cur, set -> pick(title, cur, set) }
    }

    IconSection(R.drawable.ic_more, "Quick menu glass") {
        SwitchRow("Liquid glass (bends what's behind it)", look.liquidMenu) { v -> saveLook { it.copy(liquidMenu = v) } }
        if (look.liquidMenu) {
            PercentSlider("Edge bend", look.menuBend, 0..100, "%") { v -> saveLook { it.copy(menuBend = v) } }
            PercentSlider("Frost", look.menuFrost, 0..100, "%") { v -> saveLook { it.copy(menuFrost = v) } }
            PercentSlider("Darkness inside", look.menuTint, 0..80, "%") { v -> saveLook { it.copy(menuTint = v) } }
        }
        Text("Takes a quick picture of the screen when the menu opens and bends it at the glass edges, like iOS. " +
            "Needs the button access (accessibility) service; turn it off and on once if the menu still looks flat.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    IconSection(R.drawable.ic_t_eye, "Panels") {
        PercentSlider("Panel darkness (readability)", look.panel, 0..95, "%") { v -> saveLook { it.copy(panel = v) } }
        Text("Higher makes text easier to read over bright pictures; lower shows more of the background through the glass.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    OutlinedButton({
        if (look.image.isNotEmpty()) File(look.image).delete()
        saveLook { Look() }
    }, Modifier.fillMaxWidth()) { Text("Reset to default look") }

    picking?.let { (title, set) ->
        ColorDialog(title, pickingColor, onDismiss = { picking = null }) { set(it); picking = null }
    }
}

@Composable
private fun Swatch(c: Long, selected: Boolean, custom: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).background(Color(c), CircleShape)
            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.White.copy(alpha = 0.3f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { if (custom) Text("✎", color = if (androidx.compose.ui.graphics.Color(c).let { it.red + it.green + it.blue } > 2f) Color.Black else Color.White) }
}

/** Hue / saturation / brightness sliders, swatches and a hex box. */
@Composable
private fun ColorDialog(title: String, initial: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toInt(), it) } }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    val color = Color.hsv(h, s, v)
    var hex by remember(h, s, v) { mutableStateOf("%06X".format(color.toArgb() and 0xFFFFFF)) }
    fun setHex(t: String) {
        hex = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
        if (hex.length == 6) {
            val out = FloatArray(3)
            android.graphics.Color.colorToHSV((0xFF000000 or hex.toLong(16)).toInt(), out)
            h = out[0]; s = out[1]; v = out[2]
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().height(48.dp).background(color, RoundedCornerShape(14.dp)))
                Text("Hue")
                Box(Modifier.fillMaxWidth().height(10.dp).background(
                    Brush.horizontalGradient(List(7) { Color.hsv(it * 60f % 360f, 1f, 1f) }), RoundedCornerShape(5.dp)))
                Slider(h, { h = it }, valueRange = 0f..359f)
                Text("Strength")
                Slider(s, { s = it })
                Text("Brightness")
                Slider(v, { v = it })
                OutlinedTextField(hex, ::setHex, Modifier.fillMaxWidth(), label = { Text("Hex") }, prefix = { Text("#") }, singleLine = true)
            }
        },
        confirmButton = { TextButton({ onPick(color.toArgb().toLong() and 0xFFFFFFFFL) }) { Text("Use") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/** A little phone showing the light as it will look, updating with the sliders. */
@Composable
private fun LightPreview(look: Look) {
    androidx.compose.foundation.Canvas(
        Modifier.size(width = 92.dp, height = 196.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
            .background(androidx.compose.ui.graphics.Color(0xFF0B0B10))
            .border(1.dp, androidx.compose.ui.graphics.Color(0x33FFFFFF), androidx.compose.foundation.shape.RoundedCornerShape(18.dp)),
    ) {
        drawIntoCanvas { com.pluskey.service.KeyGlow.paint(it.nativeCanvas, size.width, size.height, 1f, look) }
    }
}

/** Plus Key light controls. Dragging any slider shows the change at once, in the preview and,
 *  with "Show on the edge" on, on the real screen edge next to the key. */
@Composable
private fun LightSettings(saved: Look, pick: (String, Long, (Long) -> Unit) -> Unit) {
    var draft by remember { mutableStateOf<Look?>(null) }
    val look = draft ?: saved
    val svc = com.pluskey.service.KeyService.instance
    var onEdge by remember { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(onEdge) {
        val holding = onEdge // the value when this ran, not when it is cleaned up
        if (holding) svc?.holdLight(true)
        // Leaving the app (home, recents, screen off) turns it off too.
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) onEdge = false
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            if (holding) svc?.holdLight(false)
        }
    }
    fun drag(l: Look) { draft = l; com.pluskey.service.KeyGlow.draft = l; com.pluskey.service.KeyGlow.refresh() }
    fun done(l: Look) {
        saveLook { l }
        draft = null; com.pluskey.service.KeyGlow.draft = null; com.pluskey.service.KeyGlow.refresh()
    }
    DisposableEffect(Unit) { onDispose { com.pluskey.service.KeyGlow.draft = null } }

    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        LightPreview(look)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Color", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(look.lightAccent, { saveLook { it.copy(lightAccent = true) } }, { Text("Accent") })
                Swatch(look.lightColor, !look.lightAccent, custom = true) {
                    pick("Light color", look.lightColor) { c -> saveLook { it.copy(lightColor = c, lightAccent = false) } }
                }
            }
            Text("Side", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!look.lightRight, { done(look.copy(lightRight = false)) }, { Text("Left") })
                FilterChip(look.lightRight, { done(look.copy(lightRight = true)) }, { Text("Right") })
            }
            OutlinedButton({ svc?.previewLight() }, enabled = svc != null) { Text("Flash it") }
        }
    }
    SwitchRow("Show on the edge while adjusting", onEdge && svc != null) { onEdge = it }
    if (svc == null) Text("Turn on the button access (accessibility) service to see it on the edge.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    LiveSlider("Position (how far down the key's middle is)", look.lightPosK, 0..1000, { "%.1f%%".format(it / 10f) }, step = true,
        onDrag = { v -> drag(look.copy(lightPosK = v)) }, onDone = { v -> done(look.copy(lightPosK = v)) })
    LiveSlider("Key size (length of the lit edge)", look.lightKey, 5..400, { "%.1f%%".format(it / 10f) }, step = true,
        onDrag = { v -> drag(look.copy(lightKey = v)) }, onDone = { v -> done(look.copy(lightKey = v)) })
    LiveSlider("Spread (how far it glows out)", look.lightReach, 3..150, { "$it%" },
        onDrag = { v -> drag(look.copy(lightReach = v)) }, onDone = { v -> done(look.copy(lightReach = v)) })
    LiveSlider("Fade (how fast it drops off)", look.lightFade, 0..100, { "$it%" },
        onDrag = { v -> drag(look.copy(lightFade = v)) }, onDone = { v -> done(look.copy(lightFade = v)) })
    LiveSlider("Intensity", look.lightIntensity, 0..100, { "$it%" },
        onDrag = { v -> drag(look.copy(lightIntensity = v)) }, onDone = { v -> done(look.copy(lightIntensity = v)) })
    LiveSlider("Fade in (when pressed)", look.lightInMs / 10, 0..100, { fmtMs(it * 10) },
        onDrag = { v -> draft = look.copy(lightInMs = v * 10) }, onDone = { v -> done(look.copy(lightInMs = v * 10)) })
    LiveSlider("Fade out (when let go)", look.lightOutMs / 10, 0..300, { fmtMs(it * 10) },
        onDrag = { v -> draft = look.copy(lightOutMs = v * 10) }, onDone = { v -> done(look.copy(lightOutMs = v * 10)) })
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Snappy" to (60 to 200), "Smooth" to (140 to 420), "Lingering" to (250 to 1200)).forEach { (name, ms) ->
            FilterChip(look.lightInMs == ms.first && look.lightOutMs == ms.second,
                { done(look.copy(lightInMs = ms.first, lightOutMs = ms.second)) }, { Text(name) })
        }
    }
    Text("Position also sets where the quick menu grows out from. Use − and + for single, tiny steps.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A slider that reports every move (for live preview) and saves when let go; optional − / + nudges. */
@Composable
internal fun LiveSlider(label: String, value: Int, range: IntRange, fmt: (Int) -> String, step: Boolean = false,
                       onDrag: (Int) -> Unit, onDone: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(fmt(v.toInt()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step) androidx.compose.material3.TextButton({
                val n = (v.toInt() - 1).coerceIn(range); v = n.toFloat(); onDone(n)
            }) { Text("−", style = MaterialTheme.typography.titleLarge) }
            Slider(v, { v = it; onDrag(it.toInt()) }, Modifier.weight(1f),
                valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = { onDone(v.toInt()) })
            if (step) androidx.compose.material3.TextButton({
                val n = (v.toInt() + 1).coerceIn(range); v = n.toFloat(); onDone(n)
            }) { Text("+", style = MaterialTheme.typography.titleLarge) }
        }
    }
}

private fun fmtMs(ms: Int) = when {
    ms == 0 -> "instant"
    ms < 1000 -> "$ms ms"
    else -> "%.1f s".format(ms / 1000f)
}
