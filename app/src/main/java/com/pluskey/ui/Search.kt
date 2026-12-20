package com.pluskey.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.model.Config
import com.pluskey.model.Store
import com.pluskey.model.allBlocks

/** What search can find, in the order the groups are shown. */
enum class SearchGroup(val label: String) {
    SETTINGS("Settings"), TOGGLES("Toggles"), FLOWS("Flows"), REMAPS("Button remaps"), SCRIPTS("Scripts"), APPS("Apps"),
}

/** One thing search can find, and where it lives. [text] is everything that should match besides the title. */
data class SearchItem(
    val group: SearchGroup,
    val title: String,
    val sub: String,
    val text: String,
    val page: Page,
    val anchor: String? = null,
    val detail: String? = null,
)

object SearchIndex {
    private fun s(title: String, keywords: String, page: Page, card: String? = null, detail: String? = null, sub: String = page.label) =
        SearchItem(SearchGroup.SETTINGS, title, sub, keywords, page, card?.let { "card:$it" }, detail)

    /** Every settings card and the words people might search for it with. */
    val settings: List<SearchItem> = listOf(
        // Settings page
        s("Vibration", "haptics haptic strength length buzz tile flow rule feedback", Page.SETTINGS, "Vibration"),
        s("Flashlight", "torch brightness level light", Page.SETTINGS, "Flashlight"),
        s("Shizuku", "wireless debugging adb permission connect", Page.SETTINGS, "Shizuku"),
        s("Buttons without accessibility", "shizuku only accessibility off stutter lag service", Page.SETTINGS, "Buttons without accessibility"),
        s("Watchdog", "button access accessibility stops alert notification", Page.SETTINGS, "Watchdog"),
        s("Updates", "check for updates new version download announcements news notification install automatically", Page.SETTINGS, "Updates"),
        s("Feedback", "feedback email bug report problem idea suggest contact developer support", Page.SETTINGS, "Feedback"),
        s("Home screen widget", "widget buttons home screen", Page.SETTINGS, "Home screen widget"),
        s("Gaming mode", "game do not disturb dnd 165 hz refresh clear background apps", Page.SETTINGS, "Gaming mode"),
        s("Per-app brightness", "brightness per app screen", Page.SETTINGS, "Per-app brightness"),
        s("Music", "spotify music app resume delay play pause media", Page.SETTINGS, "Music"),
        s("Lock screen music", "lockscreen media full screen player", Page.SETTINGS, "Lock screen music"),
        s("Accent color", "colour color theme look style", Page.SETTINGS, "Accent color"),
        s("Background", "wallpaper image picture darken blur look", Page.SETTINGS, "Background"),
        s("Plus Key light", "edge light glow lighting look press", Page.SETTINGS, "Plus Key light"),
        s("Quick menu glass", "liquid glass frost bend blur look", Page.SETTINGS, "Quick menu glass"),
        s("Panels", "panel darkness readability cards look", Page.SETTINGS, "Panels"),
        s("Backup", "restore export import automatic backup file", Page.SETTINGS, "Backup"),
        s("Button tester", "input devices raw presses detect key test", Page.SETTINGS, "Button tester"),
        s("Screen capture", "dump lock screen capture debug", Page.SETTINGS, "Screen capture"),
        // Plus Key page
        s("Plus Key presses", "single double triple hold press button detect reset defaults action", Page.PLUSKEY, "Plus Key"),
        s("Press patterns", "morse short long pattern sequence", Page.PLUSKEY, "Plus Key"),
        s("Press timing", "wait for next press hold time long press triple double speed", Page.PLUSKEY, "Plus Key"),
        s("App rules", "per app rule screen off lock screen unlocked", Page.PLUSKEY, "App rules"),
        s("Quick menu", "menu grid popup lock screen per app choices", Page.PLUSKEY, "Quick menu"),
        s("Add a button", "other buttons volume remap key", Page.PLUSKEY),
        s("Turn every remap off", "emergency pause remaps power button disable", Page.PLUSKEY),
        // Battery page
        s("Eco mode", "battery saver deep sleep doze location data saver animations background", Page.BATTERY, detail = "eco"),
        s("Battery health", "capacity design mah wear corrections", Page.BATTERY, detail = "health"),
        s("Electric current", "ma current charging speed amps", Page.BATTERY, detail = "current"),
        s("Temperature", "heat hot alert temperature", Page.BATTERY, detail = "temp"),
        s("Last night", "overnight drain sleep night", Page.BATTERY, detail = "nights"),
        s("Battery alerts", "charged to too hot draining notification alert", Page.BATTERY, detail = "alerts"),
        s("Full charge before alarms", "alarm charge limit 100 paced bypass", Page.BATTERY, "Full charge before alarms", "charging"),
        s("Bypass charging", "bypass charging limit pause", Page.BATTERY, "Bypass charging at the limit", "charging"),
        s("Wake-up spy", "wakelock wake ups apps waking alarms", Page.BATTERY, detail = "spy"),
        s("Idle battery saver", "screen off battery saver", Page.BATTERY, detail = "idle"),
        s("Battery limits per app", "background restrict battery optimization app ops", Page.BATTERY, detail = "limits"),
        s("App battery usage", "since last full charge mah apps drain", Page.BATTERY, detail = "apps"),
        s("Time remaining", "time left full in estimate", Page.BATTERY, detail = "remaining"),
        s("Charging session", "session added time plugged deep sleep held awake", Page.BATTERY, detail = "session"),
        // Other pages
        s("Refresh rate per app", "hz 60 120 165 video reels refresh", Page.REFRESH, "Refresh rate per app"),
        s("Refresh rates", "hz home screen notification shade system ui rate", Page.REFRESH, "Rates (Hz)"),
        s("Status bar icons", "wifi bluetooth hide show icons status bar", Page.STATUSBAR, "Status bar icons"),
        s("New toggle", "preset shell command quick settings tile switch", Page.TOGGLES),
        s("Create from a phone setting", "find a setting settings put global secure system cycler detect", Page.TOGGLES, "Find a setting"),
        s("Flow activity", "log history flows ran", Page.FLOWS),
        s("Terminal", "shell command adb run", Page.TERMINAL),
        s("Saved scripts", "script command save", Page.TERMINAL, detail = "scripts"),
        s("App management", "uninstall disable freeze debloat bloatware remove apps reinstall", Page.APPS),
        s("Universal Debloat List", "uad ng debloat list refresh download app management", Page.SETTINGS, "App management"),
    )

