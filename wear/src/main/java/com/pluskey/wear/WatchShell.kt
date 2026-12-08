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

    override fun setTaken(scans: IntArray, keyCodes: IntArray, all: Boolean) {
        val changed = !scans.contentEquals(takenScans) || !keyCodes.contentEquals(takenCodes) || all != takeAll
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
        val gen = generation
        val layouts = keyLayouts()
        val lines = mutableListOf<String>()
        val evSize = if (Process.is64Bit()) 24 else 16
        val typeOff = evSize - 8

        File("/dev/input").listFiles { f -> f.name.startsWith("event") }
            ?.sortedBy { it.name.removePrefix("event").toIntOrNull() ?: 0 }
            ?.forEach { f ->
                val sys = File("/sys/class/input/${f.name}/device")
                val name = sys.resolve("name").readOrNull() ?: f.name
                val keys = sys.resolve("capabilities/key").readOrNull() ?: "0"
                val rel = sys.resolve("capabilities/rel").readOrNull() ?: "0"
                val abs = sys.resolve("capabilities/abs").readOrNull() ?: "0"
                if (keys.replace(" ", "").trimStart('0').isEmpty()) return@forEach
                // Only grab pure button devices: never the touchscreen or the crown's turning (rel/abs axes).
                val pure = rel.replace(" ", "").trimStart('0').isEmpty() && abs.replace(" ", "").trimStart('0').isEmpty()
                val stream = runCatching { FileInputStream(f) }.getOrElse {
                    lines += "$name: can't open"; return@forEach
                }
                val keymap = layouts[f.path] ?: layouts["*"] ?: emptyMap()
                val wanted = takeAll || (0 until 0x2ff).any { c ->
                    hasKey(keys, c) && (c in takenScans || (keymap[c] ?: 0).let { it != 0 && it in takenCodes })
                }
                // Never hold a device whose keys we can't hand back (no key layout).
                val held = pure && wanted && keymap.isNotEmpty() && grab(stream.fd)
                val d = Dev(f.path, name, stream, held, keymap)
                devs += d
                lines += "$name: " + when {
                    held -> "held"
                    !pure -> "watching only (shares the crown or screen)"
                    !wanted -> "not needed"
                    else -> "watching only (couldn't hold)"
                }
                thread(name = "keys-${f.name}", isDaemon = true) { read(d, gen, evSize, typeOff) }
            } ?: lines.add("Can't list /dev/input")
        return lines.joinToString("\n")
    }

    private fun read(d: Dev, gen: Int, evSize: Int, typeOff: Int) {
        val buf = ByteArray(evSize * 32)
        try {
            while (gen == generation) {
                val n = d.stream.read(buf)
                if (n <= 0) break
                var o = 0
                while (o + evSize <= n) {
                    val type = u16(buf, o + typeOff)
                    val code = u16(buf, o + typeOff + 2)
                    val value = i32(buf, o + typeOff + 4)
                    o += evSize
                    // EV_KEY, real presses only (no auto-repeat, no touch tool bits)
                    if (type != 1 || value == 2 || code in 0x140..0x14f) continue
                    onKey(d, code, value == 1)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun onKey(d: Dev, scan: Int, down: Boolean) {
        val keyCode = d.keymap[scan] ?: 0
        val taken = takeAll || scan in takenScans || (keyCode != 0 && keyCode in takenCodes)
        val l = listener
        if (d.held && (!taken || l == null)) {
            // Not ours: straight back to the system, no round trip.
            if (keyCode != 0) inject(keyCode, scan, down)
            return
        }
        if (!taken || l == null) return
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
        if (!ok && !down) runCatching { ProcessBuilder("input", "keyevent", keyCode.toString()).start() }
    }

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
