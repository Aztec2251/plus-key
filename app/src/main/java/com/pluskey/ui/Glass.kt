package com.pluskey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/*
 * "Liquid glass": frosted, see-through panels with a bright rim on a softly lit background.
 * Everything is plain gradients drawn once per size (no live blur), so scrolling stays smooth.
 */

/** Frosted panel: translucent fill, a sheen across the top-left, and a light-catching rim. */
fun Modifier.glass(shape: Shape, base: Color = Color.Transparent, strength: Float = 1f): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val fill = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.11f * strength), Color.White.copy(alpha = 0.035f * strength)))
    val sheen = Brush.linearGradient(
        listOf(Color.White.copy(alpha = 0.09f * strength), Color.Transparent),
        start = Offset.Zero, end = Offset(size.width * 0.55f, size.height * 0.9f),
    )
    val rim = Brush.linearGradient(
        listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.16f)),
        start = Offset.Zero, end = Offset(size.width, size.height),
    )
    val stroke = Stroke(1.dp.toPx())
    onDrawBehind {
        if (base != Color.Transparent) drawOutline(outline, base)
        drawOutline(outline, fill)
        drawOutline(outline, sheen)
        drawOutline(outline, rim, style = stroke)
    }
}

/** Soft colored lights behind the glass, from the chosen look. */
fun Modifier.glassBackdrop(look: com.pluskey.model.Look): Modifier = drawWithCache {
    val w = size.width; val h = size.height
    val k = look.glowStrength.coerceIn(0, 100) / 100f
    fun blob(c: Long, x: Float, y: Float, r: Float) =
        Brush.radialGradient(listOf(Color(c).copy(alpha = k), Color.Transparent), center = Offset(x, y), radius = r)
    val g = look.glow + List(3) { 0xFF000000 }
    val a = blob(g[0], w * 0.1f, h * 0.08f, w * 0.95f)
    val b = blob(g[1], w * 1.0f, h * 0.45f, w * 1.0f)
    val c = blob(g[2], w * 0.15f, h * 0.95f, w * 0.9f)
    onDrawBehind {
        drawRect(Color(look.base))
        drawRect(a); drawRect(b); drawRect(c)
    }
}

/**
 * Replaces Material's Card everywhere in the app with a glass panel. A container color other than
 * the default is kept as a faint tint (e.g. the terminal's output cards).
 */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    colors: CardColors? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = colors?.containerColor
    // A dark layer under the frosted glass keeps text readable on bright backgrounds.
    val dark = Color(0xFF0B0B10).copy(alpha = LocalLook.current.panel.coerceIn(0, 100) / 100f)
    val tint = if (c == null || c == MaterialTheme.colorScheme.surfaceVariant || c == Color.Unspecified) dark
        else c.copy(alpha = maxOf(0.6f, dark.alpha))
    Column(Modifier.clip(shape).glass(shape, tint).then(modifier), content = content)
}
