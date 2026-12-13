package com.pluskey

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Updates from GitHub: checks the latest release when the app opens (at most every few hours, only with internet),
 * downloads its PlusKey.apk, makes sure it's signed with the same key as this copy, and hands it to Android's
 * installer (you confirm once).
 */
object Updater {
    const val REPO = "Aztec2251/plus-key"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE = "https://github.com/$REPO/releases/latest"
    private const val SNOOZE_MS = 24 * 3_600_000L
    /** PlusKey keeps running in the background, so "on open" means every time the app comes to the front. */
    private const val RECHECK_MS = 15 * 60_000L
    private var lastAuto = 0L
    private const val ACTION_INSTALLED = "com.pluskey.UPDATE_STATUS"

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        data class Available(val version: String, val notes: String, val url: String, val size: Long) : State
        data class Downloading(val version: String, val progress: Float) : State
        data class Installing(val version: String) : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    /** The update you chose "Later" for: not shown again until a newer one comes out. */
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)

    val current: String get() = BuildConfig.VERSION_NAME

    /** "2.95" → [2, 95]; compares part by part. */
    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v', 'V').split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun online(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(false)

    /**
     * Each time the app is opened (at most every 15 minutes): quietly checks if it's switched on and the phone is
     * online. Never shows errors, and leaves an update that's already showing or downloading alone.
     */
    fun autoCheck(ctx: Context) {
        if (!Store.current.updateCheck || !online(ctx)) return
        if (state.value !is State.Idle && state.value !is State.UpToDate) return
        val now = System.currentTimeMillis()
        if (now - lastAuto < RECHECK_MS) return
        lastAuto = now
        check(ctx, quiet = true)
    }

    /** Whether the pop-up should show for this version: not skipped, not snoozed. A newer release always asks again. */
    private fun wanted(ctx: Context, version: String): Boolean {
        val p = prefs(ctx)
        if (version == p.getString("skipped", null)) return false
        return !(version == p.getString("snoozedVersion", null) && System.currentTimeMillis() < p.getLong("snoozeUntil", 0))
    }

    /** The prompt is up (as opposed to the update only showing in Settings). */
    val prompt = MutableStateFlow(false)

    fun check(ctx: Context, quiet: Boolean = false) {
        if (state.value is State.Checking || state.value is State.Downloading) return
        state.value = State.Checking
        FlowEngine.scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { fetch() } }
            val p = prefs(ctx)
            r.onSuccess { rel ->
                p.edit().putLong("checked", System.currentTimeMillis()).apply()
                state.value = when {
                    rel == null -> if (quiet) State.Idle else State.Failed("No release with PlusKey.apk found on GitHub.")
                    !newer(rel.version, current) -> if (quiet) State.Idle else State.UpToDate(current)
                    // Skipped or snoozed: stays quiet on its own, but "Check now" in Settings still shows it.
                    quiet && !wanted(ctx, rel.version) -> State.Idle
                    else -> rel
                }
                prompt.value = quiet && state.value is State.Available
            }.onFailure { e ->
                state.value = if (quiet) State.Idle else State.Failed("Couldn't reach GitHub (${e.message ?: e.javaClass.simpleName}).")
            }
        }
    }

    private fun fetch(): State.Available? {
        val c = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PlusKey-updater")
        }
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val j = Json.parseToJsonElement(c.inputStream.bufferedReader().readText()).jsonObject
            val tag = j["tag_name"]?.jsonPrimitive?.content ?: return null
            // Updates download their own copy (PlusKey-update.apk), so GitHub counts updates apart from new downloads.
            val apks = j["assets"]?.jsonArray?.map { it.jsonObject }
                ?.filter { (it.str("name") ?: "").endsWith(".apk", ignoreCase = true) }.orEmpty()
            val asset = apks.firstOrNull { it.str("name") == "PlusKey-update.apk" } ?: apks.firstOrNull() ?: return null
            return State.Available(
                version = tag.trimStart('v', 'V'),
                notes = (j["body"]?.jsonPrimitive?.content ?: "").replace("\r", "").trim().take(3000),
                url = asset.str("browser_download_url") ?: return null,
                size = asset["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
            )
        } finally { c.disconnect() }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content

    /** "Remind me later": asks again in a day (or sooner if a newer version comes out). */
    fun later(ctx: Context) {
        (state.value as? State.Available)?.let {
            prefs(ctx).edit().putString("snoozedVersion", it.version).putLong("snoozeUntil", System.currentTimeMillis() + SNOOZE_MS).apply()
        }
        prompt.value = false
        state.value = State.Idle
    }

    /** "Don't show again": never asks about this version again. The next release asks as normal. */
    fun skip(ctx: Context) {
        (state.value as? State.Available)?.let { prefs(ctx).edit().putString("skipped", it.version).apply() }
        prompt.value = false
        state.value = State.Idle
    }

    fun skipped(ctx: Context) = prefs(ctx).getString("skipped", null)

    /** Android needs "Install unknown apps" allowed for PlusKey before it can install its own update. */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun allowInstallIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun install(ctx: Context) {
        val a = state.value as? State.Available ?: return
        val app = ctx.applicationContext
        prompt.value = false
        state.value = State.Downloading(a.version, 0f)
        FlowEngine.scope.launch {
            val file = File(app.cacheDir, "updates/PlusKey-${a.version}.apk")
            val ok = runCatching { withContext(Dispatchers.IO) { download(a, file) } }
            ok.exceptionOrNull()?.let { state.value = State.Failed("Download failed (${it.message ?: it.javaClass.simpleName})."); return@launch }
            // Same signing key as this copy, or Android would refuse it anyway: say so clearly instead.
            val mismatch = withContext(Dispatchers.IO) { signatureProblem(app, file) }
            if (mismatch != null) { file.delete(); state.value = State.Failed(mismatch); return@launch }
            state.value = State.Installing(a.version)
            runCatching { withContext(Dispatchers.IO) { commit(app, file) } }.onFailure {
                state.value = State.Failed("Couldn't start the install (${it.message}).")
            }
        }
    }

    private fun download(a: State.Available, file: File) {
        file.parentFile?.apply { deleteRecursively(); mkdirs() }
        var url = URL(a.url)
        var c: HttpURLConnection
        // GitHub sends release downloads through a redirect to its file host.
        var hops = 0
        while (true) {
            c = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true; connectTimeout = 15_000; readTimeout = 30_000
                setRequestProperty("User-Agent", "PlusKey-updater")
            }
            if (c.responseCode in 300..399 && hops++ < 5) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
            break
        }
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        val total = c.contentLengthLong.takeIf { it > 0 } ?: a.size
        c.inputStream.use { inp ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) state.value = State.Downloading(a.version, (done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        c.disconnect()
    }

    private fun certs(signers: Array<android.content.pm.Signature>?) =
        signers.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()

    private fun signatureProblem(ctx: Context, file: File): String? {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val new = pm.getPackageArchiveInfo(file.path, flags) ?: return "The download isn't a valid app. Try again."
        if (new.packageName != ctx.packageName) return "The download isn't PlusKey."
        val mine = certs(pm.getPackageInfo(ctx.packageName, flags).signingInfo?.apkContentsSigners)
        val theirs = certs(new.signingInfo?.apkContentsSigners)
        return if (mine.isNotEmpty() && mine == theirs) null
        else "This update is signed with a different key than your copy of PlusKey, so Android won't install it over it. " +
            "Back up your settings (Settings → Backup), uninstall PlusKey and install it from GitHub."
    }

    private fun commit(ctx: Context, file: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            file.inputStream().use { inp -> s.openWrite("PlusKey.apk", 0, file.length()).use { out -> inp.copyTo(out); s.fsync(out) } }
            val cb = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java).setAction(ACTION_INSTALLED),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(cb.intentSender)
        }
    }

    internal fun onStatus(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android's "Update this app?" screen.
                @Suppress("DEPRECATION")
                val confirm = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else i.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> state.value = State.Idle // the app restarts as the new version
            PackageInstaller.STATUS_FAILURE_ABORTED -> state.value = State.Failed("Update cancelled.")
            else -> state.value = State.Failed("Android couldn't install the update: " +
                (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"))
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) = Updater.onStatus(ctx, i)
}
