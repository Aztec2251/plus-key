package com.pluskey.shell

import android.content.Context
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku as the shell user (uid 2000). Shell is in the `input` group, so it can
 * read /dev/input/event* directly: that's how keys the OS never hands to apps (like the Plus Key,
 * or anything with the screen off) are seen. Events are read, never grabbed, so the system
 * still gets them too.
 */
class ShellService() : IShellService.Stub() {

    private var appContext: Context? = null

    constructor(context: Context) : this() {
        appContext = context
    }

    @Volatile private var generation = 0
    private val streams = mutableListOf<FileInputStream>()

    override fun destroy() {
        stopKeyMonitor()
        exitProcess(0)
    }

    override fun exec(cmd: String): String {
        if (cmd.trimStart().startsWith("@")) return builtin(cmd.trim())
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
        reader.join(1000)
        return out.toString()
    }

    @Volatile private var longPid: String? = null
    @Volatile private var longCancelled = false

    /**
     * Terminal commands: longer timeout, no stdin, output capped so it fits through the binder.
     * The script records its pid then execs the command in place, so cancel can kill the whole tree.
     */
    override fun execLong(cmd: String, timeoutSec: Int): String {
        val pidFile = "/data/local/tmp/pluskey_term.pid"
        runCatching { File(pidFile).delete() }
        val p = ProcessBuilder("sh", "-c", "echo $$ > $pidFile; exec sh -c \"\$1\"", "sh", cmd)
            .redirectErrorStream(true).start()
        runCatching { p.outputStream.close() }
        longCancelled = false
        longPid = null
        val out = StringBuilder()
        val cap = 400_000
        var truncated = false
        val reader = thread {
            runCatching {
                val r = p.inputStream.bufferedReader()
                val buf = CharArray(8192)
                while (true) {
                    val n = r.read(buf)
                    if (n < 0) break
                    synchronized(out) {
                        if (out.length < cap) out.append(buf, 0, minOf(n, cap - out.length)) else truncated = true
                    }
                }
            }
        }
        repeat(20) {
            if (longPid == null) longPid = runCatching { File(pidFile).readText().trim().ifEmpty { null } }.getOrNull()
            if (longPid != null || !p.isAlive) return@repeat
            Thread.sleep(10)
        }
        val finished = if (timeoutSec <= 0) { p.waitFor(); true } else p.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
        if (!finished) killLong(p)
        reader.join(2000)
        longPid = null
        val code = when {
            longCancelled -> 130
            !finished -> 124
            else -> p.exitValue()
        }
        val note = when {
            longCancelled -> "\n[cancelled]"
            !finished -> "\n[stopped after $timeoutSec s]"
            else -> ""
        }
        val text = synchronized(out) { out.toString() }
        return text + (if (truncated) "\n[output cut off at ${cap / 1000}k characters]" else "") + note + "\n__pk_exit=$code"
    }

    override fun cancelLong() {
        longCancelled = true
        longPid?.let { killTree(it) }
    }

    private fun killLong(p: java.lang.Process) {
        longPid?.let { killTree(it) }
        p.destroyForcibly()
    }

    private fun killTree(pid: String) {
        runCatching {
            ProcessBuilder("sh", "-c", "k() { for c in \$(pgrep -P \$1); do k \$c; done; kill -9 \$1; }; k $pid")
                .redirectErrorStream(true).start().waitFor(3, TimeUnit.SECONDS)
        }
    }

