package com.pluskey.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.apps.AppManager
import com.pluskey.apps.AppManager.App
import com.pluskey.apps.AppManager.Op
import com.pluskey.apps.AppManager.State
import com.pluskey.apps.Uad
import com.pluskey.battery.AppUsage
import com.pluskey.shell.ShizukuBridge
import com.pluskey.shell.ShizukuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The changes picked so far, and the run that applies them. Kept outside the page so leaving it loses nothing. */
private object AppQueue {
    val ops = mutableStateMapOf<String, Op>()
    /** Labels for the review list. */
    val labels = HashMap<String, String>()

    class Line(val pkg: String, val label: String, val op: Op) {
        var status by mutableStateOf<Boolean?>(null)
        var message by mutableStateOf("")
    }
    val lines = mutableStateListOf<Line>()
    var running by mutableStateOf(false)
    /** Bumped when a run finishes, so the list re-reads the phone. */
    var finished by mutableIntStateOf(0)

    fun toggle(a: App, op: Op) {
        if (ops[a.pkg] == op) ops.remove(a.pkg) else { ops[a.pkg] = op; labels[a.pkg] = a.label }
    }

    fun start(ctx: Context) {
        if (running) return
        lines.clear()
        ops.forEach { (pkg, op) -> lines += Line(pkg, labels[pkg] ?: pkg, op) }
        ops.clear()
        running = true
        // Runs on the app's own scope, so it finishes even if the page is left.
        com.pluskey.flow.FlowEngine.scope.launch {
            for (l in lines) {
                val (ok, out) = runCatching { AppManager.run(ctx, l.op, l.pkg) }.getOrElse { false to (it.message ?: "Failed") }
                l.status = ok
                l.message = out.lines().filter { it.isNotBlank() }.take(3).joinToString("\n")
            }
            running = false
            finished++
        }
    }
}

private enum class Kind(val label: String) {
    ALL("All"), SYSTEM("System"), DOWNLOADED("Downloaded"), OFF("Disabled/Frozen"), UNINSTALLED("Uninstalled"),
}

/** null level = any; NOT_LISTED = no entry in the list. */
private enum class LevelFilter(val label: String, val level: Uad.Level? = null) {
    ANY("Any level"),
    RECOMMENDED("Recommended", Uad.Level.RECOMMENDED),
    ADVANCED("Advanced", Uad.Level.ADVANCED),
    EXPERT("Expert", Uad.Level.EXPERT),
    UNSAFE("Unsafe", Uad.Level.UNSAFE),
    NOT_LISTED("Not listed"),
}

private fun levelColor(l: Uad.Level?) = when (l) {
    Uad.Level.RECOMMENDED -> Color(0xFF5BD68A)
    Uad.Level.ADVANCED -> Color(0xFFF2C94C)
    Uad.Level.EXPERT -> Color(0xFFFF9F43)
    Uad.Level.UNSAFE -> Color(0xFFFF5A5A)
    null -> Color(0xFF9A9AA5)
}

private fun prefs(ctx: Context) = ctx.getSharedPreferences("app_manager", Context.MODE_PRIVATE)

