package com.pluskey.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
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
import kotlinx.coroutines.launch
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
        /** The full request, by id: the shell can only pass the id when it opens the popup. */
        private val requests = ConcurrentHashMap<Int, Intent>()
        private val ids = AtomicInteger()

        suspend fun ask(ctx: Context, title: String, options: List<String>, timeoutMs: Long = 60_000): Int? =
            askRich(ctx, title, options.map { Option(it) }, grid = false, timeoutMs = timeoutMs)

        /** Shows the popup and waits for a choice: its index, or null if dismissed or timed out. */
        suspend fun askRich(ctx: Context, title: String, options: List<Option>, grid: Boolean, timeoutMs: Long = 60_000, fromButton: Boolean = false, big: Boolean = false): Int? {
            val id = ids.incrementAndGet()
            val d = CompletableDeferred<Int?>()
            pending[id] = d
            val i = Intent(ctx, ChoiceActivity::class.java)
                .putExtra("id", id).putExtra("title", title).putExtra("grid", grid).putExtra("fromButton", fromButton).putExtra("big", big)
                .putExtra("options", options.map { it.label }.toTypedArray())
                .putExtra("subs", options.map { it.sub }.toTypedArray())
                .putExtra("icons", options.map { it.icon }.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            requests[id] = i
            val svc = KeyService.instance
            when {
                svc != null -> svc.startIntent(i)
                // Without accessibility, Android doesn't let an app open a screen from the background, but the shell may.
                com.pluskey.shell.ShizukuBridge.service != null -> com.pluskey.shell.ShizukuBridge.execAsync(
                    "am start -n ${ctx.packageName}/com.pluskey.ui.ChoiceShell --ei id $id -f 0x10810000")
                else -> ctx.startActivity(i)
            }
            return try { withTimeoutOrNull(timeoutMs) { d.await() } } finally { pending.remove(id); requests.remove(id) }
        }
    }

    private var id = 0
    private var answered = false
    private var fromButton = false
    private var big = false
    /** Set to false to play the glass panel's exit animation before the window goes. */
    private val visible = mutableStateOf(true)

    private fun answer(v: Int?) {
        if (!answered) { answered = true; pending[id]?.complete(v) }
        if (isFinishing) return
        if (visible.value && !isChangingConfigurations && hasWindowFocus()) {
            visible.value = false // fade only the panel; finish once it has gone
            window.decorView.postDelayed({ closeNow() }, 250)
        } else closeNow()
    }

    private fun closeNow() {
        if (isFinishing) return
        finish()
        // No window animation: the screen behind must stay perfectly still, only the panel moves.
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        enableEdgeToEdge()
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        if (LiquidGlass.full == null && android.os.Build.VERSION.SDK_INT >= 31) {
            // No picture of the screen: let the system blur whatever is behind instead.
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = 50 }
        }
        id = intent.getIntExtra("id", 0)
        // Opened by the shell with just the id: the rest of the request is kept here.
        val req = requests[id] ?: intent
        if (!pending.containsKey(id)) { finish(); return }
        fromButton = req.getBooleanExtra("fromButton", false)
        big = req.getBooleanExtra("big", false)
        val title = req.getStringExtra("title").orEmpty()
        val grid = req.getBooleanExtra("grid", false)
        val labels = req.getStringArrayExtra("options")?.toList().orEmpty()
        val subs = req.getStringArrayExtra("subs")?.toList().orEmpty()
        val icons = req.getStringArrayExtra("icons")?.toList().orEmpty()
        val options = labels.mapIndexed { i, l -> Option(l, subs.getOrElse(i) { "" }, icons.getOrElse(i) { "" }) }
        if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        setContent { PlusTheme { Popup(title, options, grid) } }
    }

    @Composable
    private fun Popup(title: String, options: List<Option>, grid: Boolean) {
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val shown = appeared && visible.value
        val scrim by androidx.compose.animation.core.animateFloatAsState(if (shown) 1f else 0f,
            androidx.compose.animation.core.tween(160), label = "scrim")
        val look = LocalLook.current
        val full = LiquidGlass.full
        val soft = LiquidGlass.soft
        val liquid = full != null && soft != null && LiquidGlass.works
        var win by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
        var panelPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.85f), offset = androidx.compose.ui.geometry.Offset(0f, 1.5f), blurRadius = 10f)

        Box(Modifier.fillMaxSize().onSizeChanged { win = it }) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrim * (if (liquid) 0.22f else 0.35f)))
                    .clickable(remember { MutableInteractionSource() }, null) { answer(null) }
                    .safeDrawingPadding().padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                val pop = remember { androidx.compose.animation.core.Animatable(0f) }
                val popY = remember { androidx.compose.animation.core.Animatable(0f) }
                LaunchedEffect(shown) {
                    // Like the ColorOS sidebar: a tall thin pill at the edge first (height leads), which then
                    // widens into the panel and settles with one small, soft overshoot.
                    if (shown) {
                        launch { popY.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 520f)) }
                        pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.74f, stiffness = 300f))
                    } else {
                        val out = androidx.compose.animation.core.tween<Float>(200, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                        launch { popY.animateTo(0f, androidx.compose.animation.core.tween(200, delayMillis = 40,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
                        pop.animateTo(0f, out)
                    }
                }
                var panelSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
                Box(
                    Modifier
                        // Measured before the scale is applied, so the glass always lines up with the real screen.
                        .onGloballyPositioned { panelPos = it.positionInWindow(); panelSize = it.size }
                        .graphicsLayer {
                            val v = pop.value
                            val vy = popY.value
                            if (fromButton && panelSize.width > 0) {
                                // Grow out of the Plus Key on the left edge, and shrink back into it.
                                scaleX = 0.12f + 0.88f * v; scaleY = 0.3f + 0.7f * vy
                                transformOrigin = TransformOrigin(-panelPos.x / panelSize.width,
                                    (win.height * com.pluskey.service.KeyGlow.keyY(look) - panelPos.y) / panelSize.height)
                            } else {
                                scaleX = 0.9f + 0.1f * v; scaleY = 0.9f + 0.1f * vy
                            }
                            alpha = (v * 2.2f).coerceIn(0f, 1f)
                        },
                ) {
                    val shape = RoundedCornerShape(34.dp)
                    val glassMod = if (liquid && win.width > 0) with(density) {
                        Modifier.liquidGlass(soft!!, panelPos.x, panelPos.y, win.width.toFloat(), win.height.toFloat(),
                            radiusPx = 34.dp.toPx(), bevelPx = 26.dp.toPx(),
                            refractPx = (look.menuBend.coerceIn(0, 100) / 100f) * 42.dp.toPx(),
                            tint = 0.25f + look.menuTint.coerceIn(0, 80) / 100f * 0.6f)
                    } else Modifier.glass(shape, Color(0x99111117))
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(shadow = shadow),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 620.dp)
                                .clip(shape).then(glassMod)
                                .clickable(remember { MutableInteractionSource() }, null) {} // taps inside don't close it
                                .padding(20.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(title, style = MaterialTheme.typography.titleLarge.copy(shadow = shadow), fontWeight = FontWeight.SemiBold,
                                    color = Color.White, modifier = Modifier.weight(1f))
                                TextButton({ answer(null) }) { Text("Close", style = MaterialTheme.typography.labelLarge.copy(shadow = shadow)) }
                            }
                            Spacer(Modifier.size(8.dp))
                            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (grid) options.indices.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        row.forEach { i -> Tile(options[i], Modifier.weight(1f), shadow) { answer(i) } }
                                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                } else options.forEachIndexed { i, o -> RowItem(o, shadow) { answer(i) } }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun OptionIcon(spec: String, size: Int) {
        val res0 = spec.removePrefix("res:").toIntOrNull()
        if (spec.startsWith("res:") && res0 != null) {
            // App icons bring their own background; ours get a solid accent badge so they stand out on glass.
            Box(Modifier.size((size + 14).dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(painterResource(res0), null, Modifier.size((size - 4).dp), tint = Color.White)
            }
            return
        }
        val app = remember(spec) {
            if (!spec.startsWith("app:")) null
            else runCatching { packageManager.getApplicationIcon(spec.removePrefix("app:")).toBitmap(128, 128).asImageBitmap() }.getOrNull()
        }
        val res = spec.removePrefix("res:").toIntOrNull()
        when {
            app != null -> Image(app as ImageBitmap, null, Modifier.size((size + 14).dp))
            spec.startsWith("res:") && res != null ->
                Icon(painterResource(res), null, Modifier.size(size.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }

    @Composable
    private fun Tile(o: Option, modifier: Modifier, shadow: androidx.compose.ui.graphics.Shadow, onClick: () -> Unit) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            modifier.clip(shape).background(Color(0xD916161C)).glass(shape, Color(0x0FFFFFFF), strength = 0.9f).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { OptionIcon(o.icon, 32) }
            Text(o.label, style = MaterialTheme.typography.labelLarge.copy(shadow = shadow, fontWeight = FontWeight.SemiBold),
                color = Color.White, textAlign = TextAlign.Center, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (o.sub.isNotEmpty()) Text(o.sub, style = MaterialTheme.typography.labelSmall.copy(shadow = shadow),
                color = MaterialTheme.colorScheme.primary, maxLines = 1)
        }
    }

    @Composable
    private fun RowItem(o: Option, shadow: androidx.compose.ui.graphics.Shadow, onClick: () -> Unit) {
        val shape = RoundedCornerShape(20.dp)
        Row(
            Modifier.fillMaxWidth().clip(shape).background(Color(0xD916161C)).glass(shape, Color(0x0FFFFFFF), strength = 0.9f).clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = if (big) 22.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (o.icon.isNotEmpty()) { OptionIcon(o.icon, if (big) 32 else 24); Spacer(Modifier.width(16.dp)) }
            Column(Modifier.weight(1f)) {
                Text(o.label, style = (if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge).copy(shadow = shadow, fontWeight = FontWeight.Medium), color = Color.White)
                if (o.sub.isNotEmpty()) Text(o.sub, style = MaterialTheme.typography.bodySmall.copy(shadow = shadow), color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) LiquidGlass.clear()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) answer(null) // left without choosing
    }
}
