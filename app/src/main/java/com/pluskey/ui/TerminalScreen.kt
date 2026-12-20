package com.pluskey.ui

import androidx.compose.runtime.remember
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pluskey.R
import com.pluskey.shell.ShizukuBridge
import com.pluskey.shell.ShizukuState
import com.pluskey.shell.Terminal

private val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp)
private const val PREVIEW = 20_000

fun copyText(ctx: Context, text: String, what: String = "Copied") {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("PlusKey terminal", text))
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, what, Toast.LENGTH_SHORT).show()
}

private fun shareText(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun TerminalScreen() {
    val ctx = LocalContext.current
    val shizuku by ShizukuBridge.state.collectAsState()
    val entries by Terminal.entries.collectAsState()
    val recent by Terminal.recent.collectAsState()
    val timeout by Terminal.timeout.collectAsState()
    var cmd by rememberSaveable { mutableStateOf("") }
    var showRecent by rememberSaveable { mutableStateOf(false) }
    val busy = entries.any { it.running }
    val ready = shizuku == ShizukuState.READY

    var logcat by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (ready) Color(0xFF4CD07D) else Color(0xFFFFB020), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(if (ready) "Connected (ADB shell)" else "Shizuku not connected",
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        // Small switch between the shell and the live log, so the log stays out of the way.
        TextButton({ logcat = !logcat }) { Text(if (logcat) "Shell" else "Logcat", style = MaterialTheme.typography.labelLarge) }
    }
    if (logcat) { LogcatView(mono.copy(fontSize = 11.sp, lineHeight = 14.sp)); return }

    OutlinedTextField(
        cmd, { cmd = it }, Modifier.fillMaxWidth(),
        label = { Text("Shell command") },
        placeholder = { Text("settings get system screen_off_timeout", style = mono) },
        textStyle = mono, minLines = 2, maxLines = 10,
        trailingIcon = if (cmd.isNotEmpty()) {
            { IconButton({ cmd = "" }) { Icon(painterResource(R.drawable.ic_close), "Clear") } }
        } else null,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({ Terminal.run(cmd) }, Modifier.weight(1f), enabled = cmd.isNotBlank() && !busy) { Text("Run") }
        OutlinedButton({ Terminal.cancel() }, Modifier.weight(1f), enabled = busy) { Text("Cancel") }
    }
    Text("Stop after", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(10 to "10 s", 60 to "1 min", 300 to "5 min", 0 to "Never").forEach { (s, l) ->
            FilterChip(
                timeout == s, { Terminal.setTimeout(s) },
                { Text(l, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                Modifier.weight(1f),
            )
        }
    }

    val favorites by Terminal.favorites.collectAsState()
    val font by Terminal.fontSize.collectAsState()
    val wrap by Terminal.wrap.collectAsState()
    val style = mono.copy(fontSize = font.sp, lineHeight = (font + 5).sp)
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(Terminal.transcript().toByteArray()) }
            android.widget.Toast.makeText(ctx, "Saved", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // One drawer open at a time: recent, favorites, handy commands, options.
    var drawer by rememberSaveable { mutableStateOf(-1) }
    // Search can open the Scripts drawer.
    LaunchedEffect(Nav.seq) { if (Nav.takeDetail(Page.TERMINAL) == "scripts") drawer = 2 }
    val drawers = listOf("Recent", "Saved", "Scripts", "Handy", "More")
    val scripts = com.pluskey.model.Store.config.collectAsState().value.scripts
    var naming by remember { mutableStateOf(false) }
    // Chips keep their natural width and the row scrolls sideways if needed, so names are never cut off.
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        drawers.forEachIndexed { i, l ->
            FilterChip(drawer == i, { drawer = if (drawer == i) -1 else i }, { Text(l, maxLines = 1, softWrap = false) })
        }
    }
    @Composable
    fun CommandList(items: List<Pair<String, String>>, empty: String, trailing: @Composable (String) -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(vertical = 4.dp)) {
                if (items.isEmpty()) Text(empty, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                items.forEach { (title, c) ->
                    Row(Modifier.fillMaxWidth().anchor("cmd:$c").clickable { cmd = c }.padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.bodyMedium)
                            Text(c, style = mono, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (title.isNotEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
                        }
                        trailing(c)
                    }
                }
            }
        }
    }
    when (drawer) {
        0 -> CommandList(recent.map { "" to it }, "Commands you run show up here.") { c ->
            IconButton({ Terminal.forget(c) }) { Icon(painterResource(R.drawable.ic_close), "Forget", Modifier.size(18.dp)) }
        }
        1 -> CommandList(favorites.map { "" to it }, "Tap the star on a result to keep its command here.") { c ->
            IconButton({ Terminal.toggleFavorite(c) }) { Icon(painterResource(R.drawable.ic_t_star), "Remove", Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary) }
        }
        2 -> {
            CommandList(scripts.map { it.name to it.cmd }, "Save a command as a script to run it with one tap. Scripts can also go on a " +
                "button or in the quick menu (Run a saved script).") { c ->
                IconButton({ cmd = c; Terminal.run(c) }, enabled = !busy) { Icon(painterResource(R.drawable.ic_play), "Run", Modifier.size(20.dp)) }
                IconButton({ com.pluskey.model.Store.update { s -> s.copy(scripts = s.scripts.filterNot { it.cmd == c }) } }) {
                    Icon(painterResource(R.drawable.ic_close), "Delete", Modifier.size(18.dp))
                }
            }
            OutlinedButton({ naming = true }, Modifier.fillMaxWidth(), enabled = cmd.isNotBlank()) {
                Text(if (cmd.isBlank()) "Type a command above to save it" else "Save this command as a script")
            }
        }
        3 -> CommandList(Terminal.library, "") { c ->
            IconButton({ cmd = c; Terminal.run(c) }, enabled = !busy) { Icon(painterResource(R.drawable.ic_play), "Run", Modifier.size(20.dp)) }
        }
        4 -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Text size $font", Modifier.weight(1f))
                    OutlinedButton({ Terminal.setFont(font - 1) }) { Text("A−") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton({ Terminal.setFont(font + 1) }) { Text("A+") }
                }
                SwitchRow("Wrap long lines", wrap) { Terminal.setWrap(it) }
                OutlinedButton({ save.launch("pluskey-terminal.txt") }, Modifier.fillMaxWidth(), enabled = entries.any { !it.running }) {
                    Text("Save all output to a file")
                }
            }
        }
    }

    if (naming) {
        var name by remember { mutableStateOf(cmd.trim().lineSequence().first().take(30)) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save as script") },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton({
                    val c = cmd
                    com.pluskey.model.Store.update { s -> s.copy(scripts = s.scripts + com.pluskey.model.Script(name = name.ifBlank { "Script" }, cmd = c)) }
                    naming = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ naming = false }) { Text("Cancel") } },
        )
    }

    if (entries.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Output", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (entries.size > 1) TextButton({ copyText(ctx, Terminal.transcript(), "Copied everything") }) { Text("Copy all") }
            TextButton({ Terminal.clear() }) { Text("Clear") }
        }
    }
    entries.forEach { e -> OutputCard(e, style, wrap, favorites.contains(e.cmd.trim()), onReuse = { cmd = e.cmd }) }
}

