package com.pluskey.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import com.pluskey.R
import androidx.compose.material3.HorizontalDivider
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Binding
import com.pluskey.model.Gesture
import com.pluskey.model.KeyConfig
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.shell.ShizukuState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Once per app open: "Show later" brings it back on the next launch.
        if (savedInstanceState == null) Tour.maybeOpen(this)
        setContent {
            PlusTheme {
                Backdrop { Screen(resumeTick.intValue) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // The accessibility service skips PlusKey's own windows, so give PlusKey its rate here.
        com.pluskey.toggles.RefreshRate.onWindow(packageName, false)
        ShizukuBridge.refresh()
        Setup.enableAccessibilityDirect(this) // silently re-enable if we hold the permission
        resumeTick.intValue++
        // Shizuku-only mode: Android lets PlusKey start its keep-running notification now that it's open.
        com.pluskey.service.ButtonService.sync(this)
        com.pluskey.toggles.A11ySwitch.restartIfStopped(this)
        com.pluskey.Updater.fromNotification(this, intent)
        com.pluskey.Updater.autoCheck(this)
        com.pluskey.Announcements.autoCheck(this)
        com.pluskey.apps.Uad.autoRefresh(this)
    }
}

enum class Page(val label: String, val icon: Int, val about: String = "", val main: Boolean = false) {
    TOGGLES("Toggles", R.drawable.ic_t_power, main = true),
    FLOWS("Flows", R.drawable.ic_t_flow, main = true),
    PLUSKEY("Plus Key", R.drawable.ic_plus, main = true),
    BATTERY("Battery", R.drawable.ic_t_charging, main = true),
    TERMINAL("Terminal", R.drawable.ic_terminal, main = true),
    SETTINGS("Settings", R.drawable.ic_t_settings, "Look, vibration, music, backup and tools"),
    REFRESH("Refresh rate", R.drawable.ic_t_monitor, "60 Hz or high, per app and for system UI"),
    STATUSBAR("Status bar icons", R.drawable.ic_t_wifi, "Show or hide icons by Wi-Fi and Bluetooth"),
    APPS("App management", R.drawable.ic_t_apps, "Uninstall, disable or freeze apps"),
    ;

    /** Pages that are switched off by their feature flag don't show in the menu. */
    val available get() = this != APPS || com.pluskey.Features.appManagement
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Screen(tick: Int) {
    var page by rememberSaveable { mutableStateOf(Page.TOGGLES) }
    var lastMain by rememberSaveable { mutableStateOf(Page.TOGGLES) }
    var menu by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    Nav.scroll = scroll
    fun go(p: Page) {
        menu = false
        searching = false
        if (p.main) lastMain = p
        if (p != page) {
            page = p
        }
    }
    LaunchedEffect(page, ScrollTop.n) { scroll.scrollTo(0) }
    // Search (or anything else) asked for a page.
    LaunchedEffect(Nav.page, Nav.seq) { Nav.page?.let { go(it); Nav.page = null } }
    LaunchedEffect(Nav.seq) { Nav.expire() }
    BackHandler(searching) { searching = false }
    BackHandler(menu) { menu = false }
    // The tour opens and closes the menu for its steps.
    LaunchedEffect(Tour.menuRequest) { Tour.menuRequest?.let { menu = it; Tour.menuRequest = null } }
    BackHandler(!menu && !page.main) { page = lastMain }
    val keyboard = WindowInsets.isImeVisible

    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!page.main) {
                    IconButton({ page = lastMain }) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    Spacer(Modifier.width(4.dp))
                }
                Text(page.label, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                // Settings and the rest live behind the menu in the top right.
                val active = menu || !page.main
                if (com.pluskey.Features.globalSearch) IconButton({ menu = false; searching = true }) {
                    Icon(painterResource(R.drawable.ic_search), "Search", Modifier.size(24.dp), tint = Color.White)
                }
                IconButton({ menu = !menu }, Modifier.tourSpot("menu:button")) {
                    val rot by animateFloatAsState(if (menu) 90f else 0f, label = "menu")
                    Icon(painterResource(if (menu) R.drawable.ic_close else R.drawable.ic_menu), "Menu",
                        Modifier.size(26.dp).rotate(rot), tint = if (active) MaterialTheme.colorScheme.primary else Color.White)
                }
            }
            // The terminal shows its own shell status line instead.
            if (page != Page.TERMINAL) SetupCard(tick)
            UpdateBanner()
            AnnouncementDialog()
            when (page) {
                Page.TOGGLES -> TogglesScreen(tick)
                Page.FLOWS -> FlowsScreen()
                Page.PLUSKEY -> {
                    KeysPager()
                    RulesCard()
                    QuickMenuCard()
                }
                Page.TERMINAL -> TerminalScreen()
                Page.SETTINGS -> {
                    GroupTitle("General")
                    HapticsCard()
                    FlashlightCard()
                    ShizukuCard()
                    ShizukuOnlyCard()
                    WatchdogCard()
                    UpdateCard()
                    FeedbackCard()
                    AppManagementCard()
                    WidgetCard()
                    GamingCard()
                    AppDisplayCard()
                    MusicCard()
                    LockMediaCard()
                    GroupTitle("Look")
                    LookScreen()
                    GroupTitle("Backup")
                    BackupCard()
                    GroupTitle("Tools")
                    CrashCard()
                    ButtonTesterCard()
                    ScreenCaptureCard()
                }
                Page.BATTERY -> BatteryDashboard()
                Page.REFRESH -> RefreshScreen()
                Page.STATUSBAR -> StatusIconsScreen()
                Page.APPS -> AppManagerScreen(tick)
            }
            Spacer(Modifier.height(if (keyboard) 8.dp else 96.dp))
        }

        AnimatedVisibility(menu, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                    .clickable(remember { MutableInteractionSource() }, null) { menu = false },
            )
        }
        AnimatedVisibility(
            menu,
            Modifier.align(Alignment.TopEnd).padding(start = 40.dp, end = 12.dp, top = 68.dp),
            enter = fadeIn() + scaleIn(initialScale = 0.85f, transformOrigin = TransformOrigin(1f, 0f)),
            exit = fadeOut() + scaleOut(targetScale = 0.85f, transformOrigin = TransformOrigin(1f, 0f)),
        ) {
            MoreMenu(page, onTour = { menu = false; Tour.replay() }, onFeedback = { menu = false; Nav.go(Page.SETTINGS, "card:Feedback") }) { go(it) }
        }

        TourOverlay()

        if (page == Page.APPS && !menu && !searching) AppReviewBar(
            Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = if (keyboard) 12.dp else 92.dp),
        )

        AnimatedVisibility(searching, enter = fadeIn(), exit = fadeOut()) {
            SearchOverlay(onClose = { searching = false })
        }

        if (!keyboard && !searching) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                Modifier.fillMaxWidth().height(68.dp).glass(RoundedCornerShape(50), Color(0xF20F0F14)),
                shape = RoundedCornerShape(50),
                color = Color.Transparent,
            ) {
                Row(Modifier.padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Page.entries.filter { it.main }.forEach { p ->
                        NavPill(p, p == page && !menu, Modifier.weight(1f)) { go(p) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavPill(p: Page, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent, label = "pill",
    )
    val fg = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f)
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(p.icon), null, Modifier.size(22.dp), tint = fg)
        Text(p.label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun MoreMenu(current: Page, onTour: () -> Unit, onFeedback: () -> Unit, onPick: (Page) -> Unit) {
    Surface(
        Modifier.glass(RoundedCornerShape(28.dp), Color(0xF5121218)),
        shape = RoundedCornerShape(28.dp),
        color = Color.Transparent,
    ) {
        Column(Modifier.padding(vertical = 10.dp).width(IntrinsicSize.Max)) {
            @Composable
            fun item(icon: Int, label: String, about: String, here: Boolean, onClick: () -> Unit) = Row(
                Modifier.fillMaxWidth().tourSpot("menu:$label").clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).background(
                        MaterialTheme.colorScheme.primary.copy(alpha = if (here) 0.35f else 0.16f), RoundedCornerShape(14.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Page.entries.filter { !it.main && it.available }.forEach { p -> item(p.icon, p.label, p.about, p == current) { onPick(p) } }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = Color.White.copy(alpha = 0.1f))
            item(R.drawable.ic_t_message, "Tour", "A quick look at the main parts", false, onTour)
            item(R.drawable.ic_t_message, "Feedback", "Report a problem or suggest an idea", false, onFeedback)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.anchor("card:$title").tourSpot("card:$title"), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

/** Shown only after a crash: the details, ready to copy and send. */
@Composable
private fun CrashCard() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(com.pluskey.CrashLog.read(ctx)) }
    val t = text ?: return
    Section("Last crash") {
        Text(t.lines().take(12).joinToString("\n"), style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ copyText(ctx, t, "Crash details copied") }, Modifier.weight(1f)) { Text("Copy details") }
            OutlinedButton({ com.pluskey.CrashLog.clear(ctx); text = null }, Modifier.weight(1f)) { Text("Clear") }
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "●" else "○", color = if (ok) Color(0xFF4CD964) else MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(10.dp))
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (!ok && action != null) TextButton(onAction) { Text(action) }
    }
}

// ---------------- setup ----------------

@Composable
private fun SetupCard(tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuBridge.state.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    val cfg by Store.config.collectAsState()
    val a11y = remember(tick, refresh) { Setup.accessibilityOn(ctx) }
    // Switched on is not enough: the service has to be running. Give it a moment after PlusKey starts.
    var running by remember { mutableStateOf(true) }
    LaunchedEffect(tick, refresh) { kotlinx.coroutines.delay(2500); running = Setup.accessibilityRunning() }
    val media = remember(tick, refresh) { Setup.mediaAccessOn(ctx) }
    val background = remember(tick, refresh, shizuku) { Setup.backgroundOk(ctx) }
    // Ask once, the first time the app is opened without it.
    LaunchedEffect(shizuku) {
        val p = ctx.getSharedPreferences("setup", android.content.Context.MODE_PRIVATE)
        if (!Setup.backgroundOk(ctx) && (shizuku == ShizukuState.READY || !p.getBoolean("asked_background", false))) {
            p.edit().putBoolean("asked_background", true).apply()
            Setup.requestBackground(ctx)
            refresh++
        }
    }

    val buttonsOk = cfg.shizukuOnly || (a11y && running)
    if (buttonsOk && media && background && shizuku == ShizukuState.READY) {
        Section("Status") {
            StatusRow(true, "Everything's running")
            if (cfg.shizukuOnly) StatusRow(true, "Buttons run through Shizuku (no accessibility)")
        }
        return
    }
    Section("Setup") {
        StatusRow(shizuku == ShizukuState.READY, shizuku.label,
            action = if (shizuku == ShizukuState.NEEDS_PERMISSION) "Grant" else if (shizuku == ShizukuState.NOT_RUNNING) "Open" else null,
        ) {
            if (shizuku == ShizukuState.NEEDS_PERMISSION) ShizukuBridge.requestPermission()
            else ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(ctx::startActivity)
        }
        val paused = remember(tick, refresh) { com.pluskey.toggles.A11ySwitch.paused(ctx) }
        if (cfg.shizukuOnly) StatusRow(shizuku == ShizukuState.READY, "Buttons run through Shizuku (no accessibility)")
        else if (a11y && !running) StatusRow(false, "Button access is on, but Android stopped it", "Restart") {
            scope.launch {
                if (!com.pluskey.toggles.A11ySwitch.restart(ctx).ok) ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                refresh++
            }
        } else if (!a11y && paused) StatusRow(false, "Button access is off (your PlusKey accessibility toggle)", "Turn on") {
            scope.launch { com.pluskey.toggles.A11ySwitch.set(ctx, true); refresh++ }
        } else StatusRow(a11y, "Button access (accessibility)", "Open") {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        StatusRow(media, "Media control access", "Open") {
            ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        StatusRow(background, "Run in background (no battery limits)", "Allow") {
            scope.launch { Setup.requestBackground(ctx); refresh++ }
        }
        if (shizuku == ShizukuState.READY && !((a11y || cfg.shizukuOnly) && media)) {
            Button({ scope.launch { Setup.autoSetup(ctx); refresh++ } }, Modifier.fillMaxWidth()) {
                Text("Set up everything with Shizuku")
            }
        }
        Text(
            "Shizuku lets PlusKey read the Plus Key directly (even with the screen off) and switch the rest on for you.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------- Plus Key ----------------

private val plusDefaults = mapOf(
    Gesture.SINGLE to Action(ActionType.SMART_MEDIA),
    Gesture.DOUBLE to Action(ActionType.SPOTIFY),
    Gesture.TRIPLE to Action(ActionType.CAMERA),
    Gesture.HOLD to Action(ActionType.FLASHLIGHT),
)

/**
 * One card per button, swiped side to side: the Plus Key first, then any others. "Add a button" detects a new
 * one and opens its card; it is only kept once one of its presses does something.
 */
@Composable
private fun KeysPager() {
    val cfg by Store.config.collectAsState()
    val others = cfg.keys.filter { it.id != cfg.plusKeyId }
    val pager = androidx.compose.foundation.pager.rememberPagerState { 1 + others.size }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val shizuku by ShizukuBridge.state.collectAsState()

    // Leaving a new button's card without mapping anything drops it; so does leaving the page.
    // (Only once a swipe has come to rest, so passing over cards on the way doesn't count as leaving.)
    var goTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pager.settledPage) {
        if (goTo == null) Store.pruneEmptyKeys(others.getOrNull(pager.settledPage - 1)?.id)
    }
    // A newly detected button: open its card once the pager knows about it.
    LaunchedEffect(goTo, others.size) {
        val id = goTo ?: return@LaunchedEffect
        val idx = others.indexOfFirst { it.id == id }
        if (idx >= 0) { pager.animateScrollToPage(idx + 1); goTo = null }
    }
    DisposableEffect(Unit) { onDispose { Store.pruneEmptyKeys(null) } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (cfg.remapsPaused) Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f), RoundedCornerShape(16.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("All button remaps are off", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Every button is doing only its normal job (the power button was held for 10 seconds, or they were turned off here).",
                style = MaterialTheme.typography.bodySmall)
            Button({ Store.update { it.copy(remapsPaused = false) } }, Modifier.fillMaxWidth()) { Text("Turn remaps back on") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (others.isEmpty()) "Plus Key" else "Swipe between your buttons", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ adding = true }) { Text("+  Add a button") }
        }
        androidx.compose.foundation.pager.HorizontalPager(
            pager, Modifier.animateContentSize(), pageSpacing = 12.dp, verticalAlignment = Alignment.Top,
            // Every card is laid out all the time, so the row is always as tall as the tallest and never jumps mid-swipe.
            beyondViewportPageCount = others.size,
        ) { i ->
            if (i == 0) PlusKeyCard() else others.getOrNull(i - 1)?.let { KeyCard(it) }
        }
        if (pager.pageCount > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            repeat(pager.pageCount) { i ->
                val on = pager.currentPage == i
                val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                Box(Modifier.padding(horizontal = 4.dp).clickable { scope.launch { pager.animateScrollToPage(i) } }) {
                    Box(Modifier.size(if (on) 9.dp else 7.dp).background(color, androidx.compose.foundation.shape.CircleShape))
                }
            }
        }
    }

    if (!cfg.remapsPaused) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Emergency: hold the power button for 10 seconds to turn every remap off.", Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton({ Store.update { it.copy(remapsPaused = true) } }) { Text("Turn off now") }
    }

    if (adding) RecordDialog(
        prompt = "Press the button you want to program.",
        warning = if (shizuku != ShizukuState.READY) "Shizuku isn't connected, so only keys the OS passes to apps can be detected." else null,
        onResult = { r ->
            adding = false
            val c = Store.current
            if (r.scanCode == c.plusKeyId?.let(c::key)?.scanCode) {
                android.widget.Toast.makeText(ctx, "That's the Plus Key: it's the first card", android.widget.Toast.LENGTH_SHORT).show()
                scope.launch { pager.animateScrollToPage(0) }
            } else {
                Store.pruneEmptyKeys(null)
                goTo = Store.upsertKey(r.label, r.scanCode, r.keyCode).id
            }
        },
        onDismiss = { adding = false },
    )
}

@Composable
private fun PlusKeyCard() {
    val cfg by Store.config.collectAsState()
    val shizuku by ShizukuBridge.state.collectAsState()
    var recording by remember { mutableStateOf(false) }
    val key = cfg.plusKeyId?.let(cfg::key)

    Section("Plus Key") {
        if (key == null) {
            Text("Press Detect, then press the Plus Key once.", style = MaterialTheme.typography.bodyMedium)
            Button({ usePlusKey(735, 0) }, Modifier.fillMaxWidth()) { Text("Use OnePlus 15 Plus Key (scan code 735)") }
            OutlinedButton({ recording = true }, Modifier.fillMaxWidth()) { Text("Detect it instead") }
        } else {
            KeyLightRow(key)
            KeyPresses(key)
            Row {
                TextButton({ recording = true }) { Text("Re-detect") }
                Spacer(Modifier.weight(1f))
                TextButton({ Store.update { c -> c.copy(bindings = c.bindings.filterNot { it.keyId == key.id && it.appPkg == null && it.state == null } +
                    plusDefaults.map { (g, a) -> Binding(keyId = key.id, gesture = g, action = a) }) } }) { Text("Reset defaults") }
            }
        }
    }

    if (recording) RecordDialog(
        prompt = "Press the Plus Key now.",
        warning = if (shizuku != ShizukuState.READY) "Shizuku isn't connected, so only keys the OS passes to apps can be detected." else null,
        onResult = { r ->
            recording = false
            // Moving the Plus Key keeps its settings; it never leaves a copy on the old or new button.
            if (key != null) Store.moveKey(key.id, r.scanCode, r.keyCode) else usePlusKey(r.scanCode, r.keyCode)
        },
        onDismiss = { recording = false },
    )
}

/** Every press of a key ("everywhere"), its own patterns, and its timing. Shared by all key cards. */
@Composable
private fun KeyPresses(key: KeyConfig) {
    val cfg by Store.config.collectAsState()
    Gesture.entries.filter { (it != Gesture.TRIPLE || key.tripleEnabled) && !it.pattern }.forEach { g ->
        val binding = cfg.bindings.firstOrNull { it.keyId == key.id && it.gesture == g && it.appPkg == null && it.state == null }
        val current = binding?.action ?: Action()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(g.label, Modifier.width(100.dp), style = MaterialTheme.typography.bodyMedium)
            ActionChooser(current, Modifier.weight(1f)) { Store.setGlobal(key.id, g, it) }
            if (binding != null) VibeButton("Vibration: ${g.label}", binding.vibe) { Store.setVibe(binding.id, it) }
        }
    }
    if (key.patterns) PatternRules(key)
    if (key.keyCode != 0) {
        SwitchRow("Replace its normal action", key.replace) { v ->
            Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(replace = v) else it }) }
        }
        Text(if (key.replace) "A mapped press does only what you chose. Presses left on None still work as usual."
            else "A mapped press does what you chose and the button still does its usual job.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else Text("Android never lets apps block this button, so it always does its usual job too; your presses are added on top. " +
        "(PlusKey reads it through Shizuku.)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    KeyTiming(key)
}

/** A button other than the Plus Key. */
@Composable
private fun KeyCard(key: KeyConfig) {
    var recording by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    Section(key.label) {
        KeyLightRow(key)
        val mapped = key.patterns || Store.config.collectAsState().value.bindings.any { it.keyId == key.id }
        Text(if (mapped) "Presses you leave on None keep doing what this button normally does."
            else "New button: pick an action for a press or turn on press patterns to keep it. Otherwise it isn't saved when you leave.",
            style = MaterialTheme.typography.bodySmall,
            color = if (mapped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
        KeyPresses(key)
        Row {
            TextButton({ renaming = true }) { Text("Rename") }
            TextButton({ recording = true }) { Text("Re-detect") }
            Spacer(Modifier.weight(1f))
            TextButton({ forgetting = true }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (recording) RecordDialog("Press the button now.", null, onResult = { r ->
        recording = false
        if (r.scanCode == Store.current.plusKeyId?.let(Store.current::key)?.scanCode) return@RecordDialog
        Store.moveKey(key.id, r.scanCode, r.keyCode)
    }, onDismiss = { recording = false })
    if (renaming) {
        var name by remember { mutableStateOf(key.label) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { androidx.compose.material3.OutlinedTextField(name, { name = it.take(30) }, singleLine = true) },
            confirmButton = { TextButton({
                renaming = false
                if (name.isNotBlank()) Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(label = name.trim()) else it }) }
            }) { Text("Save") } },
            dismissButton = { TextButton({ renaming = false }) { Text("Cancel") } },
        )
    }
    if (forgetting) AlertDialog(
        onDismissRequest = { forgetting = false },
        title = { Text("Forget ${key.label}?") },
        text = { Text("Its presses and app rules are removed and the button goes back to normal.") },
        confirmButton = { TextButton({
            forgetting = false
            Store.update { c -> c.copy(keys = c.keys.filterNot { it.id == key.id }, bindings = c.bindings.filterNot { it.keyId == key.id }) }
        }) { Text("Forget", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ forgetting = false }) { Text("Cancel") } },
    )
}

/** Registers the Plus Key by scan code and applies the default presets if it has no rules yet. */
private fun usePlusKey(scan: Int, keyCode: Int) {
    val k = Store.upsertKey("Plus Key", scan, keyCode)
    Store.update { c ->
        val hasRules = c.bindings.any { it.keyId == k.id }
        c.copy(
            keys = c.keys.map { if (it.id == k.id) it.copy(label = "Plus Key") else it },
            plusKeyId = k.id,
            bindings = if (hasRules) c.bindings else c.bindings + plusDefaults.map { (g, a) -> Binding(keyId = k.id, gesture = g, action = a) },
        )
    }
}

private val stateLabels = linkedMapOf("off" to "Screen off", "locked" to "Lock screen", "unlocked" to "Unlocked")

@Composable
private fun QuickMenuCard() {
    val cfg by Store.config.collectAsState()
    val ctx = LocalContext.current
    Section("Quick menu") {
        Text("Set a press to \"Quick menu\" and it pops up these choices as a glass menu. Apps show their icon, toggles show whether they're on. Up to 12.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Show as a grid of icons", cfg.quickMenuGrid) { v -> Store.update { it.copy(quickMenuGrid = v) } }
        SwitchRow("Simple big list on the lock screen", cfg.lockMenuSimple) { v -> Store.update { it.copy(lockMenuSimple = v) } }
        QuickList(cfg.quickMenu) { l -> Store.update { it.copy(quickMenu = l) } }
        if (cfg.quickMenu.isNotEmpty()) OutlinedButton({
            val svc = com.pluskey.service.KeyService.instance
            if (svc != null) svc.run(Action(ActionType.QUICK_MENU))
            else android.widget.Toast.makeText(ctx, "Turn on button access first", android.widget.Toast.LENGTH_SHORT).show()
        }, Modifier.fillMaxWidth()) { Text("Preview") }

        SwitchRow("Different menu in certain apps", cfg.quickMenuPerApp) { v -> Store.update { it.copy(quickMenuPerApp = v) } }
        if (cfg.quickMenuPerApp) {
            Text("In these apps the Plus Key shows their own menu; everywhere else shows the one above.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var open by remember { mutableStateOf<String?>(null) }
            var picking by remember { mutableStateOf(false) }
            cfg.appQuickMenus.forEach { (pkg, list) ->
                Row(Modifier.fillMaxWidth().clickable { open = if (open == pkg) null else pkg }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    QuickIcon("app:$pkg")
                    Spacer(Modifier.width(10.dp))
                    Text(com.pluskey.ui.Apps.label(ctx, pkg), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text("${list.size} item${if (list.size == 1) "" else "s"}  ${if (open == pkg) "▴" else "▾"}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (open == pkg) {
                    QuickList(list) { l -> Store.update { c -> c.copy(appQuickMenus = c.appQuickMenus + (pkg to l)) } }
                    TextButton({ Store.update { c -> c.copy(appQuickMenus = c.appQuickMenus - pkg) }; open = null }) {
                        Text("Remove this app's menu", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text("Add an app") }
            if (picking) AppPickerDialog("Menu for…", onPick = { p ->
                picking = false
                if (p != null) {
                    Store.update { c -> c.copy(appQuickMenus = c.appQuickMenus + (p to (c.appQuickMenus[p] ?: c.quickMenu))) }
                    open = p
                }
            }, onDismiss = { picking = false })
        }
    }
}

@Composable
fun WidgetCard() {
    val cfg by Store.config.collectAsState()
    val ctx = LocalContext.current
    Section("Home screen widget") {
        Text("Up to 8 one-tap buttons on dark glass: toggles (lit while on), flows, apps, scripts or any action. " +
            "With none chosen it shows your first four toggles.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        QuickList(cfg.widgetItems, max = 8) { l -> Store.update { it.copy(widgetItems = l) } }
        OutlinedButton({
            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
            val ok = mgr.isRequestPinAppWidgetSupported &&
                mgr.requestPinAppWidget(android.content.ComponentName(ctx, PlusWidget::class.java), null, null)
            if (!ok) android.widget.Toast.makeText(ctx, "Long-press your home screen → Widgets → PlusKey", android.widget.Toast.LENGTH_LONG).show()
        }, Modifier.fillMaxWidth()) { Text("Add to home screen") }
    }
}

/** Edit a list of quick menu choices: icon, action, move up, remove, add (up to [max]). */
@Composable
private fun QuickList(items: List<Action>, max: Int = 12, onChange: (List<Action>) -> Unit) {
    items.forEachIndexed { i, a ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuickIcon(actionIcon(a))
            Spacer(Modifier.width(8.dp))
            ActionChooser(a, Modifier.weight(1f)) { na -> onChange(items.toMutableList().also { it[i] = na }) }
            TextButton({ onChange(items.moved(a, -1)) }, enabled = i > 0,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), modifier = Modifier.width(34.dp)) { Text("▲") }
            TextButton({ onChange(items.toMutableList().also { it.removeAt(i) }) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), modifier = Modifier.width(34.dp)) { Text("✕") }
        }
    }
    if (items.size < max) OutlinedButton({ onChange(items + Action(ActionType.FLASHLIGHT)) }, Modifier.fillMaxWidth()) { Text("Add choice") }
}

/** Small icon for a quick menu row: app icon or the action's symbol. */
@Composable
private fun QuickIcon(spec: String) {
    val ctx = LocalContext.current
    val app = remember(spec) {
        if (!spec.startsWith("app:")) null
        else runCatching { ctx.packageManager.getApplicationIcon(spec.removePrefix("app:")).let {
            it.toBitmap(96, 96).asImageBitmap() } }.getOrNull()
    }
    val res = spec.removePrefix("res:").toIntOrNull()
    androidx.compose.foundation.layout.Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        when {
            app != null -> androidx.compose.foundation.Image(app, null, Modifier.size(28.dp))
            spec.startsWith("res:") && res != null -> Icon(painterResource(res), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun KeyTiming(key: KeyConfig) {
    SwitchRow("Triple press (off = faster double press)", key.tripleEnabled) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(tripleEnabled = v) else it }) }
    }
    SwitchRow("Press patterns (Morse style: short and long presses)", key.patterns) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(patterns = v) else it }) }
    }
    if (key.patterns) Text("A press held past the hold time counts as long (you'll feel a tick). Build your own patterns " +
        "above with Add a pattern. While you have one, Hold fires when you let go instead of while held.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    TimingSlider("Wait for next press", key.multiClickMs, 150..1000) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(multiClickMs = v) else it }) }
    }
    TimingSlider("Hold time", key.longPressMs, 200..1500) { v ->
        Store.update { c -> c.copy(keys = c.keys.map { if (it.id == key.id) it.copy(longPressMs = v) else it }) }
    }
}

/** Your own press patterns for a key (everywhere): build each one from shorts and longs. */
@Composable
private fun PatternRules(key: KeyConfig) {
    val cfg by Store.config.collectAsState()
    val mine = cfg.bindings.filter { it.keyId == key.id && it.gesture.pattern && it.appPkg == null && it.state == null }
    var editing by remember { mutableStateOf<Binding?>(null) }
    var adding by remember { mutableStateOf(false) }
    val taken = cfg.bindings.filter { it.keyId == key.id && it.appPkg == null && it.state == null }.map { it.pressCode }.toSet()

    Text("Your patterns", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
    if (mine.isEmpty()) Text("None yet. Add one and pick its shorts and longs.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    mine.forEach { b ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ editing = b }, Modifier.width(118.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                Text(b.pressLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            ActionChooser(b.action, Modifier.weight(1f)) { a ->
                Store.update { c -> c.copy(bindings = c.bindings.map { if (it.id == b.id) it.copy(action = a) else it }) }
            }
            VibeButton("Vibration: ${b.pressLabel}", b.vibe) { Store.setVibe(b.id, it) }
            TextButton({ Store.update { c -> c.copy(bindings = c.bindings.filterNot { it.id == b.id }) } },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), modifier = Modifier.width(34.dp)) { Text("✕") }
        }
    }
    OutlinedButton({ adding = true }, Modifier.fillMaxWidth()) { Text("Add a pattern") }

    if (adding) PatternDialog("", taken, key) { code ->
        adding = false
        if (code != null) Store.update { c ->
            c.copy(bindings = c.bindings + Binding(keyId = key.id, gesture = Gesture.PATTERN, code = code, action = Action(ActionType.FLASHLIGHT)))
        }
    }
    editing?.let { b ->
        PatternDialog(b.pressCode, taken - b.pressCode, key) { code ->
            editing = null
            if (code != null) Store.update { c ->
                c.copy(bindings = c.bindings.map { if (it.id == b.id) it.copy(gesture = Gesture.PATTERN, code = code) else it })
            }
        }
    }
}

/** Build a press pattern: tap Short or Long in order. Returns the code ("SLS"), or null if cancelled. */
@Composable
fun PatternDialog(initial: String, taken: Set<String>, key: com.pluskey.model.KeyConfig? = null, onDone: (String?) -> Unit) {
    var code by remember { mutableStateOf(initial) }
    val ctx = LocalContext.current
    // Press the key itself to add presses: quick = short, held past its hold time = long.
    var listening by remember { mutableStateOf(key != null) }
    DisposableEffect(key, listening) {
        if (key != null && listening) com.pluskey.engine.PressRecorder.start(ctx, key) { c ->
            if (code.length < com.pluskey.model.PressCode.MAX) code += c
        }
        onDispose { com.pluskey.engine.PressRecorder.stop() }
    }
    val problem = when {
        code.length < 2 -> "Use at least two presses."
        code in com.pluskey.model.PressCode.standard -> "That's the same as " +
            (Gesture.forCode(code)?.label?.lowercase() ?: "a normal press") + ". Use that row instead."
        code in taken -> "You already have this pattern."
        else -> null
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Build a pattern") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (key != null && listening)
                        "Press the ${key.label} itself to record it: a quick press is short, holding past ${key.longPressMs} ms is long (you'll feel a tick). Or tap the buttons below."
                    else "Tap the presses in order. A long press is one held past the key's hold time.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (key != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Record from the ${key.label}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(listening, { listening = it })
                }
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                    Text(if (code.isEmpty()) "—" else com.pluskey.model.PressCode.show(code),
                        style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({ code += "S" }, Modifier.weight(1f), enabled = code.length < com.pluskey.model.PressCode.MAX) { Text("•  Short") }
                    Button({ code += "L" }, Modifier.weight(1f), enabled = code.length < com.pluskey.model.PressCode.MAX) { Text("▬  Long") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ code = code.dropLast(1) }, Modifier.weight(1f), enabled = code.isNotEmpty()) { Text("⌫  Undo") }
                    OutlinedButton({ code = "" }, Modifier.weight(1f), enabled = code.isNotEmpty()) { Text("Clear") }
                }
                problem?.takeIf { code.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton({ onDone(code) }, enabled = problem == null) { Text("Save") } },
        dismissButton = { TextButton({ onDone(null) }) { Text("Cancel") } },
    )
}

