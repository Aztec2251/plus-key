package com.pluskey.wear

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku as the shell user on the watch. It opens the watch's button devices (/dev/input/event*)
 * and grabs them, so the system no longer sees those presses at all. Presses PlusKey hasn't mapped are handed
 * straight back by injecting the same key, so every button keeps its normal job unless you've mapped it.
 *
 * Safety: the grab belongs to the open file. If PlusKey dies, stops, or this process ends, the file closes
 * and the system gets the buttons back by itself.
 */
class WatchShell() : IWatchShell.Stub() {
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) : this()

    init {
        if (Build.VERSION.SDK_INT >= 28) runCatching { org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("") }
    }

    private class Dev(val path: String, val name: String, val stream: FileInputStream, val held: Boolean, val keymap: Map<Int, Int>)

    @Volatile private var generation = 0
    private val devs = mutableListOf<Dev>()
    @Volatile private var listener: IWatchKeys? = null
    @Volatile private var takenScans = IntArray(0)
    @Volatile private var takenCodes = IntArray(0)
    @Volatile private var takeAll = false
    private val downTimes = HashMap<Int, Long>()
    private val death = android.os.IBinder.DeathRecipient { stop() }

    override fun destroy() { stop(); exitProcess(0) }

    override fun exec(cmd: String): String {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val r = thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }
        if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
        r.join(1000)
        return out.toString()
    }

    override fun ack() { lastAck = SystemClock.uptimeMillis() }

    @Volatile private var lastAck = 0L
    private val watchdog = android.os.Handler(android.os.HandlerThread("watchdog").apply { start() }.looper)

    private val logFile = File("/data/local/tmp/pluskey_watch.log")

    /** To the watch log in PlusKey, and to /data/local/tmp/pluskey_watch.log (readable from adb even if PlusKey isn't). */
    private fun log(t: String, toApp: Boolean = true) {
        runCatching {
            if (logFile.length() > 64_000) logFile.delete()
            logFile.appendText(java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date()) + "  " + t + "\n")
        }
        if (toApp) runCatching { listener?.onLog(t) }
    }

    /** PlusKey stopped answering (or can't hand presses back): give the buttons back to the watch. */
    private fun failsafe(why: String) {
        if (devs.none { it.held }) return
        log("Let go of all buttons: $why")
        thread { stop() }
    }

    override fun setTaken(scans: IntArray, keyCodes: IntArray, all: Boolean) {
        val changed = !scans.contentEquals(takenScans) || !keyCodes.contentEquals(takenCodes)
        takenScans = scans; takenCodes = keyCodes; takeAll = all
        // Hold only the devices that have a button PlusKey wants: re-open when that changes.
        val l = listener
        if (changed && l != null) start(l)
    }

    /** Whether a device's key capability bitmask (hex words, most significant first) has [code]. */
    private fun hasKey(caps: String, code: Int): Boolean {
        val words = caps.trim().split(' ').reversed()
        val bits = if (words.any { it.length > 8 }) 64 else if (Process.is64Bit()) 64 else 32
        val w = words.getOrNull(code / bits)?.toULongOrNull(16) ?: return false
        return (w shr (code % bits)) and 1uL == 1uL
    }

    @Synchronized
    override fun stop() {
        generation++
        devs.forEach { runCatching { it.stream.close() } } // closing ends the grab
        devs.clear()
        listener?.let { runCatching { it.asBinder().unlinkToDeath(death, 0) } }
        listener = null
    }

    @Synchronized
    override fun start(l: IWatchKeys): String {
        stop()
        listener = l
        runCatching { l.asBinder().linkToDeath(death, 0) }.onFailure { listener = null; return "PlusKey went away" }
        if (!canInject()) return "Can't hand presses back on this watch, so no buttons are held."
        val gen = generation
        val layouts = keyLayouts()
        val lines = mutableListOf<String>()
        val evSize = if (Process.is64Bit()) 24 else 16
        val typeOff = evSize - 8

        val infos = deviceInfo()
        if (infos.isEmpty()) lines += "No input devices found (getevent -p and /dev/input both empty)"
        val noOpen = mutableListOf<String>()
        infos.forEach { info ->
            val label = "${info.path.substringAfterLast('/')} ${info.name}"
            if (info.keys.isEmpty()) { lines += "$label: no buttons"; return@forEach }
            // Only hold pure button devices: never the touchscreen or the crown's turning (rel/abs axes).
            val pure = !info.axes
            val keymap = layouts[info.path] ?: layouts["*"] ?: emptyMap()
            val wanted = info.keys.any { c -> c in takenScans || (keymap[c] ?: 0).let { it != 0 && it in takenCodes } }
            val stream = runCatching { FileInputStream(info.path) }.getOrElse { e ->
                lines += "$label: can't open (${e.message}), watching with getevent"
                noOpen += info.path
                return@forEach
            }
            // Never hold a device whose keys we can't hand back (no key layout).
            val held = pure && wanted && keymap.isNotEmpty() && grab(stream.fd)
            val d = Dev(info.path, info.name, stream, held, keymap)
            devs += d
            lines += "$label (keys ${info.keys.take(6).joinToString()}): " + when {
                held -> "HELD"
                !wanted -> "not needed"
                !pure -> "watching only (shares the crown or screen)"
                keymap.isEmpty() -> "watching only (no key layout)"
                else -> "watching only (couldn't hold it)"
            }
            thread(name = "keys-${info.path.substringAfterLast('/')}", isDaemon = true) { read(d, gen, evSize, typeOff) }
        }
        if (noOpen.isNotEmpty()) getevent(noOpen, gen, layouts)
        log("buttons:\n" + lines.joinToString("\n"))
        return lines.joinToString("\n")
    }

    private class Info(val path: String, val name: String, val keys: List<Int>, val axes: Boolean)

    /** Every input device with its buttons, from getevent (works even where sysfs is closed to the shell). */
    private fun deviceInfo(): List<Info> {
        val out = mutableListOf<Info>()
        val text = runCatching { exec("getevent -p") }.getOrDefault("")
        var path: String? = null; var name = ""; val keys = mutableListOf<Int>(); var axes = false; var section = ""
        fun flush() { path?.let { out += Info(it, name, keys.toList(), axes) }; path = null; name = ""; keys.clear(); axes = false; section = "" }
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("add device") -> { flush(); path = line.substringAfter(": ").trim() }
                line.startsWith("name:") -> name = line.substringAfter("name:").trim().trim('"')
                line.startsWith("KEY (0001):") -> { section = "KEY"; keys += hexes(line.substringAfter("):")) }
                line.startsWith("REL (0002):") || line.startsWith("ABS (0003):") -> { section = "AXES"; axes = true }
                Regex("^[A-Z]+ \\(").containsMatchIn(line) -> section = line.substringBefore(' ')
                section == "KEY" -> keys += hexes(line)
            }
        }
        flush()
        if (out.isNotEmpty()) return out.sortedBy { it.path }
        // Fallback: sysfs.
        File("/dev/input").listFiles { f -> f.name.startsWith("event") }?.sortedBy { it.name }?.forEach { f ->
            val sys = File("/sys/class/input/${f.name}/device")
            val caps = sys.resolve("capabilities/key").readOrNull() ?: ""
            val k = (0 until 0x2ff).filter { hasKey(caps, it) }
            val ax = listOf("rel", "abs").any { (sys.resolve("capabilities/$it").readOrNull() ?: "0").replace(" ", "").trimStart('0').isNotEmpty() }
            out += Info(f.path, sys.resolve("name").readOrNull() ?: f.name, k, ax)
        }
        return out
    }

    private fun hexes(s: String) = s.trim().split(Regex("\\s+")).mapNotNull { it.trimEnd('*').toIntOrNull(16) }

    /** Watches devices we can't open ourselves through getevent (can't hold them, but presses are seen). */
    private fun getevent(paths: List<String>, gen: Int, layouts: Map<String, Map<Int, Int>>) {
        val p = runCatching { ProcessBuilder(listOf("getevent", "-q") + paths).redirectErrorStream(true).start() }.getOrNull() ?: return
        val re = Regex("""^(/dev/input/event\d+): ([0-9a-f]{4}) ([0-9a-f]{4}) ([0-9a-f]{8})""")
        thread(name = "getevent", isDaemon = true) {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    if (gen != generation) { p.destroy(); return@forEachLine }
                    val m = re.find(line.trim()) ?: return@forEachLine
                    val (dev, t, c, v) = m.destructured
                    val code = c.toInt(16); val value = v.toLong(16).toInt()
                    if (t.toInt(16) != 1 || value == 2 || code in 0x140..0x14f) return@forEachLine
                    val km = layouts[dev] ?: layouts["*"] ?: emptyMap()
                    onKey(Dev(dev, dev, FileInputStream(FileDescriptor()), false, km), code, value == 1)
                }
            }
        }
    }

    @Volatile private var learnedSize = 0

    /** Event record size: 24 bytes for 64-bit readers, 16 for 32-bit; worked out from what the kernel actually sends. */
    private fun sizeFor(buf: ByteArray, n: Int, guess: Int): Int {
        learnedSize.takeIf { it != 0 && n % it == 0 }?.let { return it }
        for (sz in listOf(guess, 24, 16).distinct()) {
            if (n % sz != 0) continue
            var ok = true
            var o = 0
            while (o < n) {
                if (u16(buf, o + sz - 8) > 0x1f) { ok = false; break }
                o += sz
            }
            // A batch ends with EV_SYN / SYN_REPORT (all zero).
            val last = n - sz
            if (ok && u16(buf, last + sz - 8) == 0 && u16(buf, last + sz - 6) == 0) { learnedSize = sz; return sz }
        }
        return guess
    }

    private fun read(d: Dev, gen: Int, evSize: Int, @Suppress("UNUSED_PARAMETER") typeOff: Int) {
        val buf = ByteArray(1536) // a multiple of both record sizes
        var reads = 0
        try {
            while (gen == generation) {
                val n = d.stream.read(buf)
                if (n <= 0) { log("${d.name}: read ended ($n)", toApp = false); break }
                val sz = sizeFor(buf, n, evSize)
                if (reads++ < 6) log("${d.name}: got $n bytes, reading them as $sz-byte events", toApp = reads <= 3)
                val off = sz - 8
                var o = 0
                while (o + sz <= n) {
                    val type = u16(buf, o + off)
                    val code = u16(buf, o + off + 2)
                    val value = i32(buf, o + off + 4)
                    o += sz
                    // EV_KEY, real presses only (no auto-repeat, no touch tool bits)
                    if (type != 1 || value == 2 || code in 0x140..0x14f) continue
                    try { onKey(d, code, value == 1) } catch (e: Exception) { log("handling a press failed: $e") }
                }
            }
        } catch (e: Exception) {
            if (gen == generation) log("${d.name}: reading stopped: $e")
        }
        if (gen == generation && d.held) failsafe("stopped reading ${d.name}")
    }

    private fun onKey(d: Dev, scan: Int, down: Boolean) {
        val keyCode = d.keymap[scan] ?: 0
        log("read ${d.name} scan $scan key $keyCode ${if (down) "down" else "up"}${if (d.held) " (held)" else ""}", toApp = false)
        val taken = takeAll || scan in takenScans || (keyCode != 0 && keyCode in takenCodes)
        val l = listener
        if (d.held && (!taken || l == null)) {
            // Not ours: straight back to the system, no round trip.
            if (keyCode != 0) inject(keyCode, scan, down)
            return
        }
        if (!taken || l == null) return
        if (d.held) {
            // Watchdog: PlusKey must confirm it got this press, or the press goes straight back and the hold ends.
            val sent = SystemClock.uptimeMillis()
            watchdog.postDelayed({
                if (lastAck < sent && devs.any { it.held }) {
                    if (keyCode != 0) { inject(keyCode, scan, true); inject(keyCode, scan, false) }
                    failsafe("PlusKey didn't answer a press")
                }
            }, 1500)
        }
        try { l.onKey(scan, keyCode, down, d.held) } catch (_: Exception) {
            // PlusKey can't be reached: give the press back and let go of everything.
            if (d.held && keyCode != 0) inject(keyCode, scan, down)
            thread { stop() }
        }
    }

    override fun inject(keyCode: Int, scan: Int, down: Boolean) {
        val now = SystemClock.uptimeMillis()
        val downTime = synchronized(downTimes) {
            if (down) { downTimes[keyCode] = now; now } else downTimes.remove(keyCode) ?: now
        }
        val ev = KeyEvent(downTime, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, scan, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD)
        val ok = runCatching {
            val im = runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
            }.getOrNull() ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
            im!!.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
                .invoke(im, ev, 0) as Boolean
        }.getOrDefault(false)
        if (!ok) {
            if (!down) runCatching { ProcessBuilder("input", "keyevent", keyCode.toString()).start() }
            failsafe("couldn't hand a press back to the watch (key $keyCode)")
        }
    }

    /** Whether pressing keys for the system works here (checked before holding anything). */
    private fun canInject(): Boolean = runCatching {
        val im = runCatching {
            Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
        }.getOrNull() ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
        im!!.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
        true
    }.getOrDefault(false)

    /** EVIOCGRAB: the system stops getting events from this device while we hold it open. */
    private fun grab(fd: FileDescriptor): Boolean = runCatching {
        val eviocgrab = 0x40044590
        val os = Class.forName("libcore.io.Libcore").getField("os").get(null)!!
        val m = os.javaClass.methods.first { it.name == "ioctlInt" }
        // Any non-null argument means "grab"; closing the file lets go.
        if (m.parameterTypes.size == 2) m.invoke(os, fd, eviocgrab)
        else m.invoke(os, fd, eviocgrab, Class.forName("android.system.Int32Ref").getConstructor(Int::class.javaPrimitiveType).newInstance(1))
        true
    }.getOrDefault(false)

    /** Scan code → Android key code for each device, from the key layout files the system uses. */
    private fun keyLayouts(): Map<String, Map<Int, Int>> {
        val out = HashMap<String, Map<Int, Int>>()
        val dump = runCatching { exec("dumpsys input") }.getOrDefault("")
        var path: String? = null
        dump.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("Path: /dev/input/") -> path = line.removePrefix("Path: ").trim()
                line.startsWith("KeyLayoutFile:") -> {
                    val file = line.removePrefix("KeyLayoutFile:").trim()
                    path?.let { p -> if (file.startsWith("/")) out[p] = parseKl(file) }
                }
            }
        }
        out["*"] = parseKl("/system/usr/keylayout/Generic.kl")
        return out
    }

    private fun parseKl(file: String): Map<Int, Int> {
        val m = HashMap<Int, Int>()
        runCatching {
            File(file).forEachLine { raw ->
                val p = raw.substringBefore('#').trim().split(Regex("\\s+"))
                if (p.size >= 3 && p[0] == "key" && p[1] != "usage") {
                    val scan = p[1].toIntOrNull() ?: return@forEachLine
                    val code = KeyEvent.keyCodeFromString("KEYCODE_" + p[2])
                    if (code != KeyEvent.KEYCODE_UNKNOWN) m[scan] = code
                }
            }
        }
        return m
    }

    private fun File.readOrNull() = runCatching { readText().trim() }.getOrNull()
    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun i32(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)
}
