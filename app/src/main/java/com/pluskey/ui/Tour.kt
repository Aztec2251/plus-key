package com.pluskey.ui

import android.content.Context
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.pluskey.Announcements
import com.pluskey.Updater
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Where each named card, row or button is on screen (root coordinates), for the tour to point at. */
object TourSpots {
    val rects = mutableStateMapOf<String, Rect>()
}

/** Marks a card or button the tour can point at. Named like the anchors: "card:Title", "menu:button", "menu:Feedback". */
fun Modifier.tourSpot(id: String): Modifier = composed {
    DisposableEffect(id) { onDispose { TourSpots.rects.remove(id) } }
    this.onGloballyPositioned { TourSpots.rects[id] = it.boundsInRoot() }
}

/**
 * A short tour with arrows. It opens once for everyone (the first time this version runs, even for people who
 * already had the app), and again from the menu. Next moves on, Show later brings it back the next time the app
 * opens, and Skip all turns it off unless [VERSION] goes up.
 */
object Tour {
    /** Raise this to show the tour to everyone again. */
    const val VERSION = 2

    /** Whether the tour is running. Set on launch when it's wanted, or from the menu. */
    var open by mutableStateOf(false)
    var index by mutableIntStateOf(0)
    /** Asks the main screen to open (true) or close (false) the menu. Taken and cleared there. */
    var menuRequest by mutableStateOf<Boolean?>(null)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tour", Context.MODE_PRIVATE)

    fun wanted(ctx: Context) = prefs(ctx).getInt("done", 0) < VERSION

    /** Called on launch: starts the tour if it hasn't been finished or skipped for this version. */
    fun maybeOpen(ctx: Context) { if (wanted(ctx)) { index = 0; open = true } }

    /** From the menu: always starts it, from the first step. */
    fun replay() { index = 0; open = true }

    fun finish(ctx: Context) {
        prefs(ctx).edit().putInt("done", VERSION).apply()
        open = false
        menuRequest = false
    }

    /** Hides it for this time only; it opens again on the next launch. */
    fun later() { open = false; menuRequest = false }

    /**
     * One step. [page] opens that page, [target] is the card or button to point at (none = the card sits in the middle),
     * and [menu] opens or closes the menu first.
     */
    class Step(val title: String, val body: String, val page: Page? = null, val target: String? = null, val menu: Boolean? = null)

    val steps = listOf(
        Step("Welcome to PlusKey",
            "A quick tour of the main parts, about a minute. Tap Next to go on, or skip any step. " +
                "Show later brings the tour back the next time you open the app. Skip all turns it off."),
        Step("Your Plus Key",
            "This card is your Plus Key. It shows what each press does. The Light row at the top sets the glow on the " +
                "screen edge when you press it.",
            page = Page.PLUSKEY, target = "card:Plus Key"),
        Step("Your other buttons",
            "Any other button you add gets its own card with the same options, including its own light."),
        Step("The quick menu",
            "Map a press to Quick menu and a menu pops out with your toggles and apps. Each app can have its own menu."),
        Step("Toggles",
            "Toggles are switches for things like Wi-Fi, sound, or your own commands. Tap New toggle to make one, and it " +
                "can get a Quick Settings tile.",
            page = Page.TOGGLES),
        Step("Flows",
            "Flows do things automatically. When something happens, like a time, an app opening, or the battery getting low, " +
                "they run the steps you choose. Each step has its own Test button.",
            page = Page.FLOWS),
        Step("Battery",
            "See each charge, how fast the battery drains with the screen on and off, and how its health changes over time.",
            page = Page.BATTERY),
        Step("Refresh rate",
            "Refresh rate is how often the screen updates. Higher is smoother but uses more battery. The first card turns it " +
                "on or off. Its switches also drop the screen to 60 Hz while a video or a Reels clip plays, to save battery.",
            page = Page.REFRESH, target = "card:Refresh rate per app"),
        Step("Default rates",
            "Rates (Hz) sets the rate for apps you haven't picked. Auto lets the phone decide. The home screen and lock screen " +
                "can have their own.",
            target = "card:Rates (Hz)"),
        Step("Rate for each app",
            "Search for an app and tap its rate to change it. Set all shown changes many at once. Nothing changes unless you pick it.",
            target = "card:Apps"),
        Step("The menu",
            "Everything else is in the menu (☰), top right: Refresh rate, Settings, Status bar icons, App management, and more.",
            target = "menu:button"),
        Step("Feedback",
            "Feedback opens an email with your version and phone already filled in. Tour in this menu plays this again any time.",
            target = "menu:Feedback", menu = true),
        Step("Settings",
            "Settings → Look sets the colors, and the Button light style for every button. Backups are in Settings too.",
            page = Page.SETTINGS, target = "card:Button light", menu = false),
        Step("You're set",
            "Thanks for trying PlusKey! You can open this tour again from the menu → Tour."),
    )
}

/** The tour: dims everything except the part it's explaining, draws an arrow to it, and opens pages and the menu as it goes.
 *  Waits while an update or an announcement is showing, so they never stack. */
