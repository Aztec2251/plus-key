package com.pluskey.flow

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.BatteryManager
import android.util.Log
import com.pluskey.model.Block
import com.pluskey.model.Concurrency
import com.pluskey.model.Flow
import com.pluskey.model.Store
import com.pluskey.service.Haptics
import com.pluskey.service.KeyService
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Thrown by the Stop block. */
class StopFlow : CancellationException("stopped")

/** A block that can't do its job; logged, and the flow carries on with the next block. */
class Fail(msg: String) : Exception(msg)

/** One past run of a flow, shown in its editor. */
data class RunRecord(val at: Long, val trigger: String, val result: String, val lines: List<String>, val vars: Map<String, String>)

/** Starts, tracks and stops flows, and keeps the activity log and saved variables. */
object FlowEngine {
    lateinit var app: Context
        private set
    private lateinit var prefs: SharedPreferences

    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.w("PlusKey", "flow failed", e) },
    )

    private val jobs = HashMap<String, MutableList<Job>>()
    private val _running = MutableStateFlow<Set<String>>(emptySet())
    val running: StateFlow<Set<String>> get() = _running

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> get() = _log

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = app.getSharedPreferences("flow_vars", Context.MODE_PRIVATE)
        FlowLog.init(app)
        scope.launch {
            Store.config.map { c -> c.flows }.distinctUntilChanged().collect { Watchers.sync(app, it) }
        }
    }

    // ---------- log ----------

    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(flow: String, msg: String) {
        val line = clock.format(Date()) + "  " + flow + ": " + msg
        _log.value = (listOf(line) + _log.value).take(100)
    }

    fun clearLog() { _log.value = emptyList(); _runs.value = emptyMap() }

    private val _runs = MutableStateFlow<Map<String, List<RunRecord>>>(emptyMap())
    /** Last few runs per flow id, newest first. */
    val runs: StateFlow<Map<String, List<RunRecord>>> get() = _runs

    private fun record(f: Flow, r: Run, trigger: String, started: Long, result: String) {
        val kind = when {
            result.startsWith("Skipped") -> "skipped"
            result.startsWith("Stopped") || result == "Cancelled" -> "stopped"
            r.problems > 0 -> "problem"
            else -> "ran"
        }
        FlowLog.add(LogEntry(started, f.id, f.name, trigger, kind,
            if (kind == "problem") "$result · ${r.problems} problem${if (r.problems == 1) "" else "s"}" else result,
            System.currentTimeMillis() - started, r.lines.take(40)))
        val vars = r.vars.filterKeys { it != "trigger" }.mapValues { (_, v) -> if (v.length > 120) v.take(120) + "…" else v }
        val rec = RunRecord(started, trigger, result, r.lines.toList(), vars)
        _runs.value = _runs.value + (f.id to (listOf(rec) + (_runs.value[f.id] ?: emptyList())).take(5))
    }

    /**
     * "Test" in the block editor: runs one block (with whatever it contains) on its own and
     * describes what happened. Conditions report whether they pass.
     */
    suspend fun testBlock(b: Block, f: Flow): String {
        val def = Blocks[b.type] ?: return "Unknown block"
        val r = Run(f, mutableMapOf("trigger" to "Test"))
        val head = when (def.kind) {
            Kind.CONDITION -> if (r.test(listOf(b), any = false)) "✓ Passes" else "✗ Doesn't pass"
            Kind.ACTION -> try { r.steps(listOf(b.copy(on = true))); "Done" } catch (_: StopFlow) { "Stopped" }
            Kind.TRIGGER -> return "Triggers can't be tested on their own. Use Run on the flow."
        }
        val vars = r.vars.filterKeys { it != "trigger" }.entries.joinToString("\n") { (k, v) -> "{$k} = " + v.take(200) }
        return listOf(head, r.lines.joinToString("\n"), vars).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    // ---------- saved variables ----------

    fun global(name: String): String? = prefs.getString(name, null)
    fun setGlobal(name: String, v: String) = prefs.edit().putString(name, v).apply()
    fun globals(): Map<String, String> = prefs.all.mapValues { it.value.toString() }

    // ---------- triggers ----------

    /** Something happened: start every enabled flow with a matching trigger. */
    fun emit(event: String, data: Map<String, String> = emptyMap()) {
        for (f in Store.current.flows) {
            if (!f.enabled) continue
            val t = f.triggers.firstOrNull { it.on && it.type == event && (Blocks[it.type]?.match?.invoke(it, data) ?: true) } ?: continue
            start(f, data + ("trigger" to (Blocks[t.type]?.label ?: t.type)))
        }
    }

    fun isListening(event: String) = Store.current.flows.any { f -> f.enabled && f.triggers.any { it.on && it.type == event } }

    // ---------- running ----------

    fun start(f: Flow, data: Map<String, String> = emptyMap(), manual: Boolean = false): Boolean {
        val list = jobs.getOrPut(f.id) { mutableListOf() }
        list.removeAll { !it.isActive }
        when (f.concurrency) {
            Concurrency.IGNORE -> if (list.isNotEmpty()) return false
            Concurrency.RESTART -> { list.forEach { it.cancel() }; list.clear() }
            Concurrency.PARALLEL -> if (list.size >= 8) return false
        }
        val job = scope.launch(start = CoroutineStart.LAZY) { execute(f, data, checkConditions = !manual) }
        list += job
        publish()
        job.invokeOnCompletion { scope.launch { list.remove(job); publish() } }
        job.start()
        return true
    }

    fun startById(id: String, manual: Boolean = true) =
        Store.current.flows.firstOrNull { it.id == id }?.let { start(it, mapOf("trigger" to "Run"), manual) } ?: false

    fun startByName(name: String) =
        Store.current.flows.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { start(it, mapOf("trigger" to "Command"), true) } ?: false

    fun stop(id: String) {
        jobs[id]?.forEach { it.cancel() }
        jobs[id]?.clear()
        publish()
    }

    private fun publish() {
        val now = jobs.filterValues { l -> l.any { it.isActive } }.keys.toSet()
        if (now == _running.value) return
        val changed = (now - _running.value) + (_running.value - now)
        _running.value = now
        // Flow tiles show whether their flow is running.
        Store.current.flows.filter { it.id in changed && it.tileSlot >= 0 }.forEach { Toggles.updateSlot(app, it.tileSlot) }
    }

    private suspend fun execute(f: Flow, data: Map<String, String>, checkConditions: Boolean) {
        val r = Run(f, data.toMutableMap())
        val started = System.currentTimeMillis()
        val trigger = data["trigger"] ?: "Run"
        try {
            if (checkConditions && f.conditions.isNotEmpty() && !r.test(f.conditions, any = false)) {
                val why = r.failed?.let { "“$it” didn't pass" } ?: "checks didn't pass"
                log(f.name, "skipped ($why)")
                record(f, r, trigger, started, "Skipped: $why")
                return
            }
            log(f.name, "started · $trigger")
            if (checkConditions) Haptics.event(app, Haptics.Event.FLOW, f.haptic) // started by a trigger, not by hand
            r.steps(f.steps)
            val msg = "finished in %.1f s".format((System.currentTimeMillis() - started) / 1000.0)
            log(f.name, msg)
            record(f, r, trigger, started, msg.replaceFirstChar { it.uppercase() })
        } catch (e: StopFlow) {
            log(f.name, "stopped by Stop block")
            record(f, r, trigger, started, "Stopped by Stop block")
        } catch (e: CancellationException) {
            log(f.name, "cancelled")
            record(f, r, trigger, started, "Cancelled")
            throw e
        }
    }

    /** Runs another flow inside this one (Run flow block with "wait"). */
    suspend fun runInline(f: Flow, vars: MutableMap<String, String>) {
        val r = Run(f, vars)
        if (f.conditions.isNotEmpty() && !r.test(f.conditions, any = false)) return
        try { r.steps(f.steps) } catch (_: StopFlow) {}
    }
}