@Composable
private fun OutputCard(e: Terminal.Entry, mono: TextStyle, wrap: Boolean, fav: Boolean, onReuse: () -> Unit) {
    val ctx = LocalContext.current
    var full by rememberSaveable(e.id) { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E26)),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ copyText(ctx, e.asText()) }, enabled = !e.running) {
                    Icon(painterResource(R.drawable.ic_copy), null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy")
                }
                TextButton({ shareText(ctx, e.asText()) }, enabled = !e.running) {
                    Icon(painterResource(R.drawable.ic_share), null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share")
                }
                Spacer(Modifier.weight(1f))
                IconButton({ Terminal.toggleFavorite(e.cmd) }) {
                    Icon(painterResource(R.drawable.ic_t_star), "Favorite", Modifier.size(20.dp),
                        tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                }
                IconButton(onReuse) { Icon(painterResource(R.drawable.ic_history), "Edit again", Modifier.size(20.dp)) }
                if (!e.running) IconButton({ Terminal.remove(e.id) }) {
                    Icon(painterResource(R.drawable.ic_close), "Remove", Modifier.size(18.dp))
                }
            }
            SelectionContainer {
                Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("$ " + e.cmd, style = mono, color = MaterialTheme.colorScheme.primary)
                    if (e.output.isNotEmpty()) {
                        val shown = if (full || e.output.length <= PREVIEW) e.output else e.output.take(PREVIEW)
                        if (wrap) Text(shown, style = mono)
                        else Text(shown, style = mono, softWrap = false,
                            modifier = Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()))
                    } else if (!e.running) {
                        Text("(no output)", style = mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!full && e.output.length > PREVIEW) TextButton({ full = true }) {
                Text("Show all ${e.output.length / 1000}k characters (Copy always copies everything)")
            }
            Spacer(Modifier.size(6.dp))
            if (e.running) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp))
            } else {
                val ok = e.code == 0
                Text("exit ${e.code} · ${e.ms} ms", style = mono,
                    color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFFF8A80))
            }
        }
    }
}
