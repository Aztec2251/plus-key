package com.pluskey.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.HapticStyle
import com.pluskey.model.Vibe
import com.pluskey.service.Haptics

/** Vibration icon for a key rule: lit when the rule has its own vibration. */
@Composable
fun VibeButton(title: String, vibe: Vibe?, onSave: (Vibe?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) {
        Icon(painterResource(R.drawable.ic_t_vibration), "Vibration", Modifier.size(20.dp),
            tint = if (vibe != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) VibeDialog(title, vibe, onDismiss = { open = false }) { onSave(it); open = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VibeDialog(title: String, initial: Vibe?, onDismiss: () -> Unit, onSave: (Vibe?) -> Unit) {
    val ctx = LocalContext.current
    var custom by remember { mutableStateOf(initial != null) }
    var v by remember { mutableStateOf(initial ?: Vibe()) }
    var usePattern by remember { mutableStateOf((initial?.pattern ?: "").isNotBlank()) }
    val patternOk = !usePattern || Haptics.parsePattern(v.pattern) != null
    fun current() = v.copy(pattern = if (usePattern) v.pattern else "")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SwitchRow("Its own vibration", custom) { custom = it }
                if (!custom) {
                    Text("Uses the general vibration from Settings.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    SwitchRow("Vibrate on this press", v.on) { v = v.copy(on = it) }
                    if (v.on) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HapticStyle.entries.forEach { s ->
                                FilterChip(!usePattern && v.style == s, {
                                    usePattern = false; v = v.copy(style = s)
                                    Haptics.play(ctx, s, v.strength)
                                }, { Text(s.label) })
                            }
                            FilterChip(usePattern, { usePattern = true }, { Text("Pattern") })
                        }
                        PercentSlider("Strength", v.strength, 1..100, "%") { s -> v = v.copy(strength = s) }
                        if (usePattern) {
                            var draw by remember { mutableStateOf(true) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(draw, { draw = true }, { Text("Draw") })
                                FilterChip(!draw, { draw = false }, { Text("Type") })
                            }
                            if (draw) HapticDesigner(v.pattern, v.strength) { p -> v = v.copy(pattern = p) }
                            else OutlinedTextField(v.pattern, { v = v.copy(pattern = it) }, Modifier.fillMaxWidth(),
                                label = { Text("Pattern (ms)") }, placeholder = { Text("40, 80, 40, 80, 150") },
                                singleLine = true, isError = !patternOk,
                                supportingText = { Text("Buzz, pause, buzz… in ms. Add @strength to a buzz: 60@40") })
                        }
                        OutlinedButton({ Haptics.playVibe(ctx, current()) }, Modifier.fillMaxWidth(), enabled = patternOk) { Text("Test") }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(if (custom) current() else null) }, enabled = !custom || patternOk) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