/** One running flow: its variables and helpers the blocks use. */
class Run(val flow: Flow, val vars: MutableMap<String, String>) {
    val ctx: Context get() = FlowEngine.app

    /** The accessibility service, needed for gestures, global actions and screen reading. */
    val svc: KeyService get() = KeyService.instance ?: throw Fail("turn on button access (accessibility) first")

    /** What this run logged (errors, Log blocks), kept for its run record. */
    val lines = mutableListOf<String>()
    /** Blocks that failed with an error, and the first check that didn't pass. */
    var problems = 0
    var failed: String? = null

    fun log(msg: String) {
        lines += msg
        FlowEngine.log(flow.name, msg)
    }

    // ----- parameters -----

    fun raw(b: Block, key: String) = b.p[key] ?: Blocks.param(b.type, key)?.def ?: ""
    fun s(b: Block, key: String) = expand(raw(b, key))
    fun d(b: Block, key: String) = s(b, key).trim().replace(',', '.').toDoubleOrNull() ?: 0.0
    fun i(b: Block, key: String) = d(b, key).toInt()
    fun flag(b: Block, key: String) = raw(b, key) == "1"

    private val varRe = Regex("\\{([A-Za-z_][A-Za-z0-9_]*)\\}")

    /** Replaces {name} with a variable, a saved variable or a built-in value; unknown names stay as typed. */
    fun expand(text: String): String = varRe.replace(text) { m -> value(m.groupValues[1]) ?: m.value }

