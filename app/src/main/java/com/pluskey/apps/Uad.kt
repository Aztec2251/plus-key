package com.pluskey.apps

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Universal Debloat List from the Universal Debloater Alliance's UAD-ng project: what each package is
 * and how safe it is to remove. Never shipped inside PlusKey: it's downloaded from their GitHub only after
 * the user agrees, then kept in app storage.
 */
object Uad {
    const val PROJECT = "https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation"
    private const val PATH = "resources/assets/uad_lists.json"
    const val LIST_URL = "https://raw.githubusercontent.com/Universal-Debloater-Alliance/" +
        "universal-android-debloater-next-generation/main/$PATH"
    private const val COMMITS = "https://api.github.com/repos/Universal-Debloater-Alliance/" +
        "universal-android-debloater-next-generation/commits?path=$PATH&per_page=1"
    private const val FILE = "uad_lists.json"
    /** The list is about 1.6 MB; refuse anything absurd. */
    private const val MAX_BYTES = 16L * 1024 * 1024

    enum class Level(val label: String, val about: String) {
        RECOMMENDED("Recommended", "Safe to remove for most people"),
        ADVANCED("Advanced", "Removing it may break a feature you use"),
        EXPERT("Expert", "Removing it may break important features"),
        UNSAFE("Unsafe", "Removing it can break the phone or stop it from starting"),
        ;

        companion object {
            fun of(s: String?) = entries.firstOrNull { it.label.equals(s?.trim(), ignoreCase = true) }
        }
    }

    data class Entry(val level: Level?, val list: String, val description: String)

    /** Reads the list's JSON: { "package": { "removal": "...", "list": "...", "description": "..." }, ... }. */
    internal fun parse(text: String): Map<String, Entry> {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, Entry>(root.size * 2)
        for ((pkg, v) in root) {
            val o = v as? JsonObject ?: continue
            if (pkg.isBlank()) continue
            out[pkg.trim()] = Entry(
                level = Level.of(o.str("removal")),
                list = o.str("list").orEmpty(),
                description = o.str("description").orEmpty().trim(),
            )
        }
        return out
    }

    /** The newest commit's date from GitHub's commits API, in ms. */
    internal fun parseCommitDate(json: String): Long? = runCatching {
        val first = Json.parseToJsonElement(json).jsonArray.firstOrNull()?.jsonObject ?: return null
        val date = first["commit"]?.jsonObject?.get("committer")?.jsonObject?.str("date") ?: return null
        java.time.Instant.parse(date).toEpochMilli()
    }.getOrNull()

    private fun JsonObject.str(k: String) = runCatching { this[k]?.jsonPrimitive?.content }.getOrNull()

    // ---------- refreshing ----------

    /** A download is running. */
    var busy by androidx.compose.runtime.mutableStateOf(false)
        private set
    /** The last download's error, if it failed. */
    var error by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    /** Bumped when the list changes, so screens re-read it. */
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** The user agreed to App management's disclaimer (which covers downloading this list). */
    fun accepted(ctx: Context) = ctx.getSharedPreferences("app_manager", Context.MODE_PRIVATE).getBoolean("accepted", false)

    /** Downloads the list in the background (only after the user agreed to it). */
    fun refresh(ctx: Context) {
        if (busy || !accepted(ctx)) return
        busy = true
        val app = ctx.applicationContext
        com.pluskey.flow.FlowEngine.scope.launch {
            error = download(app)
            busy = false
            version++
        }
    }

    /** At most once an hour, so opening PlusKey often doesn't keep downloading 1.6 MB. */
    private const val AUTO_MS = 3_600_000L

    /** Opening PlusKey keeps the list current. */
    fun autoRefresh(ctx: Context) {
        if (!com.pluskey.Features.appManagement || !accepted(ctx)) return
        if (System.currentTimeMillis() - fetchedAt(ctx) < AUTO_MS && downloaded(ctx)) return
        refresh(ctx)
    }

    // ---------- storage ----------

    @Volatile var entries: Map<String, Entry> = emptyMap()
        private set

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("uad", Context.MODE_PRIVATE)

    fun downloaded(ctx: Context) = file(ctx).isFile
    /** When the list itself last changed on GitHub (0 = unknown). */
    fun listDate(ctx: Context) = prefs(ctx).getLong("list_date", 0)
    /** When PlusKey downloaded it. */
    fun fetchedAt(ctx: Context) = prefs(ctx).getLong("fetched", 0)

    /** Loads the saved copy, if there is one. */
    suspend fun loadCached(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        if (entries.isNotEmpty()) return@withContext true
        val f = file(ctx).takeIf { it.isFile } ?: return@withContext false
        val parsed = parse(runCatching { f.readText() }.getOrDefault(""))
        if (parsed.isNotEmpty()) { entries = parsed; version++ }
        parsed.isNotEmpty()
    }

    /** Downloads the list and saves it. Returns an error message, or null when it worked. */
    suspend fun download(ctx: Context): String? = withContext(Dispatchers.IO) {
        val text = runCatching { get(LIST_URL) }.getOrElse { return@withContext "Couldn't download the list: ${it.message ?: it}" }
        val parsed = parse(text)
        if (parsed.size < 100) return@withContext "The downloaded list looks wrong (only ${parsed.size} entries)"
        val f = file(ctx)
        val tmp = File(f.parentFile, "$FILE.tmp")
        runCatching { tmp.writeText(text); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } }
            .onFailure { return@withContext "Couldn't save the list: ${it.message}" }
        entries = parsed
        // The list's own date is nice to have, not needed: a failure here keeps the old one.
        val date = runCatching { parseCommitDate(get(COMMITS)) }.getOrNull()
        val edit = prefs(ctx).edit().putLong("fetched", System.currentTimeMillis())
        if (date != null) edit.putLong("list_date", date)
        edit.apply()
        null
    }

    private fun get(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true; connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "PlusKey")
        }
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            if (c.contentLengthLong > MAX_BYTES) error("file too big")
            val bytes = c.inputStream.use { s ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > MAX_BYTES) error("file too big")
                }
                buf.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }
}
