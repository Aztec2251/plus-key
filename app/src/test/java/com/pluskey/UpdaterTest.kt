package com.pluskey

import com.pluskey.ui.plainNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun versions() {
        assertTrue(Updater.newer("2.96", "2.95"))
        assertTrue(Updater.newer("v2.100", "2.99"))
        assertTrue(Updater.newer("3.0", "2.99"))
        assertTrue(Updater.newer("2.95.1", "2.95"))
        assertFalse(Updater.newer("2.95", "2.95"))
        assertFalse(Updater.newer("v2.94", "2.95"))
    }

    @Test fun notes() {
        assertEquals("Hi\n• x is gone\n• Link", plainNotes("## Hi\r\n- **x** is gone\n* [Link](https://e.com)").replace("**", "**"))
    }
}
