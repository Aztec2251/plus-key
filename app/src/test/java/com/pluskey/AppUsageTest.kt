package com.pluskey

import com.pluskey.battery.AppUsage
import org.junit.Assert.assertEquals
import org.junit.Test

class AppUsageTest {
    @Test fun parsesBatteryStats() {
        val raw = """
    Capacity: 7300, Computed drain: 1434, actual drain: 1400-1500
    UID u0a296: 620 fg: 600 bg: 20 ( screen=500 cpu=120 )
    UID u0a12: 547 ( cpu=547 )
    UID 1000: 100.5 ( cpu=100 )
    UID u0a296: 5 ( cpu=5 )
        """.trimIndent()
        val (head, uids) = AppUsage.parse(raw)
        assertEquals(1434.0, head.first, 0.01)
        assertEquals(7300.0, head.second!!, 0.01)
        assertEquals(625.0, uids[10296]!!, 0.01)
        assertEquals(547.0, uids[10012]!!, 0.01)
        assertEquals(100.5, uids[1000]!!, 0.01)
        assertEquals(1010296, AppUsage.uidOf("u10a296"))
    }
}
