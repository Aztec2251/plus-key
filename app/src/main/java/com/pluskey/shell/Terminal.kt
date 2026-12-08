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
    private val _favorites = MutableStateFlow<List<String>>(emptyList())
    val favorites: StateFlow<List<String>> = _favorites
    private val _fontSize = MutableStateFlow(13)
    val fontSize: StateFlow<Int> = _fontSize
    private val _wrap = MutableStateFlow(true)
    val wrap: StateFlow<Boolean> = _wrap

    /** Ready-made commands, all read-only or harmless. */
    val library = listOf(
        "Battery details" to "dumpsys battery",
        "What's keeping the phone awake" to "dumpsys power | grep -iE 'wake lock|WAKE_LOCK' | head -40",
        "Battery use by app (since charge)" to "dumpsys batterystats --charged | grep -E '^ +Uid .*: [0-9]' | sort -t: -k2 -rn | head -25",
        "Charge limit and bypass" to "echo limit=\$(settings get system regular_charge_protection_open_power_level) bypass=\$(settings get system bypass_charge_state)",
        "App in front" to "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'",
        "Top processes (CPU)" to "top -b -n 1 -m 15",
        "Memory" to "cat /proc/meminfo | head -8",
        "Storage" to "df -h /data /sdcard 2>/dev/null",
        "Temperatures" to "for z in /sys/class/thermal/thermal_zone*; do echo \"\$(cat \$z/type 2>/dev/null): \$(cat \$z/temp 2>/dev/null)\"; done | head -30",
        "Wi-Fi status" to "cmd wifi status",
        "IP addresses" to "ip -br addr",
        "Mobile network" to "dumpsys telephony.registry | grep -m3 -E 'TelephonyDisplayInfo|mSignalStrength|mServiceState'",
        "Phone model and Android" to "getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.display.id",
        "Uptime" to "uptime",
        "User apps" to "pm list packages -3 | sed 's/package://' | sort",
        "Disabled apps" to "pm list packages -d | sed 's/package://' | sort",
        "Screen size and density" to "wm size; wm density",
        "Screen timeout" to "settings get system screen_off_timeout",
        "Do Not Disturb" to "settings get global zen_mode",
        "Recent crashes" to "logcat -d -b crash -t 40",
        "Recent log (errors)" to "logcat -d *:E -t 60",
    )

    private val _timeout = MutableStateFlow(60)
    val timeout: StateFlow<Int> = _timeout

    val busy get() = job?.isActive == true

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("terminal", Context.MODE_PRIVATE)
        _timeout.value = prefs.getInt("timeout", 60)
        _fontSize.value = prefs.getInt("font", 13)
        _wrap.value = prefs.getBoolean("wrap", true)
        _favorites.value = runCatching {
            val a = JSONArray(prefs.getString("favorites", "[]"))
            List(a.length()) { a.getString(it) }
        }.getOrDefault(emptyList())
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

    fun setFont(sp: Int) { _fontSize.value = sp.coerceIn(9, 20); prefs.edit().putInt("font", _fontSize.value).apply() }
    fun setWrap(on: Boolean) { _wrap.value = on; prefs.edit().putBoolean("wrap", on).apply() }

    fun isFavorite(cmd: String) = cmd.trim() in _favorites.value
    fun toggleFavorite(cmd: String) {
        val c = cmd.trim()
        if (c.isEmpty()) return
        val list = if (c in _favorites.value) _favorites.value - c else listOf(c) + _favorites.value
        _favorites.value = list
        prefs.edit().putString("favorites", JSONArray(list).toString()).apply()
    }

    /** Everything finished, oldest first: for Copy all and Save. */
    fun transcript() = _entries.value.filterNot { it.running }.reversed().joinToString("\n\n") { it.asText() }

    fun forget(cmd: String) = saveRecent(_recent.value - cmd)

    private fun remember(c: String) = saveRecent((listOf(c) + _recent.value.filter { it != c }).take(25))

    private fun saveRecent(list: List<String>) {
        _recent.value = list
        prefs.edit().putString("recent", JSONArray(list).toString()).apply()
    }
}
