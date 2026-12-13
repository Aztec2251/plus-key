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

    @Test fun readsEachSourceAndSpotsCutOffReads() {
        val g = SettingsDiff.parseSource("global", "wifi_on=1\nsame=x=y\n${SettingsDiff.END}\n")!!
        assertEquals("1", g[Key("global", "wifi_on")])
        assertEquals("x=y", g[Key("global", "same")])
        // No end marker: the read was cut off, so it isn't used.
        assertEquals(null, SettingsDiff.parseSource("system", "screen_off_timeout=60000\nhalf"))
        val p = SettingsDiff.parseSource("prop", "[persist.sys.x]: [1]\n[ro.build.id]: [ABC]\n[empty]: []\n[odd]: [a]: [b]\n${SettingsDiff.END}")!!
        assertEquals("1", p[Key("prop", "persist.sys.x")])
        assertEquals("", p[Key("prop", "empty")])
        assertEquals("a]: [b", p[Key("prop", "odd")])
        assertTrue(Key("prop", "ro.build.id") !in p)
        val c = SettingsDiff.parseSource("config", "privacy/location_enabled=true\n${SettingsDiff.END}")!!
        assertEquals("true", c[Key("config", "privacy/location_enabled")])
        assertTrue(SettingsDiff.sourceCommand("secure").startsWith("settings list secure"))
        assertTrue(SettingsDiff.sourceCommand("config").endsWith("echo ${SettingsDiff.END}"))
    }

    @Test fun onlySourcesEverySnapshotReadAreCompared() {
        val a = mapOf(Key("global", "k") to "1", Key("prop", "p") to "x")
        val b = mapOf(Key("global", "k") to "2") // the prop read failed this time
        val c = mapOf(Key("global", "k") to "1", Key("prop", "p") to "y")
        assertEquals(setOf("global"), SettingsDiff.common(a, b, c))
        val r = SettingsDiff.candidates(a, b, c, emptySet())
        assertEquals(listOf(Key("global", "k")), r.list.map { it.key })
        assertEquals(SettingsDiff.Match.EXACT, r.match)
    }

    @Test fun ignoresRefreshRateThatPlusKeyChangesPerApp() {
        val rate = Key("system", "peak_refresh_rate")
        val dns = Key("global", "private_dns_mode")
        val adfr = Key("system", "adfr_policy_change")
        val base = mapOf(rate to "165.0", adfr to "12544", dns to "off")
        val changed = mapOf(rate to "60.000004", adfr to "12548", dns to "hostname")
        val back = mapOf(rate to "165.0", adfr to "12544", dns to "off")
        val r = SettingsDiff.candidates(base, changed, back, emptySet())
        assertEquals(listOf(dns), r.list.map { it.key })
        assertEquals(SettingsDiff.Match.EXACT, r.match)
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
        val r = SettingsDiff.candidates(snap("x" to "0"), snap("x" to "0", "new" to "1"), snap("x" to "0"), emptySet())
        assertEquals(listOf(SettingsDiff.Candidate(Key("global", "new"), null, "1")), r.list)
    }

    @Test fun fallsBackWhenNothingWentBackExactly() {
        val r = SettingsDiff.candidates(snap("k" to "null"), snap("k" to "1"), snap("k" to "0"), emptySet())
        assertFalse(r.exact)
        assertEquals(SettingsDiff.Match.CLOSE, r.match)
        assertEquals(listOf(Key("global", "k")), r.list.map { it.key })
        // Changed once and stayed: only offered when nothing better exists.
        val oneWay = SettingsDiff.candidates(snap("k" to "0", "j" to "a"), snap("k" to "1", "j" to "b"), snap("k" to "1", "j" to "a"), emptySet())
        assertEquals(SettingsDiff.Match.EXACT, oneWay.match)
        assertEquals(listOf(Key("global", "j")), oneWay.list.map { it.key })
        assertEquals(SettingsDiff.Match.ONE_WAY, SettingsDiff.candidates(snap("k" to "0"), snap("k" to "1"), snap("k" to "1"), emptySet()).match)
        // Something that also moved during the noise check still counts if it followed the user exactly,
        // but only after anything quiet.
        val noisy = SettingsDiff.candidates(snap("k" to "0"), snap("k" to "1"), snap("k" to "0"), setOf(Key("global", "k")))
        assertEquals(SettingsDiff.Match.EXACT_NOISY, noisy.match)
        // Noise that didn't go back is never offered.
        assertEquals(SettingsDiff.Match.NONE,
            SettingsDiff.candidates(snap("k" to "0"), snap("k" to "1"), snap("k" to "2"), setOf(Key("global", "k"))).match)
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

    @Test fun overlaysAndDisabledApps() {
        val ov = SettingsDiff.parseOverlays("android\n[x] com.a.nav.gestural\n[ ] com.a.nav.threebutton\n    [x] com.b.icons\nnoise line\n")
        assertEquals(mapOf("com.a.nav.gestural" to "on", "com.a.nav.threebutton" to "off", "com.b.icons" to "on"), ov)
        val pk = SettingsDiff.parseDisabled("package:com.x\r\npackage:com.y\nError: something\n")
        assertEquals(mapOf("com.x" to "disabled", "com.y" to "disabled"), pk)
        val src = SettingsDiff.parseSource("overlay", "[x] o.p\n${SettingsDiff.END}\n")!!
        assertEquals("on", src[Key("overlay", "o.p")])
    }

    @Test fun clockValuesAreNeverTheAnswer() {
        val now = 1_797_177_702_395L
        assertTrue(SettingsDiff.looksLikeClock(listOf("1797177702395", "1797177720013"), now))
        assertTrue(SettingsDiff.looksLikeClock(listOf("1797177702", null), now))
        assertFalse(SettingsDiff.looksLikeClock(listOf("0", "1"), now))
        assertFalse(SettingsDiff.looksLikeClock(listOf("30000", "60000"), now))
        assertFalse(SettingsDiff.looksLikeClock(listOf("1797177702395", "abc"), now))
        assertFalse(SettingsDiff.looksLikeClock(listOf(null), now))
    }

    @Test fun changedKeysSkipsNoiseOwnedAndClocks() {
        val t0 = System.currentTimeMillis()
        val a = mapOf(Key("global", "clock") to "$t0", Key("system", "hp") to "0", Key("global", "n") to "1",
            Key("system", "peak_refresh_rate") to "165.0")
        val b = mapOf(Key("global", "clock") to "${t0 + 5000}", Key("system", "hp") to "1", Key("global", "n") to "2",
            Key("system", "peak_refresh_rate") to "60.0")
        assertEquals(listOf(Key("system", "hp")), SettingsDiff.changedKeys(a, b, setOf(Key("global", "n"))))
    }

    @Test fun overlayAndPackageCommandsInAShell() {
        for (sh in shells) {
            val fake = "cmd() { if [ \"\$2\" = list ]; then printf '[x] com.on\\n[ ] com.off\\n[x] com.on.more\\n'; " +
                "else for a in \"\$@\"; do printf '[%s]\\n' \"\$a\"; done; fi; }; " +
                "pm() { if [ \"\$1\" = list ]; then printf 'package:com.dis\\n'; else for a in \"\$@\"; do printf '[%s]\\n' \"\$a\"; done; fi; }; "
            assertEquals(sh, "on\n", run(sh, fake + SettingsDiff.getCommand("overlay", "com.on")))
            assertEquals(sh, "off\n", run(sh, fake + SettingsDiff.getCommand("overlay", "com.off")))
            assertEquals(sh, "off\n", run(sh, fake + SettingsDiff.getCommand("overlay", "com.o")))
            assertEquals(sh, "[overlay]\n[enable]\n[com.o]\n", run(sh, fake + SettingsDiff.putCommand("overlay", "com.o", "on")))
            assertEquals(sh, "[overlay]\n[disable]\n[com.o]\n", run(sh, fake + SettingsDiff.putCommand("overlay", "com.o", "off")))
            assertEquals(sh, "disabled\n", run(sh, fake + SettingsDiff.getCommand("package", "com.dis")))
            assertEquals(sh, "null\n", run(sh, fake + SettingsDiff.getCommand("package", "com.di")))
            assertEquals(sh, "[disable-user]\n[--user]\n[0]\n[com.x]\n", run(sh, fake + SettingsDiff.putCommand("package", "com.x", "disabled")))
            assertEquals(sh, "[enable]\n[com.x]\n", run(sh, fake + SettingsDiff.putCommand("package", "com.x", null)))
            val (cyc, _) = SettingsDiff.cyclerCommands("overlay", "com.o", listOf("on", "off"))
            assertEquals(sh, "[overlay]\n[enable]\n[com.o]\n", run(sh, fake + cyc.replace("{qvalue}", com.pluskey.shell.Sh.q("on"))))
        }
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
            // Properties and device config are set their own way.
            assertEquals(sh, "[persist.x]\n[$nasty]\n", run(sh, "setprop() { for a in \"\$@\"; do printf '[%s]\\n' \"\$a\"; done; }; " +
                SettingsDiff.putCommand("prop", "persist.x", nasty)))
            assertEquals(sh, "[put]\n[privacy]\n[flag]\n[$nasty]\n", run(sh, "device_config() { for a in \"\$@\"; do printf '[%s]\\n' \"\$a\"; done; }; " +
                SettingsDiff.putCommand("config", "privacy/flag", nasty)))
            // Exact status check.
            val sw = SettingsDiff.switchCommands("system", "k", "0", "10")
            assertEquals(sh, "PK_ON\n", run(sh, sw.status, current = "0"))
            assertEquals(sh, "PK_OFF\n", run(sh, sw.status, current = "10"))
        }
        assertFalse(File("/tmp/pwned").exists())
    }
}
