package com.pluskey.shell

import android.content.Context
import android.content.pm.ApplicationInfo
import com.pluskey.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-app battery limits through app ops, which the shell user (Shizuku) may change.
 * Every change is read back from the system before it's reported as done.
 */
object AppOps {
    enum class Op(val key: String, val label: String, val about: String) {
        WAKE_LOCK("WAKE_LOCK", "Wakelocks", "Keeping the phone awake"),
        RUN_IN_BACKGROUND("RUN_IN_BACKGROUND", "Background services", "Starting services while in the background"),
        RUN_ANY_IN_BACKGROUND("RUN_ANY_IN_BACKGROUND", "Any background work", "Jobs, alarms and services in the background"),
    }

    enum class Mode(val arg: String, val label: String) {
        ALLOW("allow", "Allow"), BLOCK("ignore", "Block"), DEFAULT("default", "Default"),
    }

    data class App(val pkg: String, val label: String, val system: Boolean) {
        val protected get() = pkg in PROTECTED
    }

    /** Never changed in bulk: blocking these would stop this app from working. */
    val PROTECTED = setOf(BuildConfig.APPLICATION_ID, "moe.shizuku.privileged.api", "android", "com.android.systemui")

    fun blocked(mode: String?) = mode == "ignore" || mode == "deny" || mode == "errored"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _apps = MutableStateFlow<List<App>?>(null)
    val apps: StateFlow<List<App>?> = _apps

    /** package -> op -> mode the system reports. Missing = default (allowed). */
    private val _modes = MutableStateFlow<Map<String, Map<Op, String>>>(emptyMap())
    val modes: StateFlow<Map<String, Map<Op, String>>> = _modes

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy
    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress
    private val _result = MutableStateFlow<String?>(null)
    val result: StateFlow<String?> = _result
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var job: Job? = null
    @Volatile private var stop = false

