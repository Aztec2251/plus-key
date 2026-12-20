package com.pluskey

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Messages from the developer, without an update. PlusKey reads `announcement.md` from the repo when it opens
 * and shows it once. The first line is the announcement's number: a higher number than the last one seen is
 * a new announcement; editing the text without changing the number fixes it quietly.
 *
 * ```
 * 3
 * # Title
 * button: Try it | apps        (optional: a page of PlusKey, or a link)
 * until: 2027-01-31            (optional: stop showing it after this day)
 * The message. **bold** and [links](https://…) work.
 * ```
 */
object Announcements {
    private const val URL_TEXT = "https://raw.githubusercontent.com/${Updater.REPO}/main/announcement.md"
    private const val RECHECK_MS = 15 * 60_000L
    private var lastCheck = 0L

    data class Announcement(
        val number: Int,
        val title: String,
        val body: String,
        val buttonLabel: String? = null,
        /** A page of PlusKey (its name, e.g. "apps" or "App management") or an http(s) link. */
        val buttonTarget: String? = null,
        val until: LocalDate? = null,
    )

    /** null: nothing to show (empty file, number 0 or missing, or no text). */
    fun parse(text: String): Announcement? {
        val lines = text.replace("\r", "").lines().dropWhile { it.isBlank() }
        val number = lines.firstOrNull()?.trim()?.trimStart('#')?.trim()?.toIntOrNull() ?: return null
        if (number <= 0) return null
        val rest = lines.drop(1).dropWhile { it.isBlank() }
        val title = rest.firstOrNull()?.trim()?.replace(Regex("^#+\\s*"), "") ?: return null
        var label: String? = null
        var target: String? = null
        var until: LocalDate? = null
        val body = ArrayList<String>()
        for (l in rest.drop(1)) {
            val t = l.trim()
            val opt = Regex("^(button|until)\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE).find(t)
            // Options are only read before the message starts, so a sentence like "until: …" later stays text.
            if (opt != null && body.none { it.isNotBlank() }) {
                val v = opt.groupValues[2].trim()
                when (opt.groupValues[1].lowercase()) {
                    "button" -> {
                        val parts = v.split('|', limit = 2).map { it.trim() }
                        if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) { label = parts[0]; target = parts[1] }
                    }
                    "until" -> until = runCatching { LocalDate.parse(v) }.getOrNull()
                }
            } else body += l.trimEnd()
        }
        if (title.isBlank()) return null
        return Announcement(number, title, body.joinToString("\n").trim(), label, target, until)
    }

    /** Whether it should pop up: newer than the last one seen, and not past its end date. */
    fun shouldShow(a: Announcement, lastSeen: Int, today: LocalDate): Boolean =
        a.number > lastSeen && (a.until == null || !today.isAfter(a.until))

    val current = MutableStateFlow<Announcement?>(null)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("announcements", Context.MODE_PRIVATE)

    /** Each time the app comes to the front (at most every 15 minutes), with the same switch as update checks. */
    fun autoCheck(ctx: Context) {
        if (!Store.current.updateCheck || current.value != null) return
        val online = runCatching {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(false)
        val now = System.currentTimeMillis()
        if (!online || now - lastCheck < RECHECK_MS) return
        lastCheck = now
        val app = ctx.applicationContext
        FlowEngine.scope.launch {
            val a = runCatching { withContext(Dispatchers.IO) { fetch() } }.getOrNull()?.let(::parse) ?: return@launch
            if (shouldShow(a, prefs(app).getInt("seen", 0), LocalDate.now())) current.value = a
        }
    }

    private fun fetch(): String {
        val c = (URL(URL_TEXT).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "PlusKey")
            useCaches = false
        }
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText().take(20_000) }
        } finally { c.disconnect() }
    }

    /** Closed (or its button used): never shown again. */
    fun dismiss(ctx: Context) {
        current.value?.let { prefs(ctx).edit().putInt("seen", maxOf(it.number, prefs(ctx).getInt("seen", 0))).apply() }
        current.value = null
    }
}