    fun value(name: String): String? = vars[name] ?: FlowEngine.global(name) ?: builtin(name)

    private fun builtin(name: String): String? {
        val now = Date()
        return when (name) {
            "battery" -> ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toString()
            "charging" -> if (ctx.getSystemService(BatteryManager::class.java).isCharging) "yes" else "no"
            "time" -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
            "date" -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
            "hour" -> SimpleDateFormat("H", Locale.US).format(now)
            "minute" -> SimpleDateFormat("m", Locale.US).format(now)
            "weekday" -> SimpleDateFormat("EEEE", Locale.getDefault()).format(now)
            "app" -> KeyService.instance?.foregroundPkg() ?: ""
            "volume" -> ctx.getSystemService(AudioManager::class.java).let {
                (it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).toString()
            }
            "random" -> (0..99).random().toString()
            "song", "artist", "album", "player", "playing" -> media(name)
            "next_alarm" -> ctx.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.let {
                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it.triggerTime))
            } ?: ""
            "alarm_in" -> ctx.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.let {
                ((it.triggerTime - System.currentTimeMillis()) / 60_000).toString()
            } ?: ""
            "flow" -> flow.name
            else -> null
        }
    }

    /** Now-playing info from the most recent media session. */
    private fun media(what: String): String = runCatching {
        val msm = ctx.getSystemService(android.media.session.MediaSessionManager::class.java)
        val c = msm.getActiveSessions(android.content.ComponentName(ctx, com.pluskey.service.MediaListener::class.java))
            .firstOrNull() ?: return ""
        val md = c.metadata
        when (what) {
            "song" -> md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
            "artist" -> md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            "album" -> md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM)
            "player" -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(c.packageName, 0)).toString() }.getOrNull() ?: c.packageName
            else -> if (c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING) "yes" else "no"
        }
    }.getOrNull() ?: ""

    fun set(name: String, v: String) { if (name.isNotBlank()) vars[name.trim()] = v }

    // ----- shell -----

    /** Runs a shell command through Shizuku; output goes to {output}, exit status to {ok}. */
    suspend fun sh(cmd: String): Toggles.Result {
        val r = Toggles.exec(cmd)
        vars["output"] = r.output
        vars["ok"] = if (r.ok) "yes" else "no"
        if (!r.ok && r.output.contains("Shizuku")) throw Fail(r.output)
        return r
    }

    // ----- running blocks -----

    suspend fun steps(list: List<Block>) {
        for (b in list) {
            if (!b.on) continue
            coroutineContext.ensureActive()
            step(b)
        }
    }

    private suspend fun step(b: Block) {
        val def = Blocks[b.type] ?: return
        val run = def.run ?: return
        try {
            run(this, b)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            problems++
            log("${def.label}: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Checks conditions: all of them (or any of them) must hold. Empty = true. */
    suspend fun test(list: List<Block>, any: Boolean): Boolean {
        val active = list.filter { it.on }
        if (active.isEmpty()) return true
        for (c in active) {
            val ok = check(c)
            if (any && ok) return true
            if (!any && !ok) {
                if (failed == null) failed = (Blocks[c.type]?.label ?: c.type) + if (c.p["not"] == "1") " (not)" else ""
                return false
            }
        }
        return !any
    }

    private suspend fun check(c: Block): Boolean {
        val def = Blocks[c.type] ?: return false
        val result = try {
            def.test?.invoke(this, c) ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("${def.label}: ${e.message ?: e.javaClass.simpleName}")
            false
        }
        return if (c.p["not"] == "1") !result else result
    }

    /** Polls a check until it's true; false on timeout (0 = wait forever). */
    suspend fun waitFor(timeoutMs: Long, check: suspend () -> Boolean): Boolean {
        val end = if (timeoutMs <= 0) Long.MAX_VALUE else System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            delay(250)
        }
        return false
    }
}
