package com.pluskey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.HapticStyle
import com.pluskey.model.Haptics as HapticsCfg
import com.pluskey.model.Store
import com.pluskey.service.Haptics

/** Card with an icon in its title. */
@Composable
fun IconSection(icon: Int, title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HapticsCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val h = cfg.haptics
    fun save(f: (HapticsCfg) -> HapticsCfg) = Store.update { it.copy(haptics = f(it.haptics)) }

    IconSection(R.drawable.ic_t_vibration, "Vibration") {
        Text("Feel", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HapticStyle.entries.forEach { s ->
                FilterChip(h.style == s, {
                    save { it.copy(style = s) }
                    Haptics.play(ctx, s, h.strength, h.lengthMs)
                }, { Text(s.label) })
            }
        }
        PercentSlider("Strength", h.strength, 1..100, "%") { v ->
            save { it.copy(strength = v) }
            Haptics.play(ctx, h.style, v, h.lengthMs)
        }
        if (h.style == HapticStyle.BUZZ) PercentSlider("Length", h.lengthMs, 10..500, " ms") { v ->
            save { it.copy(lengthMs = v) }
            Haptics.play(ctx, h.style, h.strength, v)
        }
        Text("Vibrate when", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        SwitchRow("A Plus Key or button rule runs", cfg.vibrate) { v -> Store.update { it.copy(vibrate = v) } }
        SwitchRow("A Quick Settings tile is tapped", h.onTile) { v -> save { it.copy(onTile = v) } }
        SwitchRow("A flow starts on its own", h.onFlow) { v -> save { it.copy(onFlow = v) } }
        OutlinedButton({ Haptics.play(ctx) }, Modifier.fillMaxWidth()) { Text("Test") }
        Text("Strength works best with Tick, Click, Heavy and Double, which use the phone's precise haptic effects.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun PercentSlider(label: String, value: Int, range: IntRange, unit: String, onSet: (Int) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text("${v.toInt()}$unit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(v, { v = it }, valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = { onSet(v.toInt()) })
    }
}
