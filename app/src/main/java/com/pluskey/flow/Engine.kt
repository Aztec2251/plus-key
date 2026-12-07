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

    fun clearLog() { _log.value = emptyList() }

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
        _running.value = jobs.filterValues { l -> l.any { it.isActive } }.keys.toSet()
    }

    private suspend fun execute(f: Flow, data: Map<String, String>, checkConditions: Boolean) {
        val r = Run(f, data.toMutableMap())
        val started = System.currentTimeMillis()
        try {
            if (checkConditions && f.conditions.isNotEmpty() && !r.test(f.conditions, any = false)) {
                log(f.name, "skipped (conditions not met)")
                return
            }
            log(f.name, "started" + (data["trigger"]?.let { " · $it" } ?: ""))
            if (checkConditions) Haptics.event(app, Haptics.Event.FLOW) // started by a trigger, not by hand
            r.steps(f.steps)
            log(f.name, "finished in %.1f s".format((System.currentTimeMillis() - started) / 1000.0))
        } catch (e: StopFlow) {
            log(f.name, "stopped by Stop block")
        } catch (e: CancellationException) {
            log(f.name, "cancelled")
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

    fun log(msg: String) = FlowEngine.log(flow.name, msg)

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
            "flow" -> flow.name
            else -> null
        }
    }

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
            if (!any && !ok) return false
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
