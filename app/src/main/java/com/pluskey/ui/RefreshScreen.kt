package com.pluskey.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.R
import com.pluskey.model.RefreshConfig
import com.pluskey.model.Store
import com.pluskey.shell.AppOps
import com.pluskey.toggles.RefreshRate

private fun saveRefresh(f: (RefreshConfig) -> RefreshConfig) {
    Store.update { it.copy(refresh = f(it.refresh)) }
    RefreshRate.reset()
}

/** More → Refresh rate: 60 Hz or the high rate per app, with bulk selection, plus system UI. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RefreshScreen() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val r = cfg.refresh
    val apps by AppOps.apps.collectAsState()
    LaunchedEffect(Unit) { AppOps.load(ctx) }
    val hi = "${r.high} Hz"
    fun rateName(v: Int) = when (v) { 60 -> "60 Hz"; 0 -> "Leave"; else -> hi }

    IconSection(R.drawable.ic_t_monitor, "Refresh rate per app") {
        SwitchRow("Switch refresh rate by app", r.enabled) { v -> saveRefresh { it.copy(enabled = v) } }
        Text("Uses button access to see which app is open and OnePlus's own refresh setting (through Shizuku) to change it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Every other app", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Leave as is", 60 to "60 Hz", r.high to hi).forEach { (v, l) ->
                FilterChip(r.others == v, { saveRefresh { it.copy(others = v) } }, { Text(l) })
            }
        }
        Text("High rate", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(120, 144, 165).forEach { hz ->
                FilterChip(r.high == hz, {
                    saveRefresh { c -> c.copy(high = hz, others = if (c.others == c.high) hz else c.others,
                        systemRate = if (c.systemRate == c.high) hz else c.systemRate,
                        apps = c.apps.mapValues { (_, v) -> if (v == c.high) hz else v }) }
                }, { Text("$hz Hz") })
            }
        }
    }

    IconSection(R.drawable.ic_t_home, "System UI & home screen") {
        SwitchRow("Own rate for the notification shade, lock screen and home screen", r.systemOn) { v ->
            saveRefresh { it.copy(systemOn = v) }
        }
        if (r.systemOn) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(60 to "60 Hz", r.high to hi).forEach { (v, l) ->
                FilterChip(r.systemRate == v, { saveRefresh { it.copy(systemRate = v) } }, { Text(l) })
            }
        }
    }

    val all = apps
    if (all == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    var query by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(false) }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val list = all.filter { (system || !it.system) && (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true)) }
    val selCount = list.count { selected[it.pkg] == true }

    IconSection(R.drawable.ic_t_phone, "Apps") {
        Text("Check apps, then set them. \"All but checked\" flips your selection so you can pick the few to leave out.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(false, { list.forEach { selected[it.pkg] = true } }, { Text("Select all") })
            FilterChip(false, { list.forEach { selected[it.pkg] = selected[it.pkg] != true } }, { Text("All but checked") })
            FilterChip(false, { selected.clear() }, { Text("Clear") })
        }
        Text("$selCount checked", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun apply(v: Int?) {
                val pk = list.filter { selected[it.pkg] == true }.map { it.pkg }
                saveRefresh { c -> c.copy(apps = if (v == null) c.apps - pk.toSet() else c.apps + pk.associateWith { v }) }
                selected.clear()
            }
            Button({ apply(60) }, Modifier.weight(1f), enabled = selCount > 0) { Text("60 Hz") }
            Button({ apply(r.high) }, Modifier.weight(1f), enabled = selCount > 0) { Text(hi) }
            OutlinedButton({ apply(null) }, Modifier.weight(1f), enabled = selCount > 0) { Text("Default") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search apps") })
        SwitchRow("Show system apps", system) { system = it }
        list.forEach { a ->
            val rate = r.apps[a.pkg]
            // Icons load off the main thread so the long list scrolls smoothly.
            val icon by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, a.pkg) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { ctx.packageManager.getApplicationIcon(a.pkg).toBitmap(72, 72).asImageBitmap() }.getOrNull()
                }
            }
            Row(Modifier.fillMaxWidth().clickable { selected[a.pkg] = selected[a.pkg] != true }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected[a.pkg] == true, { selected[a.pkg] = it })
                val ic = icon
                if (ic != null) Image(ic, null, Modifier.size(28.dp)) else Spacer(Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                }
                // Tap to cycle this one app: default → 60 → high → default.
                FilterChip(rate != null, {
                    val next = when (rate) { null -> 60; 60 -> r.high; else -> null }
                    saveRefresh { c -> c.copy(apps = if (next == null) c.apps - a.pkg else c.apps + (a.pkg to next)) }
                }, { Text(rate?.let { rateName(it) } ?: "Default") })
            }
        }
    }
}