@Composable
fun TourOverlay() {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val updatePrompt by Updater.prompt.collectAsState()
    val announcement by Announcements.current.collectAsState()
    val open = Tour.open && !updatePrompt && announcement == null
    val i = Tour.index.coerceIn(0, Tour.steps.lastIndex)
    val step = Tour.steps[i]
    val last = i == Tour.steps.lastIndex

    var origin by remember { mutableStateOf(Offset.Zero) }
    var viewSize by remember { mutableStateOf(Size.Zero) }
    var card by remember { mutableStateOf<Rect?>(null) }
    val topLimit = with(density) { 170.dp.toPx() }
    val bottomLimit = with(density) { 300.dp.toPx() }

    // Each step: open its page or menu, then bring its target into view.
    LaunchedEffect(open, i) {
        if (!open) return@LaunchedEffect
        val s = Tour.steps[i]
        s.page?.let { Nav.go(it) }
        if (s.page != null || s.menu != null) delay(350)
        s.menu?.let { Tour.menuRequest = it }
        val name = s.target
        if (name != null && !name.startsWith("menu:") && s.menu != true) {
            var waited = 0L
            while (TourSpots.rects[name] == null && waited < 3000) { delay(100); waited += 100 }
            val r = TourSpots.rects[name]
            if (r != null && viewSize.height > 0f && (r.top < origin.y + topLimit || r.bottom > origin.y + viewSize.height - bottomLimit)) {
                Nav.scroll?.animateScrollBy(r.top - origin.y - topLimit, tween(400))
            }
        }
    }

    if (!open) return
    val pad = with(density) { 8.dp.toPx() }
    val raw = step.target?.let { TourSpots.rects[it] }
    val hole: Rect? = raw?.let {
        Rect(it.left - origin.x - pad, it.top - origin.y - pad, it.right - origin.x + pad, it.bottom - origin.y + pad)
    }?.takeIf { it.bottom > 0f && it.top < viewSize.height && viewSize.height > 0f }
    val cardAtBottom = hole == null || hole.center.y < viewSize.height / 2f
    val line = MaterialTheme.colorScheme.primary

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned {
                origin = it.boundsInRoot().topLeft
                viewSize = Size(it.size.width.toFloat(), it.size.height.toFloat())
            }
            // Taps on the dimmed part do nothing: the buttons on the card are the only way on.
            .clickable(remember { MutableInteractionSource() }, null) {},
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val dim = Color.Black.copy(alpha = 0.66f)
            val w = size.width
            val h = size.height
            val hl = hole
            if (hl == null) drawRect(dim)
            else {
                val top = hl.top.coerceIn(0f, h)
                val bottom = hl.bottom.coerceIn(0f, h)
                val left = hl.left.coerceIn(0f, w)
                val right = hl.right.coerceIn(0f, w)
                drawRect(dim, Offset(0f, 0f), Size(w, top))
                drawRect(dim, Offset(0f, bottom), Size(w, h - bottom))
                drawRect(dim, Offset(0f, top), Size(left, bottom - top))
                drawRect(dim, Offset(right, top), Size(w - right, bottom - top))
                drawRoundRect(line, Offset(left, top), Size(right - left, bottom - top), CornerRadius(20.dp.toPx()),
                    style = Stroke(3.dp.toPx()))
                val c = card
                if (c != null) {
                    // An arrow from the card to the highlighted part.
                    val x = hl.center.x.coerceIn(c.left + 24.dp.toPx(), c.right - 24.dp.toPx())
                    val hx = hl.center.x.coerceIn(hl.left, hl.right)
                    val start = if (cardAtBottom) Offset(x, c.top) else Offset(x, c.bottom)
                    val end = if (cardAtBottom) Offset(hx, hl.bottom + 6.dp.toPx()) else Offset(hx, hl.top - 6.dp.toPx())
                    val dx = end.x - start.x
                    val dy = end.y - start.y
                    val len = hypot(dx, dy).coerceAtLeast(1f)
                    val bx = -dx / len
                    val by = -dy / len
                    val head = 16.dp.toPx()
                    fun wing(a: Float): Offset = Offset(
                        end.x + (bx * cos(a) - by * sin(a)) * head,
                        end.y + (bx * sin(a) + by * cos(a)) * head,
                    )
                    val stroke = 3.dp.toPx()
                    drawLine(line, start, end, strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(line, end, wing(0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(line, end, wing(-0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
        }

        Surface(
            Modifier
                .align(if (hole == null) Alignment.Center else if (cardAtBottom) Alignment.BottomCenter else Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = if (hole == null) 0.dp else if (cardAtBottom) 28.dp else 120.dp)
                .fillMaxWidth()
                .onGloballyPositioned {
                    val b = it.boundsInRoot()
                    card = b.translate(-origin.x, -origin.y)
                },
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${i + 1} of ${Tour.steps.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(step.title, style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text(step.body, style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row {
                        TextButton({ Tour.later() }) { Text("Show later") }
                        TextButton({ Tour.finish(ctx) }) { Text("Skip all") }
                    }
                    FilledTonalButton({
                        if (last) Tour.finish(ctx) else Tour.index = i + 1
                    }) { Text(if (last) "Done" else "Next") }
                }
            }
        }
    }
}
