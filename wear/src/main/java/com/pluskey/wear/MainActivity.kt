package com.pluskey.wear

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.pluskey.watch.PhoneRequest
import com.pluskey.watch.WatchAction
import com.pluskey.watch.WatchActionType
import com.pluskey.watch.WatchBinding
import com.pluskey.watch.WatchCodes
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WearTheme(content: @Composable () -> Unit) = MaterialTheme(
    colors = Colors(primary = Color(0xFFFF5A3C), onPrimary = Color.White, secondary = Color(0xFFFF8A6E)),
    content = content,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WearTheme { App() } }
    }

    // When the accessibility service is off, the pattern screen still gets presses through here.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        if (WatchKeyService.instance == null && WatchRecorder.handle(event)) true else super.dispatchKeyEvent(event)
}

/** Edit targets: "rule_<keyId>_<code>" or "quick". */
private fun save(target: String, a: WatchAction?) = W.scope.launch {
    W.store.edit { c ->
        if (target == "quick") {
            if (a == null) c else c.copy(quickMenu = c.quickMenu + a)
        } else {
            val (_, keyId, code) = target.split("_", limit = 3)
            val rest = c.bindings.filterNot { it.keyId == keyId && it.code == code }
            c.copy(bindings = if (a == null || a.type == WatchActionType.NONE) rest else rest + WatchBinding(keyId = keyId, code = code, action = a))
        }
    }
}

/** Back to where the edit started. */
private fun NavHostController.done(target: String) {
    if (target == "quick") popBackStack("quickedit", false) else popBackStack("key/{id}", false)
}

@Composable
private fun Screen(content: ScalingLazyListScope.() -> Unit) =
    ScalingLazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)

@Composable
private fun Nav(label: String, sub: String? = null, primary: Boolean = false, onClick: () -> Unit) =
    Chip(onClick = onClick, label = { Text(label, maxLines = 2) }, secondaryLabel = sub?.let { { Text(it, maxLines = 1) } },
        colors = if (primary) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth())

@Composable
private fun Note(t: String) = Text(t, textAlign = TextAlign.Center, style = MaterialTheme.typography.caption2,
    color = MaterialTheme.colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))

