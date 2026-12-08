package com.pluskey.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** One buzz on the timeline: when it starts, how long it lasts, how strong it is (1..100). */
data class Pulse(val start: Int, val len: Int, val strength: Int)

object PulsePattern {
    /** "60@80, 40, 120@50" (buzz@strength, pause, buzz…) -> pulses on a timeline. */
    fun parse(s: String): List<Pulse> {
        val t = s.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
        var at = 0
        return buildList {
            t.forEachIndexed { i, tok ->
                val ms = tok.substringBefore('@').toIntOrNull()?.coerceIn(1, 3000) ?: return@forEachIndexed
                if (i % 2 == 0) add(Pulse(at, ms, tok.substringAfter('@', "").toIntOrNull()?.coerceIn(1, 100) ?: 100))
                at += ms
            }
        }
    }

    /** Pulses -> pattern text. Starts at the first buzz; overlaps are trimmed. */
    fun format(list: List<Pulse>): String {
        val ps = list.sortedBy { it.start }
        if (ps.isEmpty()) return ""
        val out = mutableListOf<String>()
        var t = ps.first().start
        ps.forEachIndexed { i, p ->
            if (i > 0) out += maxOf(1, p.start - t).toString()
            val start = maxOf(p.start, t)
            val next = ps.getOrNull(i + 1)?.start
            val len = (if (next != null) minOf(p.len, next - start) else p.len).coerceAtLeast(5)
            out += "$len@${p.strength}"
            t = start + len
        }
        return out.joinToString(", ")
    }
}

/**
 * Draw a vibration: tap the timeline to add a buzz, drag a buzz sideways to move it, up and down
 * for strength, drag its right edge to make it longer or shorter, long-press to remove it.
 */
@Composable
fun HapticDesigner(pattern: String, strength: Int, onChange: (String) -> Unit) {
    val ctx = LocalContext.current
    var pulses by remember { mutableStateOf(PulsePattern.parse(pattern)) }
    var span by remember { mutableStateOf(maxOf(1000, (pulses.maxOfOrNull { it.start + it.len } ?: 0) + 300)) }
    val accent = MaterialTheme.colorScheme.primary
    fun set(l: List<Pulse>) { pulses = l; onChange(PulsePattern.format(l)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var w by remember { mutableStateOf(1f) }
        var h by remember { mutableStateOf(1f) }
        fun msAt(x: Float) = (x / w * span).toInt().coerceIn(0, span)
        fun hit(x: Float): Int = pulses.indexOfFirst { p ->
            val a = p.start / span.toFloat() * w; val b = (p.start + p.len) / span.toFloat() * w
            x in (a - 10f)..(b + 10f)
        }
        Canvas(
            Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF111117))
                .pointerInput(span, pulses) {
                    detectTapGestures(
                        onTap = { o -> if (hit(o.x) < 0) set(pulses + Pulse(msAt(o.x), 60, ((1f - o.y / h) * 100).toInt().coerceIn(15, 100))) },
                        onLongPress = { o -> hit(o.x).takeIf { it >= 0 }?.let { i -> set(pulses.filterIndexed { j, _ -> j != i }) } },
                    )
                }
                .pointerInput(span, pulses.size) {
                    var idx = -1
                    var resize = false
                    detectDragGestures(
                        onDragStart = { o ->
                            idx = hit(o.x)
                            resize = idx >= 0 && pulses[idx].let { p -> o.x > (p.start + p.len) / span.toFloat() * w - 16f }
                        },
                        onDragEnd = { onChange(PulsePattern.format(pulses)) },
                    ) { change, d ->
                        if (idx < 0) return@detectDragGestures
                        change.consume()
                        val p = pulses[idx]
                        val dms = (d.x / w * span).toInt()
                        val np = if (resize) p.copy(len = (p.len + dms).coerceIn(5, 2000))
                        else p.copy(start = (p.start + dms).coerceIn(0, span - p.len),
                            strength = (p.strength - (d.y / h * 100).toInt()).coerceIn(5, 100))
                        pulses = pulses.toMutableList().also { it[idx] = np }
                    }
                },
        ) {
            w = size.width; h = size.height
            // Grid every 100 ms.
            var g = 0
            while (g <= span) {
                val x = g / span.toFloat() * size.width
                drawLine(Color(if (g % 500 == 0) 0x33FFFFFF else 0x14FFFFFF), Offset(x, 0f), Offset(x, size.height), 1f)
                g += 100
            }
            pulses.forEach { p ->
                val x = p.start / span.toFloat() * size.width
                val pw = maxOf(4f, p.len / span.toFloat() * size.width)
                val ph = p.strength / 100f * (size.height - 12f)
                drawRoundRect(accent.copy(alpha = 0.35f + 0.65f * p.strength / 100f), Offset(x, size.height - 6f - ph), Size(pw, ph),
                    CornerRadius(6f, 6f))
                drawRect(Color.White.copy(alpha = 0.6f), Offset(x + pw - 3f, size.height - 6f - ph), Size(3f, ph))
            }
        }
        Text("Tap to add · drag sideways to move, up/down for strength · drag the right edge to resize · long-press to remove",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ com.pluskey.service.Haptics.playVibe(ctx, com.pluskey.model.Vibe(pattern = PulsePattern.format(pulses), strength = strength)) },
                Modifier.weight(1f), enabled = pulses.isNotEmpty()) { Text("Play") }
            OutlinedButton({ span = if (span >= 3000) 1000 else span + 1000 }, Modifier.weight(1f)) { Text("${span / 1000.0} s") }
            OutlinedButton({ set(emptyList()) }, Modifier.weight(1f), enabled = pulses.isNotEmpty()) { Text("Clear") }
        }
    }
}
