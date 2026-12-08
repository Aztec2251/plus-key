package com.pluskey

import com.pluskey.shell.WakeSpy
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeSpyTest {
    @Test fun parsesAlarmStats() {
        val raw = """
  Top Alarms:
    +1s2ms running, 5 wakeups, 9 alarms: u0a10:com.example.top
  Alarm Stats:
  u0a245:com.google.android.gms +1m1s318ms running, 120 wakeups:
    +40s 80 wakes 300 alarms, last -1m: *walarm*:com.google.x
  1000:android +5s running, 30 wakeups:
  u10a245:com.google.android.gms +2s running, 5 wakeups:
  u0a99:com.quiet.app +1ms running, 0 wakeups:
        """.trimIndent()
        val e = WakeSpy.parse(raw)
        assertEquals(listOf("com.google.android.gms", "android"), e.map { it.pkg })
        assertEquals(125, e[0].wakeups)
        assertEquals(2.0, WakeSpy.uptimeHours("7200.5 1000.0"), 0.01)
    }
}

class PulsePatternTest {
    @Test fun roundTrips() {
        val p = com.pluskey.ui.PulsePattern.parse("60@80, 40, 120@50")
        assertEquals(listOf(com.pluskey.ui.Pulse(0, 60, 80), com.pluskey.ui.Pulse(100, 120, 50)), p)
        assertEquals("60@80, 40, 120@50", com.pluskey.ui.PulsePattern.format(p))
        assertEquals(listOf(40L, 60L, 40L).toList(), com.pluskey.service.Haptics.parsePattern("40@20, 60, 40")!!.toList())
    }
}