// ---------------- per-app rules & other buttons ----------------

@Composable
private fun RulesCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var expandedKey by remember { mutableStateOf<String?>(null) }

    // Only rules for an app or screen state: each button's "everywhere" presses live on its card above.
    val rules = cfg.bindings.filter { it.appPkg != null || it.state != null }

    Section("App rules") {
        Text("Rules for an app or a screen state (screen off, lock screen, unlocked) win over the everywhere setting.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        rules.forEach { b ->
            val key = cfg.key(b.keyId) ?: return@forEach
            Row(Modifier.anchor("rule:${b.id}"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${key.label} · ${b.pressLabel}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        (b.appPkg?.let { "In " + Apps.label(ctx, it) } ?: "Everywhere") +
                            (b.state?.let { " · " + stateLabels[it]?.lowercase() } ?: "") + " → " + describe(ctx, b.action),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                VibeButton("Vibration: ${key.label} · ${b.pressLabel}", b.vibe) { Store.setVibe(b.id, it) }
                TextButton({ Store.update { c -> c.copy(bindings = c.bindings.filterNot { it.id == b.id }) } }) { Text("Remove") }
            }
        }
        Button({ editing = true }, Modifier.fillMaxWidth()) { Text("Add rule") }

    }

    if (editing) RuleDialog(onDismiss = { editing = false })
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RuleDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var keyId by remember { mutableStateOf(cfg.plusKeyId ?: cfg.keys.firstOrNull()?.id) }
    var gesture by remember { mutableStateOf(Gesture.SINGLE) }
    var code by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    var app by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf(Action(ActionType.PLAY_PAUSE)) }
    var vibe by remember { mutableStateOf<com.pluskey.model.Vibe?>(null) }
    var recording by remember { mutableStateOf(false) }
    var pickingApp by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New rule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Button", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton({ recording = true }) { Text(cfg.key(keyId ?: "")?.label ?: "Record a button") }
                }
                Text("Press", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Gesture.entries.filter { !it.pattern }.forEach { g ->
                        FilterChip(gesture == g, { gesture = g; code = null }, { Text(g.label.removeSuffix(" press")) })
                    }
                    if (cfg.key(keyId ?: "")?.patterns == true)
                        FilterChip(gesture == Gesture.PATTERN, { building = true },
                            { Text(code?.let { com.pluskey.model.PressCode.show(it) } ?: "Pattern…") })
                }
                Text("When", style = MaterialTheme.typography.labelLarge)
                OutlinedButton({ pickingApp = true }, Modifier.fillMaxWidth()) {
                    Text(app?.let { "In " + Apps.label(ctx, it) } ?: "Everywhere")
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(state == null, { state = null }, { Text("Any time") })
                    stateLabels.forEach { (k, label) -> FilterChip(state == k, { state = k }, { Text(label) }) }
                }
                Text("Do", style = MaterialTheme.typography.labelLarge)
                ActionChooser(action, Modifier.fillMaxWidth()) { action = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vibe == null) "Vibration: general setting" else "Vibration: its own",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    VibeButton("Vibration for this rule", vibe) { vibe = it }
                }
            }
        },
        confirmButton = {
            TextButton({
                val k = keyId ?: return@TextButton
                Store.update { c ->
                    val nb = Binding(keyId = k, gesture = gesture, appPkg = app, state = state, action = action, vibe = vibe,
                        code = if (gesture == Gesture.PATTERN) code else null)
                    c.copy(bindings = c.bindings.filterNot { it.keyId == k && it.pressCode == nb.pressCode && it.appPkg == app && it.state == state } + nb)
                }
                onDismiss()
            }, enabled = keyId != null) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )

    if (recording) RecordDialog("Press the button you want to use.", null, onResult = { r ->
        recording = false
        keyId = Store.upsertKey(r.label, r.scanCode, r.keyCode).id
    }, onDismiss = { recording = false })

    if (pickingApp) AppPickerDialog("Only in…", everywhereOption = true, onPick = { app = it; pickingApp = false }, onDismiss = { pickingApp = false })
    if (building) PatternDialog(code ?: "", emptySet(), keyId?.let { Store.current.key(it) }) { c ->
        building = false
        if (c != null) { code = c; gesture = Gesture.PATTERN }
    }
}

