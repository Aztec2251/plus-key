package com.pluskey.shell

/** Which apps wake the phone up most, from the alarm manager's own counts (since the last restart). */
object WakeSpy {
    data class Entry(val pkg: String, val wakeups: Int, val running: String)

    private val line = Regex("""^\s*[\w]+:([\w.]+)\s+\+([\dhms]+)\s+running,\s+(\d+)\s+wakeups""")

    /** Parses the "Alarm Stats" section of `dumpsys alarm`, merging per-user entries of the same app. */
    internal fun parse(raw: String): List<Entry> {
        val stats = raw.substringAfter("Alarm Stats:", raw)
        val map = LinkedHashMap<String, Entry>()
        stats.lineSequence().forEach { l ->
            val m = line.find(l) ?: return@forEach
            val pkg = m.groupValues[1]
            val n = m.groupValues[3].toInt()
            val old = map[pkg]
            map[pkg] = if (old == null) Entry(pkg, n, m.groupValues[2]) else old.copy(wakeups = old.wakeups + n)
        }
        return map.values.filter { it.wakeups > 0 }.sortedByDescending { it.wakeups }
    }

    /** Hours since the phone started, so counts can be shown per hour. */
    internal fun uptimeHours(procUptime: String?): Double =
        procUptime?.trim()?.substringBefore(' ')?.toDoubleOrNull()?.div(3600.0) ?: 0.0

    suspend fun scan(): Pair<List<Entry>, Double>? {
        if (!ShizukuBridge.awaitReady()) return null
        val raw = ShizukuBridge.exec("dumpsys alarm") ?: return null
        val up = uptimeHours(ShizukuBridge.exec("cat /proc/uptime"))
        return parse(raw) to up
    }
}
