package com.pluskey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class AnnouncementsTest {
    @Test fun parsesNumberTitleOptionsAndBody() {
        val a = Announcements.parse("3\r\n# Hello there\r\nbutton: Try it | apps\r\nuntil: 2027-01-31\r\n\r\nLine one\r\nuntil: stays text\r\n")!!
        assertEquals(3, a.number)
        assertEquals("Hello there", a.title)
        assertEquals("Try it", a.buttonLabel)
        assertEquals("apps", a.buttonTarget)
        assertEquals(LocalDate.of(2027, 1, 31), a.until)
        assertEquals("Line one\nuntil: stays text", a.body)
    }

    @Test fun plainTitleWithoutHashAndNoOptions() {
        val a = Announcements.parse("\n  7 \nNews\nSome **bold** text")!!
        assertEquals(7, a.number)
        assertEquals("News", a.title)
        assertNull(a.buttonLabel)
        assertEquals("Some **bold** text", a.body)
    }

    @Test fun nothingToShow() {
        assertNull(Announcements.parse(""))
        assertNull(Announcements.parse("0\n# Title\nText"))
        assertNull(Announcements.parse("abc\n# Title"))
        assertNull(Announcements.parse("4\n"))
        assertNull(Announcements.parse("404: Not Found"))
    }

    @Test fun badOptionsAreIgnored() {
        val a = Announcements.parse("2\n# T\nbutton: no target\nuntil: someday\nBody")!!
        assertNull(a.buttonLabel); assertNull(a.until)
        assertEquals("Body", a.body)
    }

    @Test fun showsOnlyNewerAndNotExpired() {
        val a = Announcements.parse("5\n# T\nuntil: 2027-01-31\nx")!!
        val day = LocalDate.of(2027, 1, 31)
        assertTrue(Announcements.shouldShow(a, 4, day))
        assertTrue(Announcements.shouldShow(a, 0, day))
        assertFalse(Announcements.shouldShow(a, 5, day))
        assertFalse(Announcements.shouldShow(a, 9, day))
        assertFalse(Announcements.shouldShow(a, 4, day.plusDays(1)))
    }

    /** The live announcement.md must be one the app can read: empty / 0, or a number and a title. */
    @Test fun repoAnnouncementIsValid() {
        val f = listOf(File("announcement.md"), File("../announcement.md")).first { it.exists() }
        val text = f.readText()
        val first = text.lines().firstOrNull { it.isNotBlank() }?.trim()
        val a = Announcements.parse(text)
        if (first == null || first == "0") assertNull(a)
        else { assertTrue("line 1 must be a number", first.toIntOrNull() != null); assertTrue(a != null && a.title.isNotBlank()) }
    }
}

class A11ySwitchTest {
    private val me = "com.pluskey/com.pluskey.service.KeyService"
    @Test fun addsAndRemovesOnlyPlusKey() {
        val f = com.pluskey.toggles.A11ySwitch::withService
        assertEquals("a/b:$me", f("a/b", me, true))
        assertEquals("a/b:$me", f("a/b:$me", me, true))
        assertEquals("a/b:c/d", f("a/b:${me.uppercase()}:c/d", me, false))
        assertEquals("", f(me, me, false))
        assertEquals(me, f(null, me, true))
        assertEquals("", f(null, me, false))
    }
}

class ReadOnlyTest {
    @Test fun reservedPropertiesAreReadOnly() {
        val k = com.pluskey.toggles.SettingsDiff::readOnly
        fun key(ns: String, n: String) = com.pluskey.toggles.SettingsDiff.Key(ns, n)
        assertTrue(k(key("prop", "sys.oplus.high.performance")))
        assertTrue(k(key("prop", "init.svc.foo")))
        assertFalse(k(key("prop", "persist.sys.foo")))
        assertFalse(k(key("prop", "debug.hwui.renderer")))
        assertFalse(k(key("system", "sys.anything")))
    }
}
