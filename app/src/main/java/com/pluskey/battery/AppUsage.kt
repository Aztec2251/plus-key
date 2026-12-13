package com.pluskey.battery

import android.content.Context

/** Battery use per app since the last full charge, from Android's own battery stats (through Shizuku). */
object AppUsage {
    data class Entry(val uid: Int, val name: String, val pkg: String?, val mah: Double)
    data class Report(val total: Double, val capacity: Double?, val apps: List<Entry>)

    private val uidLine = Regex("""^\s*UID\s+(\S+?):\s+([\d.]+)""")
    private val capLine = Regex("""Capacity:\s*([\d.]+).*?Computed drain:\s*([\d.]+)""")

    /** "u0a296" → 10296, "1000" → 1000. */
    internal fun uidOf(s: String): Int? {
        Regex("""u(\d+)a(\d+)""").matchEntire(s)?.destructured?.let { (u, a) -> return u.toInt() * 100_000 + 10_000 + a.toInt() }
        Regex("""u(\d+)s(\d+)""").matchEntire(s)?.destructured?.let { (u, a) -> return u.toInt() * 100_000 + a.toInt() }
        return s.toIntOrNull()
    }

    internal fun parse(raw: String): Pair<Pair<Double, Double?>, Map<Int, Double>> {
        var total = 0.0
        var cap: Double? = null
        val uids = LinkedHashMap<Int, Double>()
        raw.lineSequence().forEach { l ->
            capLine.find(l)?.let { cap = it.groupValues[1].toDoubleOrNull(); total = it.groupValues[2].toDoubleOrNull() ?: 0.0 }
            uidLine.find(l)?.let { m ->
                val uid = uidOf(m.groupValues[1]) ?: return@let
                val v = m.groupValues[2].toDoubleOrNull() ?: return@let
                uids[uid] = (uids[uid] ?: 0.0) + v
            }
        }
        if (total <= 0) total = uids.values.sum()
        return (total to cap) to uids
    }

    suspend fun load(ctx: Context): Report? {
        val raw = com.pluskey.shell.ShizukuBridge.exec(
            "dumpsys batterystats | grep -m1 -A600 'Estimated power use' | grep -E 'Capacity:|^ *UID [^:]+: [0-9.]+'",
        ) ?: return null
        val (head, uids) = parse(raw)
        if (uids.isEmpty()) return null
        val pm = ctx.packageManager
        val apps = uids.map { (uid, mah) ->
            val pkgs = runCatching { pm.getPackagesForUid(uid) }.getOrNull().orEmpty()
            val pkg = pkgs.firstOrNull()
            val name = when {
                uid == 1000 -> "Android system"
                uid == 0 -> "Kernel and root processes"
                pkg != null -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                else -> "UID $uid"
            }
            Entry(uid, name, pkg, mah)
        }.groupBy { it.name }.map { (_, l) -> l.first().copy(mah = l.sumOf { it.mah }) }
            .sortedByDescending { it.mah }
        return Report(head.first, head.second, apps)
    }

    // ---------- screen time (App management) ----------

    /** When an app was last in front, and how long it was in front over the last [USE_DAYS] days. */
    data class Use(val lastUsed: Long, val foregroundMs: Long)

    const val USE_DAYS = 30

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(android.app.AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), ctx.packageName) ==
            android.app.AppOpsManager.MODE_ALLOWED
    }

    /** Lets PlusKey read usage stats, through Shizuku (no settings page to visit). */
    suspend fun grantUsageAccess(ctx: Context): Boolean {
        if (hasUsageAccess(ctx)) return true
        com.pluskey.shell.ShizukuBridge.exec("appops set ${com.pluskey.shell.Sh.q(ctx.packageName)} GET_USAGE_STATS allow") ?: return false
        return hasUsageAccess(ctx)
    }

    /** Per package; empty without usage access. */
    fun usage(ctx: Context): Map<String, Use> {
        if (!hasUsageAccess(ctx)) return emptyMap()
        val usm = ctx.getSystemService(android.app.usage.UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val recent = runCatching { usm.queryAndAggregateUsageStats(now - USE_DAYS * day, now) }.getOrNull().orEmpty()
        // Android keeps yearly summaries for a while, so "last used" can reach further back than the screen time.
        val longer = runCatching { usm.queryAndAggregateUsageStats(now - 730 * day, now) }.getOrNull().orEmpty()
        return (recent.keys + longer.keys).associateWith { pkg ->
            Use(
                lastUsed = maxOf(recent[pkg]?.lastTimeUsed ?: 0, longer[pkg]?.lastTimeUsed ?: 0).takeIf { it > 0 && it <= now + day } ?: 0,
                foregroundMs = recent[pkg]?.totalTimeInForeground ?: 0,
            )
        }
    }

    fun icon(ctx: Context, pkg: String?) = pkg?.let {
        runCatching { ctx.packageManager.getApplicationIcon(it) }.getOrNull()
    }
}