    /** Everything searchable right now: the settings above plus your own toggles, flows, remaps, scripts and apps. */
    fun build(ctx: Context, cfg: Config, apps: List<com.pluskey.apps.AppManager.App>): List<SearchItem> = buildList {
        addAll(settings.filter { it.page.available })
        cfg.toggles.forEach { t ->
            add(SearchItem(SearchGroup.TOGGLES, t.title.ifBlank { "Toggle" },
                if (t.isCycle) "Options: " + t.values.joinToString(", ") { t.labelFor(it) } else if (t.oneShot) "Button" else "Switch",
                listOf(t.onCmd, t.offCmd, t.statusCmd, t.names.joinToString(" ")).joinToString(" "), Page.TOGGLES, "toggle:${t.id}"))
        }
        cfg.flows.forEach { f ->
            val blocks = (f.triggers + f.conditions + f.steps).allBlocks().toList()
            add(SearchItem(SearchGroup.FLOWS, f.name.ifBlank { "Flow" },
                (if (f.folder.isNotBlank()) f.folder + " · " else "") + "${blocks.size} blocks",
                blocks.joinToString(" ") { b -> (com.pluskey.flow.Blocks[b.type]?.label ?: b.type) + " " + b.p.values.joinToString(" ") } +
                    " " + f.folder, Page.FLOWS, "flow:${f.id}"))
        }
        cfg.bindings.forEach { b ->
            val key = cfg.key(b.keyId) ?: return@forEach
            val where = listOfNotNull(b.appPkg?.let { "in " + Apps.label(ctx, it) }, b.state).joinToString(" · ")
            val anchor = if (b.appPkg != null || b.state != null) "rule:${b.id}" else "card:${if (key.id == cfg.plusKeyId) "Plus Key" else key.label}"
            add(SearchItem(SearchGroup.REMAPS, "${key.label} · ${b.pressLabel}",
                describe(ctx, b.action) + (if (where.isNotEmpty()) " · $where" else ""),
                where + " " + b.action.type.label, Page.PLUSKEY, anchor))
        }
        cfg.scripts.forEach { sc ->
            add(SearchItem(SearchGroup.SCRIPTS, sc.name.ifBlank { "Script" }, sc.cmd, sc.cmd, Page.TERMINAL, "cmd:${sc.cmd}", "scripts"))
        }
        if (Page.APPS.available) apps.forEach { a ->
            add(SearchItem(SearchGroup.APPS, a.label, a.pkg + if (a.state != com.pluskey.apps.AppManager.State.ENABLED) " · ${a.state.label}" else "",
                a.pkg, Page.APPS, "app:${a.pkg}"))
        }
    }

