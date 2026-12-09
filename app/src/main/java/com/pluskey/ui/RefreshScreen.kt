package com.pluskey.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.R
import com.pluskey.model.RefreshConfig
import com.pluskey.model.Store
import com.pluskey.shell.AppOps
import com.pluskey.toggles.RefreshRate
import kotlinx.coroutines.launch

private fun saveRefresh(f: (RefreshConfig) -> RefreshConfig) {
    Store.update { it.copy(refresh = f(it.refresh)) }
    RefreshRate.reset()
}

private fun hz(v: Int, zero: String) = if (v == 0) zero else "$v Hz"

/** One row of rate chips. [zero]: label for "no rate of our own", or null to leave that choice out. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RateChips(value: Int, zero: String?, onPick: (Int) -> Unit) {
    // One even segmented bar, so the choices line up the same in every section and fit at any font size.
    val all = (if (zero != null) listOf(0) else emptyList()) + RefreshRate.RATES
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().clip(shape)
        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape)) {
        all.forEachIndexed { i, v ->
            val on = value == v
            if (i > 0) Box(Modifier.width(1.dp).height(44.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)))
            Box(Modifier.weight(1f).height(44.dp)
                .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                .clickable { onPick(v) }, contentAlignment = Alignment.Center) {
                Text(if (v == 0) zero!! else "$v", maxLines = 1, softWrap = false,
                    fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

/** More → Refresh rate: a rate per app through OnePlus's display service, plus home screen / shade and lock screen. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RefreshScreen() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val r = cfg.refresh
    val route by RefreshRate.route.collectAsState()
    val apps by AppOps.apps.collectAsState()
    var standard by remember { mutableStateOf(RefreshRate.phoneStandard(ctx)) }
    LaunchedEffect(Unit) { AppOps.load(ctx); RefreshRate.probe() }

    IconSection(R.drawable.ic_t_monitor, "Refresh rate per app") {
        SwitchRow("Turn on", r.enabled) { v -> saveRefresh { it.copy(enabled = v) } }
        // 60 Hz while a video plays, independent of the per-app rates.
        var video by remember { mutableStateOf(com.pluskey.toggles.VideoRate.on) }
        val vScope = androidx.compose.runtime.rememberCoroutineScope()
        SwitchRow("60 Hz while a video plays", video) { v -> video = v; vScope.launch { com.pluskey.toggles.VideoRate.set(v) } }
        Hint("While the app in front plays a video, it drops to 60 Hz to save battery (videos don't use more), then goes " +
            "straight back when it stops or you leave. Works even with per-app rates off. Muted autoplay videos don't count. " +
            "Also a toggle on the Toggles page.")
        var feed by remember { mutableStateOf(com.pluskey.toggles.VideoRate.feedOn) }
        SwitchRow("60 Hz for Reels and video feeds", feed) { v -> feed = v; vScope.launch { com.pluskey.toggles.VideoRate.set(v, feed = true) } }
        Hint("Instagram, TikTok, YouTube Shorts, Facebook, Snapchat, X, Reddit, Threads, Pinterest and LinkedIn: while a clip " +
            "plays there, 60 Hz. Music or podcasts playing in the background don't count. With either switch on, the moment you " +
            "scroll it goes straight back to full speed so swiping stays smooth, and drops again a second after you stop. " +
            "Also a toggle on the Toggles page.")
        // Eco mode lowers every rate to its cap (only the pulled-down shade escapes it): say so plainly.
        val eco by com.pluskey.toggles.EcoMode.state.collectAsState()
        if (eco && cfg.eco.refreshCap > 0) Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Eco mode is on, so every app is capped at ${cfg.eco.refreshCap} Hz.", style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold)
            Text(if (cfg.eco.autoBelow > 0) "It turns on by itself at ${cfg.eco.autoBelow}% battery. You can change that, or the cap, on the Battery page."
                else "Its cap can be changed on the Battery page.", style = MaterialTheme.typography.bodySmall)
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            OutlinedButton({ scope.launch { com.pluskey.toggles.EcoMode.userOff(); com.pluskey.toggles.EcoMode.set(false) } }) { Text("Turn Eco mode off") }
        }
        Hint("Uses OnePlus's own display service, the same one games use to ask for their rate. It switches the " +
            "moment you open an app and goes up to 165 Hz.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            val ok = route == RefreshRate.Route.DIRECT || route == RefreshRate.Route.SHIZUKU
            Box(Modifier.size(8.dp).background(
                when { ok -> Color(0xFF4CAF50); route == RefreshRate.Route.NONE -> Color(0xFFE53935); else -> Color(0xFFFFB300) },
                CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(route.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton({ RefreshRate.probe() }) { Text("Check") }
        }
        if (!standard) Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Set the phone to Standard", style = MaterialTheme.typography.titleSmall)
            Hint("On High, the phone holds the home screen and notification shade at 120 Hz. On Standard they follow " +
                "the rates below instead. (The phone says Standard means 60 Hz; the rates here still win.)")
            FilledTonalButton({ RefreshRate.setPhoneStandard(true) { if (it) standard = true } }) { Text("Switch to Standard") }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Phone's own setting: Standard", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton({ RefreshRate.setPhoneStandard(false) { if (it) standard = false } }) {
                Text("Use High", maxLines = 1, softWrap = false)
            }
        }
    }

    IconSection(R.drawable.ic_t_speed, "Rates (Hz)") {
        Text("Apps you haven't set", style = MaterialTheme.typography.labelLarge)
        Hint("Auto lets the phone decide.")
        RateChips(r.others, "Auto") { v -> saveRefresh { it.copy(others = v) } }
        Spacer(Modifier.size(4.dp))
        SwitchRow("Own rate for the home screen and notification shade", r.systemOn) { v -> saveRefresh { it.copy(systemOn = v) } }
        if (r.systemOn) RateChips(r.systemRate, null) { v -> saveRefresh { it.copy(systemRate = v) } }
        Spacer(Modifier.size(4.dp))
        Text("Lock screen", style = MaterialTheme.typography.labelLarge)
        RateChips(r.lockRate, "Auto") { v -> saveRefresh { it.copy(lockRate = v) } }
        if (standard && r.lockRate == 0) Hint("On Standard the lock screen drops to 60 Hz unless you pick a rate here.")
    }

    val all = apps
    if (all == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    var query by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(false) }
    var onlySet by rememberSaveable { mutableStateOf(false) }
    val list = all.filter {
        (system || !it.system || it.pkg in r.apps) && (!onlySet || it.pkg in r.apps) &&
            (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
    }

    IconSection(R.drawable.ic_t_phone, "Apps") {
        Hint("Tap the rate next to an app to change it. To set nearly everything, use \"Set all shown\", then change the few you want different.")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search apps") })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
            FilterChip(onlySet, { onlySet = !onlySet }, { Text("Changed (${r.apps.size})") })
            FilterChip(system, { system = !system }, { Text("System apps") })
            Box {
                var open by remember { mutableStateOf(false) }
                FilterChip(false, { open = true }, { Text("Set all shown ▾") })
                DropdownMenu(open, { open = false }) {
                    (listOf(0) + RefreshRate.RATES).forEach { v ->
                        DropdownMenuItem({ Text(hz(v, "Default (clear)")) }, {
                            open = false
                            val pk = list.map { it.pkg }.toSet()
                            saveRefresh { c -> c.copy(apps = if (v == 0) c.apps - pk else c.apps + pk.associateWith { v }) }
                        })
                    }
                }
            }
        }
        if (list.isEmpty()) Hint("No apps match.")
        list.forEach { a ->
            val rate = r.apps[a.pkg]
            // Icons load off the main thread so the long list scrolls smoothly.
            val icon by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a.pkg) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { ctx.packageManager.getApplicationIcon(a.pkg).toBitmap(72, 72).asImageBitmap() }.getOrNull()
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val ic = icon
                if (ic != null) Image(ic, null, Modifier.size(30.dp)) else Spacer(Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Text(a.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f))
                Box {
                    var open by remember { mutableStateOf(false) }
                    val label = rate?.let { "$it Hz" } ?: "Default"
                    if (rate != null) FilledTonalButton({ open = true }) { Text(label) }
                    else OutlinedButton({ open = true }) { Text(label) }
                    DropdownMenu(open, { open = false }) {
                        (listOf(0) + RefreshRate.RATES).forEach { v ->
                            DropdownMenuItem({ Text(hz(v, "Default (${hz(r.others, "phone decides")})")) }, {
                                open = false
                                saveRefresh { c -> c.copy(apps = if (v == 0) c.apps - a.pkg else c.apps + (a.pkg to v)) }
                            })
                        }
                    }
                }
            }
        }
    }
}