    @Synchronized
    override fun startKeyMonitor(listener: IKeyListener) {
        stopKeyMonitor()
        val gen = generation
        val evSize = if (Process.is64Bit()) 24 else 16
        val typeOff = evSize - 8
        val lines = mutableListOf<String>()
        val failed = mutableListOf<String>()

        val devs = File("/dev/input").listFiles { f -> f.name.startsWith("event") }
        if (devs == null) lines += "Cannot list /dev/input (permission denied?)"
        devs?.sortedBy { it.name.removePrefix("event").toIntOrNull() ?: 0 }?.forEach { dev ->
            val sys = File("/sys/class/input/${dev.name}/device")
            val name = sys.resolve("name").readOrNull() ?: dev.name
            val keys = sys.resolve("capabilities/key").readOrNull()
            val sw = sys.resolve("capabilities/sw").readOrNull()
            val abs = sys.resolve("capabilities/abs").readOrNull()
            // Unreadable capabilities = unknown, so open it anyway. Only skip what we know is useless.
            val skip = when {
                abs != null && isTouchscreen(abs) -> "touchscreen"
                keys == "0" && sw == "0" -> "no buttons"
                else -> null
            }
            if (skip != null) { lines += "${dev.name}  $name  - skipped ($skip)"; return@forEach }
            val stream = try { FileInputStream(dev) } catch (e: Exception) {
                failed += dev.path
                lines += "${dev.name}  $name  - can't open (${e.message}), using getevent"
                return@forEach
            }
            streams += stream
            lines += "${dev.name}  $name  - listening"

            thread(name = "evdev-${dev.name}", isDaemon = true) {
                val buf = ByteArray(evSize * 32)
                try {
                    while (gen == generation) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        var o = 0
                        while (o + evSize <= n) {
                            if (gen != generation) break
                            emit(listener, u16(buf, o + typeOff), u16(buf, o + typeOff + 2), i32(buf, o + typeOff + 4), name)
                            o += evSize
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }

        // Fallback for devices we couldn't open ourselves: the system getevent tool.
        if (failed.isNotEmpty()) {
            val p = runCatching { ProcessBuilder(listOf("getevent", "-q") + failed).redirectErrorStream(true).start() }.getOrNull()
            if (p == null) lines += "getevent fallback failed to start"
            else {
                procs += p
                val re = Regex("""^(/dev/input/event\d+): ([0-9a-f]{4}) ([0-9a-f]{4}) ([0-9a-f]{8})""")
                thread(name = "getevent", isDaemon = true) {
                    runCatching {
                        p.inputStream.bufferedReader().forEachLine { line ->
                            if (gen != generation) return@forEachLine
                            val m = re.find(line.trim()) ?: return@forEachLine
                            val (dev, t, c, v) = m.destructured
                            emit(listener, t.toInt(16), c.toInt(16), v.toLong(16).toInt(), dev.substringAfterLast('/'))
                        }
                    }
                }
            }
        }
        report = lines.joinToString("\n")
    }

    private fun emit(listener: IKeyListener, type: Int, code: Int, value: Int, name: String) {
        when {
            // EV_KEY, except touch-tool buttons (BTN_TOOL_*, BTN_TOUCH…)
            type == 1 && code !in 0x140..0x14f -> listener.onRawKey(code, value, name)
            // EV_SW (sliders/switches): reported as code + 0x1000, a flip counts as one press
            type == 5 -> {
                listener.onRawKey(SWITCH_BASE + code, 1, name)
                listener.onRawKey(SWITCH_BASE + code, 0, name)
            }
        }
    }

    // ---------- built-ins: things with no shell command ----------

    /** Returns output followed by "__pk_exit=N", same shape as a wrapped shell command. */
    private fun builtin(cmd: String): String {
        val r = runCatching {
            when (cmd) {
                "@hotspot on" -> { setHotspot(true); "Hotspot starting" }
                "@hotspot off" -> { setHotspot(false); "Hotspot stopped" }
                "@hotspot status" -> if (hotspotOn()) "on" else "off"
                else -> error("Unknown built-in: $cmd (try @hotspot on|off|status)")
            }
        }
        return r.fold({ "$it\n__pk_exit=0" }, { "${it.cause?.message ?: it.message}\n__pk_exit=1" })
    }

    /** A Context that acts as com.android.shell, which matches our uid and holds TETHER_PRIVILEGED. */
    private val shellContext: Context by lazy {
        val base = appContext ?: run {
            val at = Class.forName("android.app.ActivityThread")
            val t = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
            at.getMethod("getSystemContext").invoke(t) as Context
        }
        base.createPackageContext("com.android.shell", 0)
    }

    private fun setHotspot(on: Boolean) {
        val tm = shellContext.getSystemService("tethering") ?: error("Tethering service unavailable")
        val tmCls = Class.forName("android.net.TetheringManager")
        if (!on) {
            tmCls.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(tm, 0) // TETHERING_WIFI
            return
        }
        val reqCls = Class.forName("android.net.TetheringManager\$TetheringRequest")
        val builderCls = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
        val builder = builderCls.getConstructor(Int::class.javaPrimitiveType).newInstance(0)
        val request = builderCls.getMethod("build").invoke(builder)
        val cbCls = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
        val cb = java.lang.reflect.Proxy.newProxyInstance(cbCls.classLoader, arrayOf(cbCls)) { _, _, _ -> null }
        tmCls.getMethod("startTethering", reqCls, java.util.concurrent.Executor::class.java, cbCls)
            .invoke(tm, request, java.util.concurrent.Executor { it.run() }, cb)
    }

    private fun hotspotOn(): Boolean {
        val wm = shellContext.getSystemService(Context.WIFI_SERVICE) ?: return false
        return wm.javaClass.getMethod("isWifiApEnabled").invoke(wm) as Boolean
    }

    @Volatile private var report = "Listener not started"
    private val procs = mutableListOf<java.lang.Process>()

    override fun inputReport(): String =
        "uid=${Process.myUid()}  64bit=${Process.is64Bit()}\n" + report

    @Synchronized
    override fun stopKeyMonitor() {
        generation++
        streams.forEach { runCatching { it.close() } }
        streams.clear()
        procs.forEach { runCatching { it.destroy() } }
        procs.clear()
    }

    /** abs capability bitmap is hex words, highest first; bit 53 = ABS_MT_POSITION_X. */
    private fun isTouchscreen(abs: String): Boolean {
        val low = abs.split(' ').lastOrNull()?.toULongOrNull(16) ?: return false
        return (low shr 53) and 1uL == 1uL
    }

    companion object { const val SWITCH_BASE = 0x1000 }

    private fun File.readOrNull() = runCatching { readText().trim() }.getOrNull()
    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun i32(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24)
}
