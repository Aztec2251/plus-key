package com.pluskey.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ShaderBrush

/**
 * iOS-style "liquid glass" over a picture of the screen: the panel's rounded edge bends and
 * magnifies what's behind it like a thick lens, splits colors a little at the rim, frosts the
 * middle and catches light on the top-left and bottom-right edges. Runs on the GPU (Android 13+).
 */
object LiquidGlass {
    /** The screen as it was when the quick menu was asked for, full size and a soft small copy. */
    @Volatile var full: Bitmap? = null
    @Volatile var soft: Bitmap? = null

    fun set(screen: Bitmap?, frost: Int) {
        if (screen == null || !works) { clear(); return }
        full = screen
        soft = screen.let {
            runCatching {
                val sw = if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                // Shrinking then letting the GPU stretch it back is a cheap, smooth blur.
                val f = 1 + frost.coerceIn(0, 100) / 12
                Bitmap.createScaledBitmap(sw, (sw.width / f).coerceAtLeast(1), (sw.height / f).coerceAtLeast(1), true)
            }.getOrNull()
        }
    }

    fun clear() { full = null; soft = null }

    /** False if this phone's GPU can't build the effect: the menu then uses plain glass. */
    val works: Boolean by lazy {
        Build.VERSION.SDK_INT >= 33 && runCatching { RuntimeShader(SRC) }.isSuccess
    }

    const val SRC = """
uniform shader img;
uniform float2 size;
uniform float2 origin;
uniform float2 imgScale;
uniform float radius;
uniform float bevel;
uniform float refr;
uniform float tint;

float sdf(float2 p) {
    float2 h = size * 0.5;
    float2 q = abs(p - h) - (h - float2(radius));
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

half3 at(float2 wp) { return img.eval(wp * imgScale).rgb; }

half4 main(float2 p) {
    float d = sdf(p);
    float2 g = float2(sdf(p + float2(1.0, 0.0)) - sdf(p - float2(1.0, 0.0)),
                      sdf(p + float2(0.0, 1.0)) - sdf(p - float2(0.0, 1.0)));
    float2 n = g / max(length(g), 0.0001);              // points out of the panel
    float depth = clamp(-d / bevel, 0.0, 1.0);          // 0 at the edge, 1 past the bevel
    float k = 1.0 - depth;
    float curve = 1.0 - sqrt(max(1.0 - k * k, 0.0));    // round glass edge profile
    float2 wp = origin + p - n * curve * refr;       // look inward: the edge magnifies
    float ca = curve * 3.0;                             // a little color split at the rim
    half3 c = half3(at(wp + n * ca).r, at(wp).g, at(wp - n * ca).b);
    c = mix(c, half3(1.0), 0.05 + 0.10 * curve);        // milky toward the rim
    c *= half(1.0 - tint);
    float rim = pow(k, 5.0);
    float lightA = clamp(dot(n, normalize(float2(-0.6, -1.0))), 0.0, 1.0);
    float lightB = clamp(dot(n, normalize(float2(0.6, 1.0))), 0.0, 1.0);
    c += half3(rim * (0.7 * lightA + 0.3 * lightB));
    c += half3(0.10 * pow(k, 14.0));                    // thin bright outline
    return half4(c, 1.0);
}
"""
}

/**
 * Draws liquid glass behind this element. [originInWindow] is where it sits on screen, [windowWidth]
 * the full window width in px (to line the screen picture up).
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun Modifier.liquidGlass(
    soft: Bitmap, originX: Float, originY: Float, windowWidth: Float, windowHeight: Float,
    radiusPx: Float, bevelPx: Float, refractPx: Float, tint: Float,
): Modifier = drawWithCache {
    val shader = RuntimeShader(LiquidGlass.SRC)
    shader.setInputShader("img", BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
    shader.setFloatUniform("size", size.width, size.height)
    shader.setFloatUniform("origin", originX, originY)
    shader.setFloatUniform("imgScale", soft.width / windowWidth, soft.height / windowHeight)
    shader.setFloatUniform("radius", radiusPx.coerceAtMost(minOf(size.width, size.height) / 2f))
    shader.setFloatUniform("bevel", bevelPx)
    shader.setFloatUniform("refr", refractPx)
    shader.setFloatUniform("tint", tint)
    val brush = ShaderBrush(shader)
    onDrawBehind { drawRect(brush) }
}