private fun openLink(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppManagerScreen(tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (!com.pluskey.Features.appManagement) {
        Text("App management isn't available.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    var accepted by remember { mutableStateOf(prefs(ctx).getBoolean("accepted", false)) }
    var askConsent by remember { mutableStateOf(!accepted) }

    if (askConsent) DisclaimerDialog(
        onConfirm = {
            prefs(ctx).edit().putBoolean("accepted", true).apply()
            accepted = true; askConsent = false
            Uad.refresh(ctx)
        },
        onDismiss = { askConsent = false },
    )

    Text("Uninstall, disable or freeze apps, including ones that came with the phone. Pick changes, review them, then apply. " +
        "Advice comes from UAD-ng's Universal Debloat List (Settings → App management).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (!accepted) {
        IconSection(com.pluskey.R.drawable.ic_t_shield, "Before you start") {
            Text("Read and accept the disclaimer to use App management.", style = MaterialTheme.typography.bodyMedium)
            Button({ askConsent = true }, Modifier.fillMaxWidth()) { Text("Read and accept") }
        }
        return
    }

    val shizuku by ShizukuBridge.state.collectAsState()
    var apps by remember { mutableStateOf(AppManager.cache) }
    var loading by remember { mutableStateOf(false) }
    var usageOk by remember { mutableStateOf(true) }
    LaunchedEffect(tick, shizuku, AppQueue.finished) {
        loading = true
        if (shizuku == ShizukuState.READY) AppUsage.grantUsageAccess(ctx)
        usageOk = AppUsage.hasUsageAccess(ctx)
        if (!Uad.loadCached(ctx) && !Uad.downloaded(ctx) && Uad.error == null) Uad.refresh(ctx)
        apps = runCatching { AppManager.load(ctx) }.getOrDefault(apps)
        loading = false
    }

    // ---- status ----
    if (shizuku != ShizukuState.READY) Text("Shizuku isn't connected: you can look and pick changes, but they can only be applied with it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    else if (!usageOk) Text("Couldn't get usage access, so last used and screen time are missing.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

    // The list only shows here when something's wrong with it; it's managed in Settings.
    if (Uad.busy && Uad.entries.isEmpty()) Text("Downloading the Universal Debloat List…",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else if (Uad.entries.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(Uad.error ?: "The Universal Debloat List isn't downloaded yet.", Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton({ Uad.refresh(ctx) }) { Text("Retry") }
    }

    // ---- filters ----
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(AppManager.Sort.LEAST_USED) }
    var kind by rememberSaveable { mutableStateOf(Kind.ALL) }
    var level by rememberSaveable { mutableStateOf(LevelFilter.ANY) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    // Search found an app: show just that one, opened.
    LaunchedEffect(Nav.seq) {
        val h = Nav.highlight
        if (h != null && h.startsWith("app:")) {
            val pkg = h.removePrefix("app:")
            query = pkg; kind = Kind.ALL; level = LevelFilter.ANY; open = pkg
        }
    }

    OutlinedTextField(query, { query = it; shown = PAGE }, Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text("Search apps or packages", maxLines = 1, overflow = TextOverflow.Ellipsis) })
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pick(sort.label, AppManager.Sort.entries, { it.label }, Modifier.weight(1f)) { sort = it; shown = PAGE }
        Pick(if (kind == Kind.ALL) "All apps" else kind.label, Kind.entries, { it.label }, Modifier.weight(1f)) { kind = it; shown = PAGE }
        Pick(level.label, LevelFilter.entries, { it.label }, Modifier.weight(1f)) { level = it; shown = PAGE }
    }

    val uad = remember(Uad.version, apps) { Uad.entries }
    val filtered = remember(apps, uad, query, sort, kind, level) {
        val q = query.trim()
        AppManager.sort(apps.filter { a ->
            val e = uad[a.pkg]
            (q.isEmpty() || a.label.contains(q, true) || a.pkg.contains(q, true)) &&
                when (kind) {
                    Kind.ALL -> true
                    Kind.SYSTEM -> a.systemLike && a.state != State.UNINSTALLED
                    Kind.DOWNLOADED -> !a.systemLike && a.state != State.UNINSTALLED
                    Kind.OFF -> a.state == State.DISABLED || a.state == State.FROZEN
                    Kind.UNINSTALLED -> a.state == State.UNINSTALLED
                } &&
                when (level) {
                    LevelFilter.ANY -> true
                    LevelFilter.NOT_LISTED -> e?.level == null
                    else -> e?.level == level.level
                }
        }, sort)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (loading && apps.isEmpty()) "Loading apps…" else "${filtered.size} app${if (filtered.size == 1) "" else "s"}",
            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loading) LinearProgressIndicator(Modifier.width(80.dp))
    }
    if (kind == Kind.UNINSTALLED) Text("Apps removed for you whose install file is still on the phone. Reinstall puts one back. " +
        "This reads the phone itself, so it works even after PlusKey is reinstalled.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    var risky by remember { mutableStateOf<Pair<App, Op>?>(null) }
    var launchMsg by remember { mutableStateOf<String?>(null) }
    filtered.take(shown).forEach { a ->
        AppRow(a, uad[a.pkg], open == a.pkg, AppQueue.ops[a.pkg],
            onOpen = { open = if (open == a.pkg) null else a.pkg },
            onPick = { op ->
                val lvl = uad[a.pkg]?.level
                if (op.destructive && AppQueue.ops[a.pkg] != op && (lvl == Uad.Level.EXPERT || lvl == Uad.Level.UNSAFE)) risky = a to op
                else AppQueue.toggle(a, op)
            },
            onLaunch = { scope.launch { launchMsg = AppManager.launch(ctx, a.pkg); AppQueue.finished++ } },
        )
    }
    if (filtered.size > shown) OutlinedButton({ shown += PAGE }, Modifier.fillMaxWidth()) {
        Text("Show more (${filtered.size - shown} left)")
    }
    launchMsg?.let { m -> AlertDialog({ launchMsg = null }, confirmButton = { TextButton({ launchMsg = null }) { Text("OK") } },
        title = { Text("Launch") }, text = { Text(m) }) }

    risky?.let { (a, op) ->
        RiskDialog(a, op, uad[a.pkg]?.level, onConfirm = { AppQueue.toggle(a, op); risky = null }, onDismiss = { risky = null })
    }
    // Room for the floating review button.
    if (AppQueue.ops.isNotEmpty()) Spacer(Modifier.height(64.dp))
}

private const val PAGE = 40

/** A drop-down filter: shows the current choice, tap to pick another. */
@Composable
private fun <T> Pick(current: String, options: List<T>, label: (T) -> String, modifier: Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            Text(current, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge)
            Text(" ▾", style = MaterialTheme.typography.labelLarge)
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            options.forEach { o ->
                val l = label(o)
                androidx.compose.material3.DropdownMenuItem({ Text(if (l == current) "✓  $l" else l) }, { open = false; onPick(o) })
            }
        }
    }
}

/** Settings → App management: the Universal Debloat List, and refreshing it by hand. */
@Composable
fun AppManagementCard() {
    if (!com.pluskey.Features.appManagement) return
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Uad.loadCached(ctx) }
    IconSection(com.pluskey.R.drawable.ic_t_apps, "App management") {
        if (!Uad.accepted(ctx)) {
            Text("Open App management from the menu to get started.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@IconSection
        }
        val v = Uad.version
        val n = remember(v) { Uad.entries.size }
        val date = remember(v) { Uad.listDate(ctx) }
        val fetched = remember(v) { Uad.fetchedAt(ctx) }
        Text("The Universal Debloat List from the Universal Debloater Alliance's UAD-ng project, with thanks. " +
            "It refreshes by itself when you open PlusKey.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(when {
            Uad.busy -> "Downloading…"
            n == 0 -> "Not downloaded yet"
            else -> "$n packages · " + (if (date > 0) "list updated ${day(date)}" else "list date unknown") +
                (if (fetched > 0) " · checked ${day(fetched)}" else "")
        }, style = MaterialTheme.typography.bodyMedium)
        Uad.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton({ Uad.refresh(ctx) }, enabled = !Uad.busy) { Text("Refresh now") }
            Spacer(Modifier.width(8.dp))
            TextButton({ openLink(ctx, Uad.PROJECT) }) { Text("UAD-ng on GitHub") }
        }
    }
}