    /**
     * Every word of the query has to appear somewhere (title, subtitle or keywords, any case). Best first:
     * title starts with the query, then the title contains it, then the rest; ties keep their order.
     */
    fun filter(items: List<SearchItem>, query: String): List<SearchItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+"))
        return items.filter { i ->
            val hay = (i.title + " " + i.sub + " " + i.text).lowercase()
            words.all { it in hay }
        }.sortedBy { i ->
            val t = i.title.lowercase()
            when {
                t.startsWith(q) -> 0
                q in t -> 1
                words.all { it in t } -> 2
                else -> 3
            }
        }
    }
}

/** Full-screen search over the whole app. Results are grouped and update as you type; tap one to go there. */
@Composable
fun SearchOverlay(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    var query by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf(com.pluskey.apps.AppManager.cache) }
    var more by remember { mutableStateOf(setOf<SearchGroup>()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        if (apps.isEmpty() && Page.APPS.available) apps = runCatching { com.pluskey.apps.AppManager.load(ctx) }.getOrDefault(emptyList())
    }
    val all = remember(cfg, apps) { SearchIndex.build(ctx, cfg, apps) }
    val hits = remember(all, query) { SearchIndex.filter(all, query).groupBy { it.group } }

    Box(
        Modifier.fillMaxSize().background(Color(0xF20B0B10))
            .clickable(remember { MutableInteractionSource() }, null) { },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp)) },
                    placeholder = { Text("Search PlusKey", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                TextButton(onClose) { Text("Close") }
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (query.isNotBlank() && hits.isEmpty()) item {
                    Text("Nothing matches \"${query.trim()}\".", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (query.isBlank()) item {
                    Text("Search every setting, your toggles, flows, button remaps, scripts and apps.", Modifier.padding(8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SearchGroup.entries.forEach { g ->
                    val list = hits[g] ?: return@forEach
                    item(key = "h_" + g.name) {
                        Text("${g.label.uppercase()}  ${list.size}", Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                    val shown = if (g in more) list else list.take(LIMIT)
                    shown.forEachIndexed { i, hit ->
                        item(key = "${g.name}_${i}_${hit.anchor}_${hit.title}") {
                            Column(
                                Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(16.dp))
                                    .clickable { onClose(); Nav.go(hit.page, hit.anchor, hit.detail) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(hit.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(hit.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (list.size > LIMIT && g !in more) item(key = "m_" + g.name) {
                        TextButton({ more = more + g }) { Text("Show all ${list.size}") }
                    }
                }
            }
        }
    }
}

private const val LIMIT = 6
