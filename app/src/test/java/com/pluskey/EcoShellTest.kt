package com.pluskey

import com.pluskey.model.EcoCfg
import com.pluskey.toggles.EcoMode
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Every script Eco mode sends to the phone must parse in mksh, Android's shell, for every combination of options.
 * Skipped where mksh isn't installed.
 */
class EcoShellTest {
    private val mksh = listOf("/usr/bin/mksh", "/bin/mksh").firstOrNull { File(it).canExecute() }

    /** Parses [script] the way Toggles.exec sends it: wrapped in ( … ) 2>&1. */
    private fun parses(script: String): String? {
        val f = File.createTempFile("eco", ".sh").apply { writeText("( $script\n) 2>&1; echo \"__pk_exit=\$?\"\n"); deleteOnExit() }
        val p = ProcessBuilder(mksh!!, "-n", f.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        return if (p.waitFor() == 0) null else out.trim()
    }

    private fun configs(): List<EcoCfg> {
        val flags = 14
        return (0 until (1 shl flags) step 37).map { m ->
            fun b(i: Int) = (m shr i) and 1 == 1
            EcoCfg(deepSleep = b(0), scanOff = b(1), fastAnim = b(2), darkMode = b(3), clearBackground = b(4),
                quickDoze = b(5), longerSleep = b(6), restrictBackground = b(7), locationOff = b(8), dataSaver = b(9),
                noAnim = b(10), hapticsOff = b(11), shortTimeout = b(12), sleepDelaySec = if (b(13)) 15 else 600)
        } + EcoCfg() + EcoCfg(deepSleep = true, scanOff = true, fastAnim = true, darkMode = true, clearBackground = true,
            quickDoze = true, longerSleep = true, restrictBackground = true, locationOff = true, dataSaver = true,
            noAnim = true, hapticsOff = true, shortTimeout = true)
    }

    @Test fun everyScriptParses() {
        assumeTrue("mksh not installed", mksh != null)
        val keep = listOf("com.pluskey", "com.whatsapp", "com.google.android.inputmethod.latin")
        val bad = mutableListOf<String>()
        for (e in configs()) {
            for (on in listOf(true, false)) parses(EcoMode.command(e, on))?.let { bad += "command(on=$on, $e): $it" }
            parses(EcoMode.screenOffCommand(e, keep))?.let { bad += "screenOff($e): $it" }
        }
        parses(EcoMode.SCREEN_ON_FOR_TEST)?.let { bad += "screenOn: $it" }
        assertTrue(bad.take(3).joinToString("\n"), bad.isEmpty())
    }
}
