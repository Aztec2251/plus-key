package com.pluskey.service

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock

/**
 * The app in front, without the accessibility service: the newest "app came to the front" entry in Android's usage
 * history. Needs usage access, which PlusKey allows for itself through Shizuku. Null when it isn't allowed.
 */
object Foreground {
    private const val LOOK_BACK_MS = 6 * 3_600_000L
    private const val CACHE_MS = 400L
    private var cached: String? = null
    private var cachedAt = 0L

    /** Never counted as "the app in front": they sit on top of apps without replacing them. */
    private val skip = setOf("com.android.systemui")

    fun top(ctx: Context): String? {
        val now = SystemClock.uptimeMillis()
        if (now - cachedAt < CACHE_MS) return cached
        cachedAt = now
        cached = runCatching { query(ctx) }.getOrNull()
        return cached
    }

    private fun query(ctx: Context): String? {
        if (!com.pluskey.battery.AppUsage.hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val end = System.currentTimeMillis()
        val events = usm.queryEvents(end - LOOK_BACK_MS, end)
        val e = UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                val pkg = e.packageName
                if (pkg != null && pkg !in skip && pkg != ctx.packageName) last = pkg
            }
        }
        return last
    }
}
