package com.pluskey

import com.pluskey.toggles.SettingsDiff
import com.pluskey.toggles.SettingsDiff.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsDiffTest {
    @Test fun parsesValuesWithEqualsEmptyAndLineBreaks() {
        val m = SettingsDiff.parseList(
            "a=1\r\nempty=\nurl=https://x.com/?q=1&b=2\nmulti=first\nsecond line\nspaced value=ignored\nlast= padded \n\n",
        )
        assertEquals("1", m["a"])
        assertEquals("", m["empty"])
        assertEquals("https://x.com/?q=1&b=2", m["url"])
        // A line that isn't "key=" continues the value before it.
        assertEquals("first\nsecond line\nspaced value=ignored", m["multi"])
        assertEquals(" padded ", m["last"])
        assertEquals(setOf("a", "empty", "url", "multi", "last"), m.keys)
    }

    @Test fun parsesAllThreeNamespaces() {
        val out = "@@pk_ns=global\nwifi_on=1\nsame=g\n@@pk_ns=system\nscreen_off_timeout=60000\nsame=s\n@@pk_ns=secure\nsame=x=y\n"
        val s = SettingsDiff.parseSnapshot(out)
        assertEquals("1", s[Key("global", "wifi_on")])
        assertEquals("60000", s[Key("system", "screen_off_timeout")])
        assertEquals("g", s[Key("global", "same")])
        assertEquals("s", s[Key("system", "same")])
        assertEquals("x=y", s[Key("secure", "same")])
        assertEquals(5, s.size)
        assertTrue(SettingsDiff.snapshotCommand().contains("settings list secure"))
    }

    private fun snap(vararg kv: Pair<String, String>) = kv.associate { Key("global", it.first) to it.second }

    @Test fun noiseIsWhateverChangesWhileIdle() {
        val n = SettingsDiff.noise(listOf(
            snap("clock" to "1", "steady" to "a", "appears" to "x"),
            snap("clock" to "2", "steady" to "a", "appears" to "x"),
            snap("clock" to "3", "steady" to "a"),
        ))
        assertEquals(setOf(Key("global", "clock"), Key("global", "appears")), n)
        assertTrue(SettingsDiff.noise(listOf(snap("a" to "1"))).isEmpty())
    }

    @Test fun findsTheKeyThatFollowedTheUser() {
        val base = snap("target" to "0", "clock" to "5", "other" to "x")
        val changed = snap("target" to "1", "clock" to "6", "other" to "x", "created" to "y")
        val back = snap("target" to "0", "clock" to "7", "other" to "x", "created" to "y")
        val r = SettingsDiff.candidates(base, changed, back, noise = setOf(Key("global", "clock")))
        assertTrue(r.exact)
        assertEquals(listOf(Key("global", "target")), r.list.map { it.key })
        assertEquals("0", r.list[0].before)
        assertEquals("1", r.list[0].after)
    }

    @Test fun keyThatAppearsAndDisappears() {
        val r = SettingsDiff.candidates(snap(), snap("new" to "1"), snap(), emptySet())
        assertEquals(listOf(SettingsDiff.Candidate(Key("global", "new"), null, "1")), r.list)
    }

    @Test fun fallsBackWhenNothingWentBackExactly() {
        val r = SettingsDiff.candidates(snap("k" to "null"), snap("k" to "1"), snap("k" to "0"), emptySet())
        assertFalse(r.exact)
        assertEquals(listOf(Key("global", "k")), r.list.map { it.key })
        // Changed once and stayed: not a match.
        assertTrue(SettingsDiff.candidates(snap("k" to "0"), snap("k" to "1"), snap("k" to "1"), emptySet()).list.isEmpty())
        // Noise never counts.
        assertTrue(SettingsDiff.candidates(snap("k" to "0"), snap("k" to "1"), snap("k" to "0"), setOf(Key("global", "k"))).list.isEmpty())
    }

    @Test fun distinctValuesKeepOrder() {
        assertEquals(listOf("80", "85", null, "90"), SettingsDiff.distinctValues(listOf("80", "85", "80", null, "90", "85")))
    }

    @Test fun switchStatusAvoidsFalseMatches() {
        val plain = SettingsDiff.switchCommands("global", "low_power", "1", "0")
        assertEquals("settings get global 'low_power'", plain.status)
        assertEquals("1", plain.onMatch)
        assertEquals("settings put global 'low_power' '1'", plain.on)
        assertEquals("settings put global 'low_power' '0'", plain.off)
        // "0" is inside "10", so a plain contains() check would always say on.
        val exact = SettingsDiff.switchCommands("system", "k", "0", "10")
        assertEquals("PK_ON", exact.onMatch)
        assertTrue(exact.status.contains("= '0' ]"))
        // Missing value = delete.
        assertEquals("settings delete secure 'k'", SettingsDiff.switchCommands("secure", "k", null, "1").on)
    }

    @Test fun names() {
        assertEquals("Screen off timeout", SettingsDiff.niceName("screen_off_timeout"))
        assertEquals("Oplus customize mode", SettingsDiff.niceName("oplus.customize-mode"))
    }

    // ---- the commands really work in a shell, with nasty values ----

    private val shells = listOf("/usr/bin/mksh", "/bin/mksh", "/bin/sh").filter { File(it).canExecute() }

    /** Runs [cmd] with a fake `settings` that prints each argument on its own line between [ ]. */
    private fun run(shell: String, cmd: String, current: String = "x"): String {
        val f = File.createTempFile("pkset", ".sh")
        f.writeText("settings() { if [ \"$1\" = get ]; then printf '%s\\n' ${com.pluskey.shell.Sh.q(current)}; return; fi; " +
            "for a in \"$@\"; do printf '[%s]\\n' \"\$a\"; done; }\n$cmd\n")
        val p = ProcessBuilder(shell, f.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(); f.delete()
        return out
    }

    @Test fun commandsSurviveQuotesAndSpecialCharacters() {
        val nasty = "a'b \"c\" \$(touch /tmp/pwned) ;|&*"
        for (sh in shells) {
            assertEquals(sh, "[put]\n[global]\n[k'ey]\n[$nasty]\n", run(sh, SettingsDiff.putCommand("global", "k'ey", nasty)))
            // Cycler: {qvalue} is replaced with the quoted value, as Toggles.setValue does.
            val (cyc, _) = SettingsDiff.cyclerCommands("system", "k", listOf("1", "2", null))
            assertEquals(sh, "[put]\n[system]\n[k]\n[$nasty]\n", run(sh, cyc.replace("{qvalue}", com.pluskey.shell.Sh.q(nasty))))
            assertEquals(sh, "[delete]\n[system]\n[k]\n", run(sh, cyc.replace("{qvalue}", com.pluskey.shell.Sh.q("null"))))
            val (simple, _) = SettingsDiff.cyclerCommands("system", "k", listOf("1", "2", "3"))
            assertEquals(sh, "[put]\n[system]\n[k]\n[$nasty]\n", run(sh, simple.replace("{qvalue}", com.pluskey.shell.Sh.q(nasty))))
            // Exact status check.
            val sw = SettingsDiff.switchCommands("system", "k", "0", "10")
            assertEquals(sh, "PK_ON\n", run(sh, sw.status, current = "0"))
            assertEquals(sh, "PK_OFF\n", run(sh, sw.status, current = "10"))
        }
        assertFalse(File("/tmp/pwned").exists())
    }
}