private fun day(t: Long): String = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(t))

private fun lastUsedText(t: Long): String {
    if (t <= 0) return "Not used recently"
    val days = ((System.currentTimeMillis() - t) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "Used today"
        days == 1 -> "Used yesterday"
        days < 60 -> "Used $days days ago"
        else -> "Last used ${day(t)}"
    }
}

private fun timeText(ms: Long): String {
    if (ms < 60_000) return "no screen time in ${AppUsage.USE_DAYS} days"
    val m = ms / 60_000
    val text = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
    return "$text in ${AppUsage.USE_DAYS} days"
}

/** The app's icon, also for apps that are uninstalled for the user (their APK is still there). */
@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val pm = ctx.packageManager
                pm.getApplicationInfo(pkg, android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES).loadIcon(pm)
                    .toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, Modifier.size(40.dp)) }
            ?: Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp)))
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(text, Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRow(a: App, e: Uad.Entry?, expanded: Boolean, queued: Op?, onOpen: () -> Unit, onPick: (Op) -> Unit, onLaunch: () -> Unit) {
    val ctx = LocalContext.current
    val locked = AppManager.isLocked(a.pkg, ctx.packageName)
    val ops = AppManager.opsFor(a.pkg, a.state, ctx.packageName)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth().anchor("app:${a.pkg}").clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.pkg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (a.state == State.UNINSTALLED && !locked) FilledTonalButton({ onPick(Op.REINSTALL) }) {
                    Text(if (queued == Op.REINSTALL) "✓ Reinstall" else "Reinstall")
                } else Text(if (expanded) "▴" else "▾", color = muted)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Tag(if (a.system) "System" else if (a.service) "System service" else "Downloaded", muted)
                if (a.state != State.ENABLED) Tag(a.state.label, if (a.state == State.UNINSTALLED) MaterialTheme.colorScheme.error else Color(0xFFF2C94C))
                Tag(e?.level?.label ?: "Not listed", levelColor(e?.level))
                if (locked) Tag("Locked", MaterialTheme.colorScheme.primary)
                queued?.let { Tag("Will ${it.label.lowercase()}", MaterialTheme.colorScheme.primary) }
            }
            Text(lastUsedText(a.lastUsed) + " · " + timeText(a.foregroundMs), style = MaterialTheme.typography.bodySmall, color = muted)
            if (!expanded) return@Column

            if (e != null && e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall)
            else Text("Not in the Universal Debloat List, so there's no advice for this one.", style = MaterialTheme.typography.bodySmall, color = muted)
            e?.level?.let { Text("${it.label}: ${it.about}", style = MaterialTheme.typography.bodySmall, color = levelColor(it)) }
            if (locked) {
                Text("PlusKey never changes itself or Shizuku: it needs them to undo anything.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                return@Column
            }
            if (Op.UNINSTALL in ops && !a.system) Text("This app was downloaded, so uninstalling removes it completely: get it again from the store.",
                style = MaterialTheme.typography.bodySmall, color = muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ops.forEach { op ->
                    val on = queued == op
                    if (on) Button({ onPick(op) }) { Text("✓ ${op.label}") }
                    else OutlinedButton({ onPick(op) }, colors = if (op.destructive) ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.outlinedButtonColors()) { Text(op.label) }
                }
                if (a.state == State.FROZEN) FilledTonalButton(onLaunch) { Text("Launch") }
            }
            Text(if (queued != null) "Tap it again to take it off the list." else "Picking an action only adds it to the list: nothing changes until you review and confirm.",
                style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun DisclaimerDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var understood by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Before you use App management") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("App management can uninstall, disable and freeze apps, including ones that came with your phone. " +
                    "Removing the wrong app can break features or stop the phone from working properly.")
                Text("• PlusKey and its developer are not liable for any damage or problems that result from using it.")
                Text("• You are responsible for anything you remove, disable or freeze.")
                Text("• Confirming downloads the Universal Debloat List from the Universal Debloater Alliance's UAD-ng project " +
                    "on GitHub. It says what each app is and how safe it is to remove. Thanks to the UAD-ng team for making it.")
                TextButton({ openLink(ctx, Uad.PROJECT) }) { Text("UAD-ng on GitHub") }
                Row(Modifier.fillMaxWidth().clickable { understood = !understood }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(understood, { understood = it })
                    Text("I understand", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = { TextButton(onConfirm, enabled = understood) { Text("Confirm") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RiskDialog(a: App, op: Op, level: Uad.Level?, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var accept by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Not recommended", color = MaterialTheme.colorScheme.error) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${a.label} is marked ${level?.label ?: "risky"} in the Universal Debloat List: ${level?.about?.lowercase() ?: ""}.")
                Text("If you ${op.label.lowercase()} it, your phone may break: features can stop working, it can get stuck while starting, " +
                    "and it may need a factory reset.")
                Text("PlusKey and its developer are not liable for any damage, and we do not recommend doing this.",
                    fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().clickable { accept = !accept }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(accept, { accept = it })
                    Text("I accept the risk")
                }
            }
        },
        confirmButton = { TextButton(onConfirm, enabled = accept) { Text("Add to the list anyway", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/**
 * Floating "Review N changes" bar on the App management page, and the review, confirm and progress dialogs.
 * Lives in the main screen's frame so it stays above the page while it scrolls.
 */
@Composable
fun AppReviewBar(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var reviewing by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    var showRun by remember { mutableStateOf(false) }
    val n = AppQueue.ops.size

    if (n > 0 && !AppQueue.running) Button({ reviewing = true }, modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text("Review $n change${if (n == 1) "" else "s"}", fontWeight = FontWeight.SemiBold)
    }

    if (reviewing) AlertDialog(
        onDismissRequest = { reviewing = false },
        title = { Text("Review changes") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (AppQueue.ops.isEmpty()) Text("Nothing left on the list.")
                AppQueue.ops.toList().sortedBy { AppQueue.labels[it.first] ?: it.first }.forEach { (pkg, op) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(AppQueue.labels[pkg] ?: pkg, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("${op.label} · $pkg", style = MaterialTheme.typography.bodySmall,
                                color = if (op.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton({ AppQueue.ops.remove(pkg) }) { Text("✕") }
                    }
                }
            }
        },
        confirmButton = { TextButton({ reviewing = false; sure = true }, enabled = AppQueue.ops.isNotEmpty()) { Text("Confirm") } },
        dismissButton = { TextButton({ reviewing = false }) { Text("Back") } },
    )

    if (sure) AlertDialog(
        onDismissRequest = { sure = false },
        title = { Text("Are you sure?") },
        text = { Text("PlusKey will now ${if (n == 1) "make this change" else "make these $n changes"}, one app at a time. " +
            "You are responsible for what they do to your phone.") },
        confirmButton = { TextButton({ sure = false; showRun = true; AppQueue.start(ctx) }) { Text("Yes, apply") } },
        dismissButton = { TextButton({ sure = false }) { Text("Cancel") } },
    )

    if (showRun || AppQueue.running) {
        val done = AppQueue.lines.count { it.status != null }
        AlertDialog(
            onDismissRequest = { if (!AppQueue.running) showRun = false },
            title = { Text(if (AppQueue.running) "Applying changes…" else "Done") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator({ if (AppQueue.lines.isEmpty()) 1f else done / AppQueue.lines.size.toFloat() }, Modifier.fillMaxWidth())
                    Text("$done of ${AppQueue.lines.size}", style = MaterialTheme.typography.labelLarge)
                    AppQueue.lines.forEach { l ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(when (l.status) { null -> "…"; true -> "✓"; false -> "✕" }, Modifier.width(22.dp),
                                    color = when (l.status) { true -> Color(0xFF5BD68A); false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.onSurfaceVariant })
                                Text("${l.op.label}: ${l.label}", style = MaterialTheme.typography.bodyMedium)
                            }
                            if (l.status == false && l.message.isNotBlank()) Text(l.message, Modifier.padding(start = 22.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ showRun = false }, enabled = !AppQueue.running) { Text("Close") } },
        )
    }
}
