package com.pluskey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.pluskey.R
import com.pluskey.model.KeyConfig
import com.pluskey.model.KeyLight
import com.pluskey.model.Store
import com.pluskey.service.KeyGlow

/** A button's light as one editable value: the Plus Key's lives in Look, every other button's on the button. */
private fun lightOf(key: KeyConfig): KeyLight {
    val c = Store.current
    return if (key.id == c.plusKeyId) KeyLight(c.look.lightOn, c.look.lightRight, c.look.lightPosK, c.look.lightKey) else key.light
}

private fun saveLight(key: KeyConfig, l: KeyLight) = Store.update { c ->
    if (key.id == c.plusKeyId) c.copy(look = c.look.copy(lightOn = l.on, lightRight = l.right, lightPosK = l.pos, lightKey = l.size))
    else c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(light = l) else it })
}

/** A small row on a button's card ("Light: right edge ▾") that opens the light's settings in a pop-up. */
@Composable
fun KeyLightRow(key: KeyConfig) {
    var open by remember { mutableStateOf(false) }
    val l = lightOf(key)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
            .clickable { open = true }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_t_sun), null, Modifier.size(18.dp),
            tint = if (l.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Light", style = MaterialTheme.typography.labelLarge)
        Text(if (l.on) (if (l.right) "Right edge" else "Left edge") else "Off", Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) KeyLightDialog(key, l) { open = false }
}

@Composable
private fun KeyLightDialog(key: KeyConfig, saved: KeyLight, close: () -> Unit) {
    var l by remember { mutableStateOf(saved) }
    val svc = com.pluskey.service.KeyService.instance
    fun spot(x: KeyLight) = KeyGlow.Spot(x.right, x.pos, x.size)
    // Show the light on the real edge while the pop-up is open, following every change.
    DisposableEffect(Unit) {
        if (saved.on) svc?.holdLight(true, spot(saved))
        onDispose { KeyGlow.draftSpot = null; svc?.holdLight(false) }
    }
    fun live(x: KeyLight) {
        l = x
        if (x.on) { KeyGlow.draftSpot = spot(x); svc?.holdLight(true, spot(x)); KeyGlow.refresh() } else svc?.holdLight(false)
    }
    fun save(x: KeyLight) { live(x); saveLight(key, x) }

    Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.heightIn(max = 640.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${key.label} light", style = MaterialTheme.typography.titleLarge)
                SwitchRow("Light up the edge when pressed", l.on) { save(l.copy(on = it)) }
                if (l.on) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        SpotPreview(spot(l))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Which side is the button on?", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(!l.right, { save(l.copy(right = false)) }, { Text("Left") })
                                FilterChip(l.right, { save(l.copy(right = true)) }, { Text("Right") })
                            }
                            OutlinedButton({ svc?.previewLight(spot(l)) }, enabled = svc != null) { Text("Flash it") }
                        }
                    }
                    LiveSlider("Position (how far down the button's middle is)", l.pos, 0..1000, { "%.1f%%".format(it / 10f) }, step = true,
                        onDrag = { live(l.copy(pos = it)) }, onDone = { save(l.copy(pos = it)) })
                    LiveSlider("Button size (length of the lit edge)", l.size, 5..400, { "%.1f%%".format(it / 10f) }, step = true,
                        onDrag = { live(l.copy(size = it)) }, onDone = { save(l.copy(size = it)) })
                    Text(
                        (if (svc == null) "Turn on button access (accessibility) to see it on the screen edge. " else "It's showing on the screen edge now. ") +
                            "Measured with the phone upright, so it stays next to the button when you turn the phone. " +
                            "Color, brightness and fade are shared by all buttons: Settings → Look.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(close, Modifier.fillMaxWidth()) { Text("Done") }
            }
        }
    }
}

/** A tiny upright phone with the light drawn where it will be. */
@Composable
private fun SpotPreview(spot: KeyGlow.Spot) {
    val look = Store.current.look
    androidx.compose.foundation.Canvas(
        Modifier.size(width = 70.dp, height = 150.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF0B0B10))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(16.dp)),
    ) {
        drawIntoCanvas { KeyGlow.paint(it.nativeCanvas, size.width, size.height, 1f, look, spot) }
    }
}
