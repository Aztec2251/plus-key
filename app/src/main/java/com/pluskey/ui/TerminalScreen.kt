package com.pluskey.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Card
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

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(if (ready) Color(0xFF4CD07D) else Color(0xFFFFB020), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(if (ready) "Shell: connected (runs as ADB shell)" else "Shell: Shizuku not connected",
            style = MaterialTheme.typography.bodyMedium)
    }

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

    if (recent.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent commands (${recent.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton({ showRecent = !showRecent }) { Text(if (showRecent) "Hide" else "Show") }
        }
        if (showRecent) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(vertical = 4.dp)) {
                recent.forEach { r ->
                    Row(Modifier.fillMaxWidth().clickable { cmd = r }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(r, style = mono, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton({ Terminal.forget(r) }) { Icon(painterResource(R.drawable.ic_close), "Forget", Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }

    if (entries.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Output", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (entries.size > 1) TextButton({
                copyText(ctx, entries.filterNot { it.running }.reversed().joinToString("\n\n") { it.asText() }, "Copied everything")
            }) { Text("Copy all") }
            TextButton({ Terminal.clear() }) { Text("Clear") }
        }
    }
    entries.forEach { e -> OutputCard(e, onReuse = { cmd = e.cmd }) }
}

@Composable
private fun OutputCard(e: Terminal.Entry, onReuse: () -> Unit) {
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
                        Text(shown, style = mono)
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
