package com.pluskey.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.service.KeyService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A glass popup over whatever is on screen (works on the lock screen too) that asks the user to
 * pick one option. Used by the Plus Key quick menu (grid of icons) and the flow "Ask me" block.
 */
class ChoiceActivity : ComponentActivity() {
    /** One choice: label, optional second line, optional icon ("app:<package>" or "res:<drawable id>"). */
    data class Option(val label: String, val sub: String = "", val icon: String = "")

    companion object {
        private val pending = ConcurrentHashMap<Int, CompletableDeferred<Int?>>()
        private val ids = AtomicInteger()

        suspend fun ask(ctx: Context, title: String, options: List<String>, timeoutMs: Long = 60_000): Int? =
            askRich(ctx, title, options.map { Option(it) }, grid = false, timeoutMs = timeoutMs)

        /** Shows the popup and waits for a choice: its index, or null if dismissed or timed out. */
        suspend fun askRich(ctx: Context, title: String, options: List<Option>, grid: Boolean, timeoutMs: Long = 60_000): Int? {
            val id = ids.incrementAndGet()
            val d = CompletableDeferred<Int?>()
            pending[id] = d
            val i = Intent(ctx, ChoiceActivity::class.java)
                .putExtra("id", id).putExtra("title", title).putExtra("grid", grid)
                .putExtra("options", options.map { it.label }.toTypedArray())
                .putExtra("subs", options.map { it.sub }.toTypedArray())
                .putExtra("icons", options.map { it.icon }.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            val svc = KeyService.instance
            if (svc != null) svc.startIntent(i) else ctx.startActivity(i)
            return try { withTimeoutOrNull(timeoutMs) { d.await() } } finally { pending.remove(id) }
        }
    }

    private var id = 0
    private var answered = false

    private fun answer(v: Int?) {
        if (!answered) { answered = true; pending[id]?.complete(v) }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        id = intent.getIntExtra("id", 0)
        val title = intent.getStringExtra("title").orEmpty()
        val grid = intent.getBooleanExtra("grid", false)
        val labels = intent.getStringArrayExtra("options")?.toList().orEmpty()
        val subs = intent.getStringArrayExtra("subs")?.toList().orEmpty()
        val icons = intent.getStringArrayExtra("icons")?.toList().orEmpty()
        val options = labels.mapIndexed { i, l -> Option(l, subs.getOrElse(i) { "" }, icons.getOrElse(i) { "" }) }
        setContent { PlusTheme { Popup(title, options, grid) } }
    }

    @Composable
    private fun Popup(title: String, options: List<Option>, grid: Boolean) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
                .clickable(remember { MutableInteractionSource() }, null) { answer(null) }
                .safeDrawingPadding().padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(shown, enter = fadeIn() + scaleIn(initialScale = 0.9f, transformOrigin = TransformOrigin.Center)) {
                val shape = RoundedCornerShape(30.dp)
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 620.dp).clip(shape)
                        .glass(shape, Color(0xF0111117))
                        .clickable(remember { MutableInteractionSource() }, null) {} // taps inside don't close it
                        .padding(18.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton({ answer(null) }) { Text("Close") }
                    }
                    Spacer(Modifier.size(8.dp))
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (grid) options.indices.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { i -> Tile(options[i], Modifier.weight(1f)) { answer(i) } }
                                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        } else options.forEachIndexed { i, o -> RowItem(o) { answer(i) } }
                    }
                }
            }
        }
    }

    @Composable
    private fun OptionIcon(spec: String, size: Int) {
        val app = remember(spec) {
            if (!spec.startsWith("app:")) null
            else runCatching { packageManager.getApplicationIcon(spec.removePrefix("app:")).toBitmap(128, 128).asImageBitmap() }.getOrNull()
        }
        val res = spec.removePrefix("res:").toIntOrNull()
        when {
            app != null -> Image(app as ImageBitmap, null, Modifier.size((size + 8).dp))
            spec.startsWith("res:") && res != null ->
                Icon(painterResource(res), null, Modifier.size(size.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }

    @Composable
    private fun Tile(o: Option, modifier: Modifier, onClick: () -> Unit) {
        val shape = RoundedCornerShape(22.dp)
        Column(
            modifier.clip(shape).glass(shape, Color(0x330B0B10)).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { OptionIcon(o.icon, 28) }
            Text(o.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            if (o.sub.isNotEmpty()) Text(o.sub, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary, maxLines = 1)
        }
    }

    @Composable
    private fun RowItem(o: Option, onClick: () -> Unit) {
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier.fillMaxWidth().clip(shape).glass(shape, Color(0x330B0B10)).clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (o.icon.isNotEmpty()) { OptionIcon(o.icon, 24); Spacer(Modifier.width(14.dp)) }
            Column(Modifier.weight(1f)) {
                Text(o.label, style = MaterialTheme.typography.bodyLarge)
                if (o.sub.isNotEmpty()) Text(o.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) answer(null) // left without choosing
    }
}
