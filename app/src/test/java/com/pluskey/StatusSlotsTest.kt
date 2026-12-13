package com.pluskey

import com.pluskey.toggles.StatusBarIcons
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusSlotsTest {
    @Test fun readsBothDumpShapes() {
        val out = """
            |StatusBarIconList state:
            |  icon slots: 3
            |     0: (alarm_clock) []
            |     1: (wifi) [ StatusBarIconHolder(...) ]
            |    [2]: (ims_volte)
            |Other section
            |  3: (not_a_slot)
            |    zen -> StatusBarIcon(icon=Icon(typ=RESOURCE pkg=android id=0x0) visible user=0 )
        """.trimMargin()
        assertEquals(listOf("alarm_clock", "wifi", "ims_volte", "zen"), StatusBarIcons.parseSlots(out))
    }
}