    fun load(ctx: Context, force: Boolean = false) {
        if (job?.isActive == true) return
        if (!force && _apps.value != null) return
        job = scope.launch {
            _busy.value = "Reading apps…"
            _apps.value = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                pm.getInstalledApplications(0).map {
                    App(it.packageName, it.loadLabel(pm).toString(), it.flags and ApplicationInfo.FLAG_SYSTEM != 0)
                }.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
            }
            readAll()
            _busy.value = null
        }
    }

    fun refresh() {
        if (job?.isActive == true) return
        job = scope.launch {
            _busy.value = "Reading…"
            readAll()
            _busy.value = null
        }
    }

    private val opNames = Op.entries.joinToString("|") { it.key }
    private val uidModeRe = Regex("^\\s*($opNames): mode=(\\w+)")
    private val pkgModeRe = Regex("^\\s*($opNames) \\((\\w+)")
    private val pkgRe = Regex("^\\s*Package (\\S+):\\s*$")
    private val uidRe = Regex("^\\s*Uid \\S+:\\s*$")

    /** One dumpsys for every app; filtered on the phone so it fits through the binder. */
    private suspend fun readAll(): Boolean {
        if (!ShizukuBridge.awaitReady()) {
            _error.value = "Shizuku isn't connected, so the current limits can't be read or changed."
            return false
        }
        val raw = ShizukuBridge.exec(
            "dumpsys appops | grep -E '^ *(Uid |Package |$opNames)'"
        )
        if (raw == null) {
            _error.value = "Couldn't read app ops from the system."
            return false
        }
        _error.value = null
        _modes.value = parse(raw)
        return true
    }

    internal fun parse(raw: String): Map<String, Map<Op, String>> {
        val out = HashMap<String, MutableMap<Op, String>>()
        var uidModes = HashMap<Op, String>()
        var pkg: String? = null
        for (line in raw.lineSequence()) {
            if (uidRe.containsMatchIn(line)) { uidModes = HashMap(); pkg = null; continue }
            val pm = pkgRe.find(line)
            if (pm != null) {
                val name = pm.groupValues[1]
                pkg = name
                // A uid-wide mode applies to every package in the uid.
                if (uidModes.isNotEmpty()) out.getOrPut(name) { HashMap() }.putAll(uidModes)
                continue
            }
            uidModeRe.find(line)?.let { m ->
                val op = Op.valueOf(m.groupValues[1])
                if (m.groupValues[2] != "default") uidModes[op] = m.groupValues[2]
                continue
            }
            val p = pkg ?: continue
            pkgModeRe.find(line)?.let { m ->
                val op = Op.valueOf(m.groupValues[1])
                val map = out.getOrPut(p) { HashMap() }
                // The uid mode wins when one is set.
                if (op !in uidModes) map[op] = m.groupValues[2]
            }
        }
        return out
    }

    private fun commands(pkg: String, op: Op, mode: Mode): List<String> = buildList {
        add("cmd appops set $pkg ${op.key} ${mode.arg}")
        // A uid-wide mode would override the package one, so clear it.
        add("cmd appops set --uid $pkg ${op.key} default")
    }

    /** Exact modes for one app, straight from `cmd appops get`. */
    suspend fun readOne(pkg: String): Map<Op, String>? {
        if (!ShizukuBridge.awaitReady()) return null
        val script = Op.entries.joinToString("\n") { "echo '@@${it.key}'; cmd appops get $pkg ${it.key}" }
        val raw = ShizukuBridge.exec(script) ?: return null
        val res = HashMap<Op, String>()
        var cur: Op? = null
        var uid: String? = null
        var pk: String? = null
        fun flush() { cur?.let { res[it] = uid ?: pk ?: "default" } }
        for (line in raw.lines()) {
            if (line.startsWith("@@")) {
                flush(); cur = Op.entries.firstOrNull { it.key == line.removePrefix("@@").trim() }; uid = null; pk = null
                continue
            }
            val op = cur ?: continue
            Regex("Uid mode: ${op.key}: (\\w+)").find(line)?.let { if (it.groupValues[1] != "default") uid = it.groupValues[1]; continue }
            Regex("^${op.key}: (\\w+)").find(line.trim())?.let { pk = it.groupValues[1] }
        }
        flush()
        return res
    }

    /** One app, one op. Returns the mode the system reports afterwards. */
    suspend fun setOne(pkg: String, op: Op, mode: Mode): String? {
        if (!ShizukuBridge.awaitReady()) return null
        ShizukuBridge.exec(commands(pkg, op, mode).joinToString("\n"))
        val now = readOne(pkg)?.get(op)
        readAll()
        return now
    }

    fun cancel() { stop = true }

    /** Bulk change. [changes] = what to do per op; ops left out are left alone. */
    fun apply(targets: List<String>, changes: Map<Op, Mode>) {
        if (job?.isActive == true || targets.isEmpty() || changes.isEmpty()) return
        stop = false
        _result.value = null
        job = scope.launch {
            if (!ShizukuBridge.awaitReady()) { _result.value = "Shizuku isn't connected."; return@launch }
            val cmds = targets.flatMap { p -> changes.flatMap { (op, m) -> commands(p, op, m) } }
            val chunks = cmds.chunked(40)
            var failedCalls = 0
            chunks.forEachIndexed { i, chunk ->
                if (stop) return@forEachIndexed
                _busy.value = "Changing apps… ${(i * 40 / (changes.size * 2)).coerceAtMost(targets.size)} of ${targets.size}"
                _progress.value = i.toFloat() / chunks.size
                if (ShizukuBridge.exec(chunk.joinToString("\n") + "\ntrue") == null) failedCalls++
            }
            _busy.value = "Checking…"
            _progress.value = 1f
            readAll()
            // Read back: count apps where any requested change didn't take.
            val m = _modes.value
            val wrong = targets.filter { p ->
                changes.any { (op, mode) ->
                    val b = blocked(m[p]?.get(op))
                    if (mode == Mode.BLOCK) !b else b
                }
            }
            val done = targets.size - wrong.size
            _result.value = buildString {
                if (stop) append("Stopped early. ")
                append("Confirmed on $done of ${targets.size} apps.")
                if (wrong.isNotEmpty()) {
                    append(" Didn't take on ${wrong.size}: ")
                    append(wrong.take(6).joinToString(", "))
                    if (wrong.size > 6) append(" and ${wrong.size - 6} more")
                    append(". Some system apps refuse changes.")
                }
                if (failedCalls > 0) append(" $failedCalls shell calls failed.")
            }
            _busy.value = null
        }
    }
}
