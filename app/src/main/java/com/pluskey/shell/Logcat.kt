package com.pluskey.shell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Live logcat for the Terminal page: polls the last lines every couple of seconds while it's open. */
object Logcat {
    data class Line(val level: Char, val text: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines: StateFlow<List<Line>> = _lines
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** Lowest level shown: V D I W E. */
    val level = MutableStateFlow('W')
    /** Only this app's lines (package), or null for everything. */
    val app = MutableStateFlow<String?>(null)
    /** Text that lines must contain (case-insensitive). */
    val search = MutableStateFlow("")
    val paused = MutableStateFlow(false)

    private val lvl = Regex("""^\S+\s+\S+\s+([VDIWEF])/""")

    internal fun parse(raw: String): List<Line> = raw.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("---------") }
        .map { l -> Line(lvl.find(l)?.groupValues?.get(1)?.first() ?: 'I', l) }
        .toList()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                if (!paused.value) poll()
                delay(2000)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    suspend fun poll() {
        if (!ShizukuBridge.awaitReady()) { _error.value = "Needs Shizuku connected."; return }
        val pkg = app.value
        val pid = if (pkg != null) ShizukuBridge.exec("pidof $pkg")?.trim()?.substringBefore(' ').orEmpty() else ""
        if (pkg != null && pid.isEmpty()) { _error.value = "That app isn't running right now."; _lines.value = emptyList(); return }
        val cmd = "logcat -d -v time -t 400 " + (if (pid.isNotEmpty()) "--pid=$pid " else "") + "*:${level.value}"
        val raw = ShizukuBridge.exec(cmd)
        if (raw == null) { _error.value = "Couldn't read the log."; return }
        _error.value = null
        val q = search.value.trim()
        _lines.value = parse(raw).filter { q.isEmpty() || it.text.contains(q, ignoreCase = true) }.takeLast(400)
    }

    fun clear() = scope.launch { ShizukuBridge.exec("logcat -c"); _lines.value = emptyList() }
}
