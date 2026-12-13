package com.pluskey

import com.pluskey.apps.AppManager
import com.pluskey.apps.AppManager.App
import com.pluskey.apps.AppManager.Op
import com.pluskey.apps.AppManager.State
import com.pluskey.apps.Uad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppManagerTest {
    @Test fun pmList() {
        val s = AppManager.parsePmList("package:com.a\r\npackage:com.b uid:10001\n\nWARNING: junk\n  package:com.c  \n")
        assertEquals(setOf("com.a", "com.b", "com.c"), s)
    }

    @Test fun states() {
        val installed = setOf("on", "off", "frozen", "both")
        val disabled = setOf("off", "both", "gone")
        val suspended = setOf("frozen", "both")
        assertEquals(State.ENABLED, AppManager.stateOf("on", installed, disabled, suspended))
        assertEquals(State.DISABLED, AppManager.stateOf("off", installed, disabled, suspended))
        assertEquals(State.FROZEN, AppManager.stateOf("frozen", installed, disabled, suspended))
        assertEquals(State.DISABLED, AppManager.stateOf("both", installed, disabled, suspended))
        // In `pm list packages -u` but not in the normal list = uninstalled for the user.
        assertEquals(State.UNINSTALLED, AppManager.stateOf("gone", installed, disabled, suspended))
    }

    @Test fun pluskeyAndShizukuAreLocked() {
        for (p in listOf("com.pluskey", "moe.shizuku.privileged.api", "moe.shizuku.manager", "rikka.shizuku.fork", "com.x.Shizuku"))
            assertTrue(p, AppManager.isLocked(p))
        assertTrue(AppManager.isLocked("com.pluskey.debug", own = "com.pluskey.debug"))
        assertFalse(AppManager.isLocked("com.google.android.youtube"))
        for (s in State.entries) {
            assertTrue(AppManager.opsFor("com.pluskey", s).isEmpty())
            assertTrue(AppManager.opsFor("moe.shizuku.privileged.api", s).isEmpty())
        }
    }

    @Test fun opsFitTheState() {
        assertEquals(listOf(Op.REINSTALL), AppManager.opsFor("a", State.UNINSTALLED))
        assertTrue(Op.ENABLE in AppManager.opsFor("a", State.DISABLED))
        assertFalse(Op.DISABLE in AppManager.opsFor("a", State.DISABLED))
        assertTrue(Op.UNFREEZE in AppManager.opsFor("a", State.FROZEN))
        assertFalse(Op.FREEZE in AppManager.opsFor("a", State.FROZEN))
        assertEquals(setOf(Op.FORCE_STOP, Op.FREEZE, Op.DISABLE, Op.UNINSTALL), AppManager.opsFor("a", State.ENABLED).toSet())
    }

    @Test fun commandsQuoteThePackage() {
        assertEquals("pm uninstall --user 0 'com.a'", AppManager.command(Op.UNINSTALL, "com.a"))
        assertEquals("pm disable-user --user 0 'com.a'", AppManager.command(Op.DISABLE, "com.a"))
        assertEquals("pm suspend --user 0 'com.a'", AppManager.command(Op.FREEZE, "com.a"))
        assertEquals("pm unsuspend --user 0 'com.a'", AppManager.command(Op.UNFREEZE, "com.a"))
        assertEquals("pm enable --user 0 'com.a'", AppManager.command(Op.ENABLE, "com.a"))
        assertEquals("cmd package install-existing --user 0 'com.a'", AppManager.command(Op.REINSTALL, "com.a"))
        assertEquals("am force-stop --user 0 'com.a'", AppManager.command(Op.FORCE_STOP, "com.a"))
        assertEquals("pm uninstall --user 0 'a'\\''; reboot'", AppManager.command(Op.UNINSTALL, "a'; reboot"))
    }

    @Test fun successNeedsExitCodeAndCleanOutput() {
        assertTrue(AppManager.succeeded(true, "Success"))
        assertTrue(AppManager.succeeded(true, "Package com.a new state: disabled-user"))
        assertTrue(AppManager.succeeded(true, ""))
        assertFalse(AppManager.succeeded(false, "Success"))
        assertFalse(AppManager.succeeded(true, "Failure [not installed for 0]"))
        assertFalse(AppManager.succeeded(true, "Error: java.lang.SecurityException"))
        // The package's own name doesn't count as an error.
        assertTrue(AppManager.succeeded(true, "Package com.errorlog new state: disabled-user", "com.errorlog"))
    }

    @Test fun sorting() {
        val a = App("a", "Alpha", false, State.ENABLED, lastUsed = 100, foregroundMs = 50)
        val b = App("b", "beta", true, State.ENABLED, lastUsed = 300, foregroundMs = 0)
        val c = App("c", "Charlie", false, State.DISABLED, lastUsed = 200, foregroundMs = 900)
        val all = listOf(c, a, b)
        assertEquals(listOf("b", "a", "c"), AppManager.sort(all, AppManager.Sort.LEAST_USED).map { it.pkg })
        assertEquals(listOf("c", "a", "b"), AppManager.sort(all, AppManager.Sort.MOST_USED).map { it.pkg })
        assertEquals(listOf("b", "c", "a"), AppManager.sort(all, AppManager.Sort.LAST_USED).map { it.pkg })
        assertEquals(listOf("a", "b", "c"), AppManager.sort(all, AppManager.Sort.NAME).map { it.pkg })
    }

    @Test fun uadList() {
        val m = Uad.parse("""{
            "com.a": {"list":"Oem","description":"Bloat.\nSafe.","dependencies":[],"removal":"Recommended"},
            "com.b": {"list":"Google","description":"x","removal":"unsafe"},
            "com.c": {"list":"Misc","description":"y","removal":"Something new"},
            "com.d": "not an object",
            "com.e": {}
        }""")
        assertEquals(Uad.Level.RECOMMENDED, m["com.a"]?.level)
        assertEquals("Bloat.\nSafe.", m["com.a"]?.description)
        assertEquals("Oem", m["com.a"]?.list)
        assertEquals(Uad.Level.UNSAFE, m["com.b"]?.level)
        assertNull(m["com.c"]?.level)
        assertNull(m["com.d"])
        assertEquals("", m["com.e"]?.description)
        assertTrue(Uad.parse("not json").isEmpty())
        assertTrue(Uad.parse("[]").isEmpty())
    }

    @Test fun uadDate() {
        assertEquals(java.time.Instant.parse("2026-11-21T04:28:20Z").toEpochMilli(),
            Uad.parseCommitDate("""[{"commit":{"committer":{"date":"2026-11-21T04:28:20Z"}}}]"""))
        assertNull(Uad.parseCommitDate("[]"))
        assertNull(Uad.parseCommitDate("{\"message\":\"rate limited\"}"))
    }
}

class AppKindTest {
    @Test fun storeInstalledServicesCountAsSystem() {
        val svc = com.pluskey.apps.AppManager.App("com.google.android.safetycore", "SafetyCore", false,
            com.pluskey.apps.AppManager.State.ENABLED, 0, 0, service = true)
        org.junit.Assert.assertTrue(svc.systemLike)
        org.junit.Assert.assertFalse(svc.system)
        val game = svc.copy(pkg = "com.game", service = false)
        org.junit.Assert.assertFalse(game.systemLike)
    }
}
