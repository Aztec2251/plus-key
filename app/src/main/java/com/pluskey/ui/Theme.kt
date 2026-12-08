package com.pluskey.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pluskey.model.Look
import com.pluskey.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

val LocalLook = staticCompositionLocalOf { Look() }

/** Dark theme with the chosen accent; white text everywhere unless something says otherwise. */
@Composable
fun PlusTheme(content: @Composable () -> Unit) {
    val cfg by Store.config.collectAsState()
    val look = cfg.look
    val accent = Color(look.accent)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent, onPrimary = if (accent.luminance() > 0.55f) Color.Black else Color.White,
            secondaryContainer = accent.copy(alpha = 0.30f), onSecondaryContainer = Color.White,
            background = Color(look.base), surface = Color(0xFF14141A), onSurface = Color.White, onBackground = Color.White,
            onSurfaceVariant = Color.White.copy(alpha = 0.72f),
            surfaceVariant = Color(0x1FFFFFFF), surfaceContainerHigh = Color(0xFF1C1C24),
            surfaceContainer = Color(0xFF1A1A20), outline = Color(0x66FFFFFF), outlineVariant = Color(0x33FFFFFF),
        ),
    ) {
        CompositionLocalProvider(LocalLook provides look, LocalContentColor provides Color.White, content = content)
    }
}

/** Full-screen background: your picture (dimmed / blurred) or the soft colored lights. */
@Composable
fun Backdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, look.image) {
        value = if (look.image.isEmpty()) null else withContext(Dispatchers.IO) {
            runCatching {
                val f = File(look.image)
                val dm = ctx.resources.displayMetrics
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var sample = 1
                while (o.outWidth / (sample * 2) >= dm.widthPixels && o.outHeight / (sample * 2) >= dm.heightPixels) sample *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.fillMaxSize().background(Color(look.base))) {
        val i = img
        if (i != null) {
            Image(i, null, Modifier.fillMaxSize().then(if (look.imageBlur > 0) Modifier.blur(look.imageBlur.dp) else Modifier),
                contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = look.imageDim / 100f)))
        } else {
            Box(Modifier.fillMaxSize().glassBackdrop(look))
        }
        CompositionLocalProvider(LocalContentColor provides Color.White) { content() }
    }
}
