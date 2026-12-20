package com.pluskey.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.pluskey.Announcements
import com.pluskey.R
import com.pluskey.Updater

/** A page of PlusKey named by an announcement's button ("apps", "Battery", "App management"…). */
fun pageNamed(t: String): Page? =
    Page.entries.firstOrNull { (it.name.equals(t, true) || it.label.equals(t, true)) && it.available }

/** The little Markdown announcements and update notes use: **bold**, [links](https://…), bare links, "- " bullets, # headings. */
@Composable
internal fun richText(md: String): AnnotatedString {
    val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    val token = Regex("""\*\*(.+?)\*\*|\[([^\]]+)]\((https?://[^)\s]+)\)|(https?://[^\s)]+)""")
    return buildAnnotatedString {
        md.lines().forEachIndexed { i, raw ->
            if (i > 0) append("\n")
            var line = raw.trim()
            val heading = line.startsWith("#")
            line = line.replace(Regex("^#+\\s*"), "").replace(Regex("^[-*]\\s+"), "• ")
            val start = length
            var at = 0
            for (m in token.findAll(line)) {
                append(line.substring(at, m.range.first))
                when {
                    m.groupValues[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.groupValues[1]) }
                    m.groupValues[2].isNotEmpty() -> withLink(LinkAnnotation.Url(m.groupValues[3], link)) { append(m.groupValues[2]) }
                    else -> withLink(LinkAnnotation.Url(m.groupValues[4], link)) { append(m.groupValues[4]) }
                }
                at = m.range.last + 1
            }
            append(line.substring(at))
            if (heading) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
        }
    }
}

/** The announcement pop-up. Waits while an update pop-up is up, so the two never stack. */
@Composable
fun AnnouncementDialog() {
    val ctx = LocalContext.current
    val a by Announcements.current.collectAsState()
    val updatePrompt by Updater.prompt.collectAsState()
    val ann = a ?: return
    if (updatePrompt) return
    val target = ann.buttonTarget
    val page = target?.let(::pageNamed)
    val url = target?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    AlertDialog(
        onDismissRequest = { Announcements.dismiss(ctx) },
        title = { Text(ann.title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ann.body.isNotBlank()) Text(richText(ann.body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ann.buttonLabel != null && (page != null || url != null)) {
                    TextButton({ Announcements.dismiss(ctx) }) { Text("Close") }
                    FilledTonalButton({
                        Announcements.dismiss(ctx)
                        if (page != null) Nav.go(page)
                        else runCatching {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text(ann.buttonLabel) }
                } else FilledTonalButton({ Announcements.dismiss(ctx) }) { Text("OK") }
            }
        },
    )
}

object Feedback {
    const val EMAIL = "Sumdev.414@gmail.com"

    /** Filled in below the message so the version and phone don't have to be asked for. */
    fun details() = "PlusKey ${Updater.current}\n" +
        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
        "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

    /** For bug reports: how buttons are running, and the last crash or caught error, so problems can be found. */
    fun diagnostics(ctx: Context): String {
        val a11y = when {
            com.pluskey.model.Store.current.shizukuOnly -> "Shizuku only"
            !Setup.accessibilityOn(ctx) -> "off"
            Setup.accessibilityRunning() -> "on, running"
            else -> "on, NOT running"
        }
        val shizuku = com.pluskey.shell.ShizukuBridge.state.value.label
        val crash = com.pluskey.CrashLog.read(ctx)?.lines()?.take(18)?.joinToString("\n")
        val error = com.pluskey.CrashLog.lastError(ctx)?.lines()?.take(10)?.joinToString("\n")
        return "Button access: $a11y · $shizuku" +
            (crash?.let { "\n\nLast crash:\n$it" } ?: "") + (error?.let { "\n\nLast error:\n$it" } ?: "")
    }

    fun send(ctx: Context, kind: String) {
        val subject = "PlusKey $kind (${Updater.current})"
        val extra = if (kind == "bug report") "\n${diagnostics(ctx)}" else ""
        val body = "\n\n\n---\n${details()}$extra"
        val uri = Uri.parse("mailto:$EMAIL?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}")
        val i = Intent(Intent.ACTION_SENDTO, uri)
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure {
            copy(ctx)
            Toast.makeText(ctx, "No email app found. The address was copied: $EMAIL", Toast.LENGTH_LONG).show()
        }
    }

    fun copy(ctx: Context) {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("PlusKey feedback", EMAIL))
    }
}

/** Settings → Feedback: opens an email to the developer, with the version and phone filled in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackCard() {
    val ctx = LocalContext.current
    IconSection(R.drawable.ic_t_message, "Feedback") {
        Text("Found a bug or have an idea? Send an email. Your PlusKey version and phone model are added at the bottom; " +
            "you can attach screenshots in your email app.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ Feedback.send(ctx, "bug report") }) { Text("Report a problem") }
            FilledTonalButton({ Feedback.send(ctx, "idea") }) { Text("Suggest an idea") }
        }
        TextButton({ Feedback.copy(ctx); Toast.makeText(ctx, "Copied ${Feedback.EMAIL}", Toast.LENGTH_SHORT).show() }) {
            Text(Feedback.EMAIL)
        }
    }
}
