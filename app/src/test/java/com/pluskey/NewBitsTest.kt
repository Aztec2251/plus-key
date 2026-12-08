package com.pluskey

import com.pluskey.flow.NetInfo
import com.pluskey.model.TileIcon
import com.pluskey.service.Haptics
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NewBitsTest {
    @Test fun everyVisibleIconHasADifferentOffIcon() {
        TileIcon.entries.filterNot { it.hidden }.forEach { i ->
            val (on, off) = TileIcon.pair(i)
            assert(on != off) { "$i has no off icon" }
            assertEquals(on to off, TileIcon.pair(on))
            assertEquals(on to off, TileIcon.pair(off))
        }
        assertEquals(TileIcon.COFFEE_ON to TileIcon.COFFEE, TileIcon.pair(TileIcon.COFFEE))
        assertEquals(TileIcon.WIFI to TileIcon.WIFI_OFF, TileIcon.pair(TileIcon.WIFI_OFF))
    }

    @Test fun networkGeneration() {
        assertEquals("5G", NetInfo.generation("LTE", "NR_NSA"))
        assertEquals("5G", NetInfo.generation("NR", "NONE"))
        assertEquals("4G", NetInfo.generation("LTE", "NONE"))
        assertEquals("3G", NetInfo.generation("HSPAP", "NONE"))
        assertEquals("none", NetInfo.generation("UNKNOWN", "NONE"))
    }

    @Test fun vibrationPattern() {
        assertArrayEquals(longArrayOf(40, 80, 40), Haptics.parsePattern("40, 80 40"))
        assertNull(Haptics.parsePattern(""))
        assertNull(Haptics.parsePattern("40, abc"))
    }
}