@Composable
private fun App() {
    val nav = rememberSwipeDismissableNavController()
    val ctx = LocalContext.current
    val cfg by W.store.state.collectAsState()
    val phone by W.phone.collectAsState()

    SwipeDismissableNavHost(nav, "home") {
        composable("home") {
            val connected by produceState(emptyList<String>()) { value = WatchLink.connected(ctx) }
            Screen {
                item { ListHeader { Text("PlusKey") } }
                if (WatchKeyService.instance == null) item {
                    Nav("Turn on button access", "Accessibility → PlusKey", primary = true) {
                        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                item { Nav("Quick menu", primary = true) { ctx.startActivity(Intent(ctx, QuickMenuActivity::class.java)) } }
                item { Nav("Phone", if (connected.isEmpty()) "Not connected" else connected.first()) { nav.navigate("phone") } }
                item { Nav("Buttons", "${cfg.keys.size} learned · ${cfg.bindings.size} mapped") { nav.navigate("buttons") } }
                item { Nav("Quick menu items", "${cfg.quickMenu.size} items") { nav.navigate("quickedit") } }
                item { Nav("Settings") { nav.navigate("settings") } }
                item { Note("Everything here can also be set up in PlusKey on your phone → Watch.") }
            }
        }

        composable("buttons") {
            Screen {
                item { ListHeader { Text("Buttons") } }
                items(cfg.keys) { k ->
                    Nav(k.label, "${cfg.bindings.count { it.keyId == k.id }} mapped") { nav.navigate("key/${k.id}") }
                }
                item { Nav("Add a button", primary = true) { ctx.startActivity(Intent(ctx, LearnActivity::class.java)) } }
                item { Note("Mapping a press replaces that button's usual job for that press.") }
            }
        }

        composable("key/{id}") { e ->
            val id = e.arguments?.getString("id") ?: return@composable
            val k = cfg.key(id) ?: return@composable
            val patterns = cfg.bindings.filter { it.keyId == id && WatchCodes.standard.none { s -> s.first == it.code } }
            Screen {
                item { ListHeader { Text(k.label) } }
                if (k.needsShizuku) item {
                    val st by WatchShizuku.state.collectAsState()
                    if (st != WatchShizuku.State.READY) Nav("Needs Shizuku", "The watch hides this button from apps. Tap to set up.") {
                        nav.navigate("settings")
                    }
                }
                items(WatchCodes.standard) { (code, label) ->
                    Nav(label, cfg.binding(id, code)?.action?.title() ?: "Nothing") { nav.navigate("pick/rule_${id}_$code") }
                }
                items(patterns) { b -> Nav(WatchCodes.show(b.code), b.action.title()) { nav.navigate("pick/rule_${id}_${b.code}") } }
                item { Nav("Add a pattern") { nav.navigate("pattern/$id") } }
                item {
                    Nav("Remove this button") {
                        W.scope.launch { W.store.edit { c -> c.copy(keys = c.keys - k, bindings = c.bindings.filterNot { it.keyId == id }) } }
                        nav.popBackStack()
                    }
                }
            }
        }

        composable("pattern/{id}") { e ->
            val id = e.arguments?.getString("id") ?: return@composable
            val k = cfg.key(id) ?: return@composable
            var code by remember { mutableStateOf("") }
            DisposableEffect(id) {
                WatchRecorder.presses(k) { c -> if (code.length < WatchCodes.MAX) code += c }
                onDispose { WatchRecorder.stop() }
            }
            Screen {
                item { ListHeader { Text("New pattern") } }
                item { Text(if (code.isEmpty()) "—" else WatchCodes.show(code), style = MaterialTheme.typography.display3, color = MaterialTheme.colors.primary) }
                item { Note("Press the ${k.label}: quick = short, hold = long. Or tap below.") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button({ if (code.length < WatchCodes.MAX) code += "S" }) { Text("•") }
                        Button({ if (code.length < WatchCodes.MAX) code += "L" }) { Text("▬") }
                        Button({ code = code.dropLast(1) }, colors = ButtonDefaults.secondaryButtonColors()) { Text("⌫") }
                    }
                }
                item {
                    val ok = code.length >= 2 && WatchCodes.standard.none { it.first == code }
                    Nav(if (ok) "Next: pick an action" else "Use at least two presses", primary = ok) {
                        if (ok) nav.navigate("pick/rule_${id}_$code")
                    }
                }
            }
        }

        composable("pick/{target}") { e ->
            val target = e.arguments?.getString("target") ?: return@composable
            Screen {
                item { ListHeader { Text("Pick an action") } }
                if (target != "quick") item { Nav("Nothing (clear)") { save(target, null); nav.done(target) } }
                WatchActionType.entries.filter { it != WatchActionType.NONE && it != WatchActionType.PHONE_ACTION }
                    .groupBy { it.group }.forEach { (group, types) ->
                        item { ListHeader { Text(group) } }
                        items(types) { t ->
                            Nav(t.label) {
                                when (t) {
                                    WatchActionType.OPEN_APP -> nav.navigate("apps/$target")
                                    WatchActionType.TIMER -> nav.navigate("timer/$target")
                                    WatchActionType.PHONE_TOGGLE -> nav.navigate("ptoggle/$target")
                                    WatchActionType.PHONE_FLOW -> nav.navigate("pflow/$target")
                                    else -> { save(target, WatchAction(t)); nav.done(target) }
                                }
                            }
                        }
                    }
                item { Note("More phone actions (any Plus Key action) can be set from the phone app.") }
            }
        }

        composable("apps/{target}") { e ->
            val target = e.arguments?.getString("target") ?: return@composable
            val apps by produceState(emptyList<com.pluskey.watch.WatchApp>()) { value = withContext(Dispatchers.IO) { W.app.launchableApps() } }
            Screen {
                item { ListHeader { Text("Open an app") } }
                items(apps) { a ->
                    Nav(a.label) { save(target, WatchAction(WatchActionType.OPEN_APP, a.pkg, "Open ${a.label}")); nav.done(target) }
                }
            }
        }

        composable("timer/{target}") { e ->
            val target = e.arguments?.getString("target") ?: return@composable
            Screen {
                item { ListHeader { Text("Timer length") } }
                items(listOf(1, 2, 3, 5, 10, 15, 20, 30, 45, 60)) { m ->
                    Nav("$m min") { save(target, WatchAction(WatchActionType.TIMER, "$m", "$m min timer")); nav.done(target) }
                }
            }
        }

        composable("ptoggle/{target}") { e ->
            val target = e.arguments?.getString("target") ?: return@composable
            Screen {
                item { ListHeader { Text("Phone toggle") } }
                if (phone.toggles.isEmpty()) item { Note("Open PlusKey on the phone once so its toggles show up here.") }
                items(phone.toggles) { (id, title) ->
                    Nav(title) { save(target, WatchAction(WatchActionType.PHONE_TOGGLE, id, "Phone: $title")); nav.done(target) }
                }
            }
        }

        composable("pflow/{target}") { e ->
            val target = e.arguments?.getString("target") ?: return@composable
            Screen {
                item { ListHeader { Text("Phone flow") } }
                if (phone.flows.isEmpty()) item { Note("No flows on the phone yet.") }
                items(phone.flows) { f ->
                    Nav(f) { save(target, WatchAction(WatchActionType.PHONE_FLOW, f, "Flow: $f")); nav.done(target) }
                }
            }
        }

        composable("quickedit") {
            Screen {
                item { ListHeader { Text("Quick menu items") } }
                items(cfg.quickMenu.indices.toList()) { i ->
                    val a = cfg.quickMenu[i]
                    Nav(a.title(), "Tap to remove") {
                        W.scope.launch { W.store.edit { c -> c.copy(quickMenu = c.quickMenu.filterIndexed { j, _ -> j != i }) } }
                    }
                }
                item { Nav("Add an item", primary = true) { nav.navigate("pick/quick") } }
            }
        }

        composable("phone") {
            fun run(t: WatchActionType, arg: String = "") = PhoneCall.run(ctx, t, arg)
            Screen {
                item { ListHeader { Text("Phone") } }
                item { Nav("Find my phone", primary = true) { run(WatchActionType.FIND_PHONE) } }
                item { Nav("Play / pause") { run(WatchActionType.PHONE_PLAY_PAUSE) } }
                item { Nav("Flashlight") { run(WatchActionType.PHONE_FLASHLIGHT) } }
                item { Nav("Test the link") { run(WatchActionType.NONE) } }
                if (phone.toggles.isNotEmpty()) item { ListHeader { Text("Toggles") } }
                items(phone.toggles) { (id, title) -> Nav(title) { run(WatchActionType.PHONE_TOGGLE, id) } }
                if (phone.flows.isNotEmpty()) item { ListHeader { Text("Flows") } }
                items(phone.flows) { f -> Nav(f) { run(WatchActionType.PHONE_FLOW, f) } }
            }
        }

        composable("settings") {
            Screen {
                item { ListHeader { Text("Settings") } }
                item {
                    val st by WatchShizuku.state.collectAsState()
                    val rep by WatchShizuku.report.collectAsState()
                    LaunchedEffect(Unit) { WatchShizuku.refresh() }
                    Column(Modifier.fillMaxWidth()) {
                        Chip(
                            onClick = {
                                if (st == WatchShizuku.State.NEEDS_PERMISSION) WatchShizuku.requestPermission() else WatchShizuku.refresh()
                            },
                            label = { Text("Shizuku") },
                            secondaryLabel = { Text(st.label) },
                            colors = if (st == WatchShizuku.State.READY) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            if (st == WatchShizuku.State.READY) rep.ifEmpty { "Mapped buttons no longer do their own job." }
                            else "With Shizuku running, mapped buttons stop doing their own job, and the main button can be mapped.",
                            style = MaterialTheme.typography.caption2, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                item {
                    val all = com.pluskey.watch.WatchInput.all
                    Chip(
                        onClick = {
                            val next = all[(all.indexOfFirst { it.first == cfg.input } + 1).mod(all.size)].first
                            W.scope.launch { W.store.edit { it.copy(input = next) } }
                        },
                        label = { Text("Button input") },
                        secondaryLabel = { Text(com.pluskey.watch.WatchInput.label(cfg.input) + " (tap to change)") },
                        colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    val h by WatchShizuku.hold.collectAsState()
                    ToggleChip(h, { WatchShizuku.setHold(it) },
                        label = { Text("Hold buttons") }, secondaryLabel = { Text(if (h) "Mapped buttons do only your action" else "Off: buttons do their own job too") },
                        modifier = Modifier.fillMaxWidth(),
                        toggleControl = { androidx.wear.compose.material.Switch(h) },
                        colors = ToggleChipDefaults.toggleChipColors())
                }
                item {
                    ToggleChip(cfg.vibrate, { v -> W.scope.launch { W.store.edit { it.copy(vibrate = v) } } },
                        label = { Text("Vibrate on press") }, modifier = Modifier.fillMaxWidth(),
                        toggleControl = { androidx.wear.compose.material.Switch(cfg.vibrate) },
                        colors = ToggleChipDefaults.toggleChipColors())
                }
                item { ListHeader { Text("Hold time: ${cfg.longPressMs} ms") } }
                item { Steps(cfg.longPressMs, 250..1000, 50) { v -> W.scope.launch { W.store.edit { it.copy(longPressMs = v) } } } }
                item { ListHeader { Text("Double-press gap: ${cfg.multiClickMs} ms") } }
                item { Steps(cfg.multiClickMs, 200..700, 50) { v -> W.scope.launch { W.store.edit { it.copy(multiClickMs = v) } } } }
            }
        }
    }
}

@Composable
private fun Steps(value: Int, range: IntRange, step: Int, onSet: (Int) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({ onSet((value - step).coerceIn(range)) }, colors = ButtonDefaults.secondaryButtonColors()) { Text("−") }
        Button({ onSet((value + step).coerceIn(range)) }, colors = ButtonDefaults.secondaryButtonColors()) { Text("+") }
    }
