package com.pluskey.flow

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One flow run in the log. [kind]: "ran", "skipped", "problem" or "stopped". */
@Serializable
data class LogEntry(
    val at: Long,
    val flowId: String,
    val flow: String,
    val trigger: String,
    val kind: String,
    val result: String,
    val ms: Long = 0,
    val lines: List<String> = emptyList(),
)

/** Saved timeline of flow runs (kept across restarts, newest first, last 300). */
object FlowLog {
    private const val MAX = 300
    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> get() = _entries

    fun init(ctx: Context) {
        val f = File(ctx.filesDir, "flow_log.json").also { file = it }
        _entries.value = runCatching { json.decodeFromString<List<LogEntry>>(f.readText()) }.getOrDefault(emptyList())
    }

    fun add(e: LogEntry) {
        val list = (listOf(e) + _entries.value).take(MAX)
        _entries.value = list
        save(list)
    }

    fun clear() { _entries.value = emptyList(); save(emptyList()) }

    private fun save(list: List<LogEntry>) {
        val f = file ?: return
        Thread { runCatching { f.writeText(json.encodeToString(list)) } }.start()
    }
}