// ---------------- music ----------------

@Composable
private fun MusicCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var picking by remember { mutableStateOf(false) }

    Section("Music") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Music app", style = MaterialTheme.typography.bodyMedium)
                Text("Used by the Spotify preset, and by Smart when there's nothing to resume",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton({ picking = true }) { Text(Apps.label(ctx, cfg.musicPkg)) }
        }
        SwitchRow("Close music app after starting it (back)", cfg.returnToApp) { v -> Store.update { it.copy(returnToApp = v) } }
        TimingSlider("Wait before resuming music", cfg.resumeDelayMs, 0..3000) { v -> Store.update { it.copy(resumeDelayMs = v) } }
        Text("How long to wait after the music app opens before pressing play. If it doesn't start, it keeps retrying every 1/4 s.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    if (picking) AppPickerDialog("Music app", onPick = { pkg ->
        picking = false
        if (pkg != null) Store.update { it.copy(musicPkg = pkg) }
    }, onDismiss = { picking = false })
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onChange)
    }
}

// ---------------- diagnostics ----------------

@Composable
private fun ScreenCaptureCard() {
    var status by remember { mutableStateOf<String?>(null) }
    Section("Screen capture") {
        Text("For setting up lock-screen actions: tap Capture, lock your phone with music playing, and wait for the double buzz (5 s). A text file listing what's on screen is saved to Downloads.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({
            val svc = com.pluskey.service.KeyService.instance
            if (svc == null) status = "Turn on button access (accessibility) first"
            else {
                status = "Capturing in 5 s… lock your phone now"
                svc.captureScreenLater(5_000) { status = it }
            }
        }, Modifier.fillMaxWidth()) { Text("Capture in 5 seconds") }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun ButtonTesterCard() {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }
    val log by com.pluskey.engine.KeyHub.rawLog.collectAsState()

    Section("Button tester") {
        if (!open) {
            Text("Plus Key not detected? This shows every input device and every raw press.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ open = true; scope.launch { report = ShizukuBridge.inputReport() } }, Modifier.fillMaxWidth()) { Text("Open tester") }
            return@Section
        }
        val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        Text("Input devices", style = MaterialTheme.typography.labelLarge)
        Text(report.ifEmpty { "Loading…" }, style = mono)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                ShizukuBridge.restartRawMonitor()
                scope.launch { kotlinx.coroutines.delay(500); report = ShizukuBridge.inputReport() }
            }) { Text("Restart listener") }
            TextButton({ open = false }) { Text("Close") }
        }
        Text("Live presses (press the Plus Key now)", style = MaterialTheme.typography.labelLarge)
        Text(if (log.isEmpty()) "Nothing received yet" else log.joinToString("\n"), style = mono)
    }
}

/** Bump to scroll the current page back to the top (e.g. when a page opens a detail view). */
object ScrollTop { var n by androidx.compose.runtime.mutableIntStateOf(0) }

/** A small heading that splits a long page into groups. */
@Composable
fun GroupTitle(t: String) = Text(t.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
