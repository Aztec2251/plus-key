package com.pluskey.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pluskey.R
import com.pluskey.Updater
import com.pluskey.model.Store

/** GitHub release notes (Markdown) as plain readable text. */
fun plainNotes(md: String) = md.lines().joinToString("\n") { l ->
    l.trim().replace("**", "").replace("__", "").replace("`", "")
        .replace(Regex("^#+\\s*"), "").replace(Regex("^[-*]\\s+"), "• ")
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
}.replace(Regex("\n{3,}"), "\n\n").trim()

/**
 * The update pop-up (on opening the app, when a new release is out) and, once you've chosen to update,
 * a progress card at the top of the page.
 */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val s by Updater.state.collectAsState()
    val prompt by Updater.prompt.collectAsState()
    val a = s as? Updater.State.Available
    if (a != null && prompt) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { Updater.later(ctx) },
            title = { Text("PlusKey ${a.version} is out") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("You have ${Updater.current}." + if (a.size > 0) " Download %.1f MB.".format(a.size / 1_048_576.0) else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("What's new", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(richText(a.notes.trim().ifBlank { "No summary for this release." }), style = MaterialTheme.typography.bodyMedium)
                    if (!Updater.canInstall(ctx)) Text("Android will first ask you to allow PlusKey to install apps (once).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    FilledTonalButton({
                        if (Updater.canInstall(ctx)) Updater.install(ctx) else ctx.startActivity(Updater.allowInstallIntent(ctx))
                    }) { Text("Update now") }
                    TextButton({ Updater.later(ctx) }) { Text("Remind me later") }
                    TextButton({ Updater.skip(ctx) }) { Text("Don't show again for this version") }
                }
            },
        )
    }
    when (s) {
        is Updater.State.Downloading, is Updater.State.Installing, is Updater.State.Failed ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { UpdateBody(s, banner = true) }
            }
        else -> Unit
    }
}



@Composable
private fun UpdateBody(s: Updater.State, banner: Boolean) {
    val ctx = LocalContext.current
    when (s) {
        is Updater.State.Available -> {
            Text("PlusKey ${s.version} is available", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (s.version == Updater.skipped(ctx)) Text("You chose not to be reminded about this version.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(richText(s.notes.trim().ifBlank { "No summary for this release." }), style = MaterialTheme.typography.bodySmall)
            if (!Updater.canInstall(ctx)) Text("First allow PlusKey to install apps — Android asks once, then come back and tap Update now.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({
                    if (Updater.canInstall(ctx)) Updater.install(ctx) else ctx.startActivity(Updater.allowInstallIntent(ctx))
                }) { Text(if (Updater.canInstall(ctx)) "Update now" else "Allow installing") }
                TextButton({ Updater.later(ctx) }) { Text("Not now") }
            }
        }
        is Updater.State.Downloading -> {
            Text("Downloading PlusKey ${s.version}… ${(s.progress * 100).toInt()}%", fontWeight = FontWeight.SemiBold)
            LinearProgressIndicator({ s.progress }, Modifier.fillMaxWidth())
        }
        is Updater.State.Installing -> Text("Installing PlusKey ${s.version}… confirm on the next screen. The app restarts when it's done.",
            fontWeight = FontWeight.SemiBold)
        is Updater.State.Failed -> {
            Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ Updater.check(ctx) }) { Text("Try again") }
                TextButton({
                    ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Updater.PAGE))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open GitHub") }
                if (banner) TextButton({ Updater.state.value = Updater.State.Idle }) { Text("Dismiss") }
            }
        }
        is Updater.State.Checking -> Text("Checking GitHub…", style = MaterialTheme.typography.bodySmall)
        is Updater.State.UpToDate -> Text("You have the latest version (${s.version}).", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary)
        Updater.State.Idle -> Unit
    }
}

@Composable
fun UpdateCard() {
    val ctx = LocalContext.current
    val cfg by Store.config.collectAsState()
    val s by Updater.state.collectAsState()
    IconSection(R.drawable.ic_t_settings, "Updates") {
        Text("PlusKey ${Updater.current}", fontWeight = FontWeight.SemiBold)
        SwitchRow("Check for updates", cfg.updateCheck) { v -> Store.update { it.copy(updateCheck = v) } }
        Text("Asks GitHub for the latest release and any news from the developer when you open the app, and every few hours " +
            "in the background, only when you're online. A notification tells you when there's a new version. Nothing about you is sent.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (cfg.updateCheck) {
            SwitchRow("Install updates by themselves", cfg.autoInstallUpdates) { v -> Store.update { it.copy(autoInstallUpdates = v) } }
            Text("Needs Shizuku. Installs while the screen is off, only once it's checked the update is signed by the same " +
                "developer as your copy. Without Shizuku you still get the notification.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        UpdateBody(s, banner = false)
        if (s !is Updater.State.Downloading && s !is Updater.State.Installing && s !is Updater.State.Available)
            OutlinedButton({ Updater.check(ctx) }, enabled = s !is Updater.State.Checking) { Text("Check now") }
    }
}
