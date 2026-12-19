package com.pluskey

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateNotesTest {
    @Test fun notesBecomePlainText() {
        val notes = "# **Big update**\n\n- New toggle maker\n* Faster menus\n\nPlain line"
        assertEquals("Big update\n• New toggle maker\n• Faster menus\nPlain line", Updater.plain(notes))
    }

    @Test fun emptyNotesStayEmpty() {
        assertEquals("", Updater.plain("  \n\n"))
    }
}
