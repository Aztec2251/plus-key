package com.pluskey.shell

import android.content.Context
import android.content.SharedPreferences
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray

/** Commands typed in the Terminal page. Results live for the app's lifetime; typed commands are kept. */
object Terminal {
    data class Entry(val id: Long, val cmd: String, val output: String, val code: Int?, val ms: Long) {
        val running get() = code == null
        /** What gets copied: the command, its output and how it ended. */
        fun asText() = buildString {
            append("$ ").append(cmd.trim()).append('\n')
            if (output.isNotEmpty()) append(output).append('\n')
            if (code != null) append("exit ").append(code).append(" · ").append(ms).append(" ms")
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: SharedPreferences
    private var job: Job? = null

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private val _recent = MutableStateFlow<List<String>>(emptyList())
    val recent: StateFlow<List<String>> = _recent
    private val _timeout = MutableStateFlow(60)
    val timeout: StateFlow<Int> = _timeout

    val busy get() = job?.isActive == true

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("terminal", Context.MODE_PRIVATE)
        _timeout.value = prefs.getInt("timeout", 60)
        _recent.value = runCatching {
            val a = JSONArray(prefs.getString("recent", "[]"))
            List(a.length()) { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun setTimeout(sec: Int) {
        _timeout.value = sec
        prefs.edit().putInt("timeout", sec).apply()
    }

    fun run(cmd: String) {
        val c = cmd.trim()
        if (c.isEmpty() || busy) return
        remember(c)
        val id = System.nanoTime()
        val start = System.currentTimeMillis()
        _entries.value = listOf(Entry(id, c, "", null, 0)) + _entries.value.take(49)
        job = scope.launch {
            val (out, code) = when {
                c.startsWith("@") -> Toggles.exec(c).let { it.output to if (it.ok) 0 else 1 }
                !ShizukuBridge.awaitReady() -> "Shizuku isn't connected. Open Shizuku and start it, then try again." to -1
                else -> {
                    val raw = ShizukuBridge.execLong(c, _timeout.value)
                    if (raw == null) "Lost the connection to Shizuku while running." to -1
                    else {
                        val code = Regex("__pk_exit=(-?\\d+)\\s*$").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                        raw.replace(Regex("\\n?__pk_exit=-?\\d+\\s*$"), "").trimEnd() to code
                    }
                }
            }
            finish(id, out, code, System.currentTimeMillis() - start)
        }
    }

    private fun finish(id: Long, out: String, code: Int, ms: Long) {
        _entries.value = _entries.value.map { if (it.id == id) it.copy(output = out, code = code, ms = ms) else it }
    }

    fun cancel() = ShizukuBridge.cancelLong()

    fun remove(id: Long) {
        _entries.value = _entries.value.filterNot { it.id == id && !it.running }
    }

    fun clear() {
        _entries.value = _entries.value.filter { it.running }
    }

    fun forget(cmd: String) = saveRecent(_recent.value - cmd)

    private fun remember(c: String) = saveRecent((listOf(c) + _recent.value.filter { it != c }).take(25))

    private fun saveRecent(list: List<String>) {
        _recent.value = list
        prefs.edit().putString("recent", JSONArray(list).toString()).apply()
    }
}
