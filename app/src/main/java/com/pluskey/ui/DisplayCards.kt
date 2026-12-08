package com.pluskey.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.AppDisplayRule
import com.pluskey.model.Store
import com.pluskey.toggles.GamingMode
import kotlinx.coroutines.launch

@Composable
fun GamingCard() {
    val cfg by Store.config.collectAsState()
    val g = cfg.gaming
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(GamingMode.on) }
    var msg by remember { mutableStateOf<String?>(null) }
    fun save(f: (com.pluskey.model.Gaming) -> com.pluskey.model.Gaming) = Store.update { it.copy(gaming = f(it.gaming)) }

    IconSection(R.drawable.ic_t_game, "Gaming mode") {
        SwitchRow("Gaming mode", on) { v ->
            scope.launch {
                val r = GamingMode.set(v)
                if (r.ok) { on = v; msg = null } else msg = r.output.ifBlank { "Needs Shizuku connected." }
            }
        }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Text("Turning it off puts everything back. There's also a Gaming mode toggle (and tile) in Toggles → Add.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Do Not Disturb", g.dnd) { v -> save { it.copy(dnd = v) } }
        SwitchRow("Screen's highest refresh rate", g.maxRefresh) { v -> save { it.copy(maxRefresh = v) } }
        SwitchRow("Clear background apps when it turns on", g.clearBackground) { v -> save { it.copy(clearBackground = v) } }
        Text("Plus Key single press while gaming", style = MaterialTheme.typography.labelLarge)
        ActionChooser(g.plusAction, Modifier.fillMaxWidth()) { a -> save { it.copy(plusAction = a) } }
        Text("\"Do nothing\" keeps your normal single press.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val refreshOptions = listOf(0 to "Normal", 60 to "60 Hz", 90 to "90 Hz", 120 to "120 Hz", -1 to "Highest")

@Composable
fun AppDisplayCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    fun set(pkg: String, r: AppDisplayRule?) =
        Store.update { c -> c.copy(appDisplay = if (r == null) c.appDisplay - pkg else c.appDisplay + (pkg to r)) }

    IconSection(R.drawable.ic_t_sun, "Per-app refresh rate & brightness") {
        Text("While one of these apps is open, the screen uses its settings; leaving it puts yours back. Needs Shizuku.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cfg.appDisplay.forEach { (pkg, r) ->
            Row(Modifier.fillMaxWidth().clickable { open = if (open == pkg) null else pkg }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(Apps.label(ctx, pkg), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                val parts = listOfNotNull(refreshOptions.firstOrNull { it.first == r.refresh && r.refresh != 0 }?.second,
                    if (r.brightness >= 0) "${r.brightness}% bright" else null)
                Text(parts.joinToString(" · ").ifEmpty { "No changes" } + if (open == pkg) "  ▴" else "  ▾",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open == pkg) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    refreshOptions.forEach { (hz, l) -> FilterChip(r.refresh == hz, { set(pkg, r.copy(refresh = hz)) }, { Text(l) }) }
                }
                SwitchRow("Set brightness", r.brightness >= 0) { v -> set(pkg, r.copy(brightness = if (v) 60 else -1)) }
                if (r.brightness >= 0) PercentSlider("Brightness", r.brightness, 0..100, "%") { v -> set(pkg, r.copy(brightness = v)) }
                TextButton({ set(pkg, null); open = null }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        }
        OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text("Add an app") }
    }
    if (picking) AppPickerDialog("Settings for…", onPick = { p ->
        picking = false
        if (p != null) { set(p, cfg.appDisplay[p] ?: AppDisplayRule(refresh = -1)); open = p }
    }, onDismiss = { picking = false })
}
