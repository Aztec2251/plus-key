package com.pluskey.toggles

import com.pluskey.shell.Sh

/**
 * Find a setting: compares snapshots of the phone's settings store (`settings list global|system|secure`)
 * taken while the user flips something in the Settings app, to find which key it is. Pure, so it's unit tested.
 */
object SettingsDiff {
    val NAMESPACES = listOf("global", "system", "secure")
    /** Every place read: the settings store, system properties and device config flags. */
    val SOURCES = NAMESPACES + listOf("prop", "config", "overlay", "package")
    /** Printed after a source's output, so a read that got cut off can be told apart from a complete one. */
    const val END = "@@pk_end"

    /**
     * Keys PlusKey changes by itself as apps switch (refresh rate per app, Gaming mode, 60 Hz for videos)
     * and the keys the phone's adaptive refresh rate (ADFR) updates when the rate changes.
     * Leaving PlusKey for the Settings app and coming back moves them exactly like a real setting would.
     */
    fun owned(k: Key): Boolean {
        val n = k.key.lowercase()
        return k.ns in NAMESPACES && ("refresh_rate" in n || "adfr" in n)
    }

    fun label(ns: String) = when (ns) {
        "global" -> "Settings (global)"
        "system" -> "Settings (system)"
        "secure" -> "Settings (secure)"
        "prop" -> "System property"
        "config" -> "Device config"
        "overlay" -> "Overlay (look and feel)"
        "package" -> "App on/off"
        else -> ns
    }

    /** The command that reads one source, ending with [END]. */
    fun sourceCommand(ns: String) = when (ns) {
        "prop" -> "getprop"
        "config" -> "device_config list"
        // Look-and-feel switches (navigation style, icon shapes, some OEM features) turn overlays on and off.
        "overlay" -> "cmd overlay list"
        // Some switches turn a whole app or service on and off: list the disabled ones.
        "package" -> "pm list packages -d"
        else -> "settings list $ns"
    } + "; echo $END"

    /** One source's output, or null if it didn't finish (no [END] line). */
    fun parseSource(ns: String, out: String): Map<Key, String>? {
        val end = out.lastIndexOf(END)
        if (end < 0) return null
        val body = out.substring(0, end)
        val m = when (ns) {
            "prop" -> parseProps(body)
            "overlay" -> parseOverlays(body)
            "package" -> parseDisabled(body)
            else -> parseList(body)
        }
        return m.mapKeys { Key(ns, it.key) }
    }

    private val propLine = Regex("""^\[([^\]]+)]: \[(.*)]$""")

    /** `getprop` output: "[key]: [value]". Read-only (ro.*) properties never change, so they're skipped. */
    fun parseProps(out: String): Map<String, String> {
        val res = LinkedHashMap<String, String>()
        for (raw in out.split('\n')) {
            val m = propLine.find(raw.trimEnd('\r')) ?: continue
            val k = m.groupValues[1]
            if (!k.startsWith("ro.")) res[k] = m.groupValues[2]
        }
        return res
    }

    private val overlayLine = Regex("""^\s*\[([ x])]\s+(\S+)\s*$""")

    /** `cmd overlay list`: "[x] com.foo.overlay" is on, "[ ] …" is off (other lines, like package headers, are skipped). */
    fun parseOverlays(out: String): Map<String, String> {
        val res = LinkedHashMap<String, String>()
        for (raw in out.split('\n')) {
            val m = overlayLine.find(raw.trimEnd('\r')) ?: continue
            res[m.groupValues[2]] = if (m.groupValues[1] == "x") "on" else "off"
        }
        return res
    }

    /** `pm list packages -d`: each disabled app is "disabled"; an app that's on simply isn't listed (null). */
    fun parseDisabled(out: String): Map<String, String> = out.split('\n').map { it.trim() }
        .filter { it.startsWith("package:") }.associate { it.removePrefix("package:").trim() to "disabled" }

    /**
     * Values that are just the time (a clock some service writes whenever something happens): every one is a
     * number within two years of now, in milliseconds or seconds. They follow any change, so they're never the answer.
     */
    fun looksLikeClock(values: Collection<String?>, now: Long = System.currentTimeMillis()): Boolean {
        val nums = values.filterNotNull().map { it.trim().toLongOrNull() ?: return false }
        if (nums.isEmpty()) return false
        val span = 2L * 365 * 24 * 3600 * 1000
        return nums.all { n -> kotlin.math.abs(n - now) < span || kotlin.math.abs(n * 1000 - now) < span }
    }

    /** Only compare sources every snapshot managed to read, so one failed read can't look like a change. */
    fun common(vararg snaps: Map<Key, String>): Set<String> =
        snaps.map { s -> s.keys.map { it.ns }.toSet() }.reduceOrNull { a, b -> a intersect b }.orEmpty()

    data class Key(val ns: String, val key: String) {
        override fun toString() = "$ns · $key"
    }

    /** One `settings list` output: "key=value" per line. Values may be empty or contain '='; a line without
     *  "key=" continues the previous value (a value with a line break in it). */
    fun parseList(out: String): Map<String, String> {
        val res = LinkedHashMap<String, String>()
        var last: String? = null
        for (raw in out.split('\n')) {
            val line = raw.trimEnd('\r')
            val eq = line.indexOf('=')
            val k = if (eq > 0) line.substring(0, eq) else null
            if (k != null && k.none { it.isWhitespace() }) {
                res[k] = line.substring(eq + 1)
                last = k
            } else if (last != null && line.isNotEmpty()) {
                res[last] = res[last] + "\n" + line
            }
        }
        return res
    }

    /** Keys that changed between snapshots taken while nobody touched anything (clocks, counters…). */
    fun noise(snaps: List<Map<Key, String>>): Set<Key> {
        if (snaps.size < 2) return emptySet()
        val ok = common(*snaps.toTypedArray())
        val keys = snaps.flatMap { it.keys }.filter { it.ns in ok }.toSet()
        return keys.filter { k -> snaps.map { it[k] }.distinct().size > 1 }.toSet()
    }

    data class Candidate(val key: Key, val before: String?, val after: String?)

    /** How sure a match is, best first. */
    enum class Match {
        /** Changed with the user and went back exactly. */
        EXACT,
        /** The same, but it also moved while PlusKey was learning what changes by itself. */
        EXACT_NOISY,
        /** Changed both times, but didn't land exactly where it started. */
        CLOSE,
        /** Changed the first time and stayed changed. */
        ONE_WAY,
        NONE,
    }

    /** The keys that followed the user, from the best kind of match there is. */
    data class Found(val list: List<Candidate>, val match: Match) {
        val exact get() = match == Match.EXACT
    }

    /** Keys that really changed from [a] to [b]: not ones that change by themselves, PlusKey's own, or clocks. */
    fun changedKeys(a: Map<Key, String>, b: Map<Key, String>, noise: Set<Key>): List<Key> {
        val ok = common(a, b)
        return (a.keys + b.keys).filter {
            it.ns in ok && it !in noise && !owned(it) && a[it] != b[it] && !looksLikeClock(listOf(a[it], b[it]))
        }
    }

    /**
     * Properties Android keeps for itself: the system and the phone maker set these to report what's going on, and a
     * shell isn't allowed to change them, so a toggle made from one would do nothing. Judged by name only: PlusKey
     * never writes anything to find out.
     */
    private val reservedProps = listOf("ro.", "sys.", "init.", "vendor.", "dev.", "ctl.", "service.", "bootreceiver.",
        "net.", "gsm.", "wifi.", "hwservicemanager.", "selinux.", "apexd.", "odsign.", "oplus.", "boot.")

    fun readOnly(k: Key): Boolean = k.ns == "prop" && reservedProps.any { k.key.startsWith(it) }

    fun candidates(base: Map<Key, String>, changed: Map<Key, String>, back: Map<Key, String>, noise: Set<Key>): Found {
        val ok = common(base, changed, back)
        val all = (base.keys + changed.keys + back.keys).filter { it.ns in ok && !owned(it) && !readOnly(it) }
            .filterNot { looksLikeClock(listOf(base[it], changed[it], back[it])) }
        val moved = all.filter { changed[it] != base[it] }
        val quiet = moved.filter { it !in noise }
        val tiers = listOf(
            Match.EXACT to quiet.filter { back[it] == base[it] },
            Match.EXACT_NOISY to moved.filter { it in noise && back[it] == base[it] },
            Match.CLOSE to quiet.filter { back[it] != changed[it] },
            Match.ONE_WAY to quiet,
        )
        val (match, pick) = tiers.firstOrNull { it.second.isNotEmpty() } ?: (Match.NONE to emptyList())
        return Found(pick.sortedWith(compareBy({ it.ns }, { it.key })).map { Candidate(it, base[it], changed[it]) }, match)
    }

    /** Values in the order first seen, each once. null = the key didn't exist. */
    fun distinctValues(seen: List<String?>): List<String?> = seen.distinct()

    // ---------- making toggles ----------

    /** Device config keys are "namespace/flag". */
    private fun split(key: String) = key.substringBefore('/') to key.substringAfter('/', "")

    /** Sets a value; [value] is already shell-ready (quoted, or "$v"). */
    private fun setWith(ns: String, key: String, value: String) = when (ns) {
        "prop" -> "setprop ${Sh.q(key)} $value"
        "overlay" -> "case $value in on) cmd overlay enable ${Sh.q(key)};; *) cmd overlay disable ${Sh.q(key)};; esac"
        "package" -> "case $value in disabled) pm disable-user --user 0 ${Sh.q(key)};; *) pm enable ${Sh.q(key)};; esac"
        "config" -> split(key).let { (n, f) -> "device_config put ${Sh.q(n)} ${Sh.q(f)} $value" }
        else -> "settings put $ns ${Sh.q(key)} $value"
    }

    private fun deleteCommand(ns: String, key: String) = when (ns) {
        "prop" -> "setprop ${Sh.q(key)} ''"
        "overlay" -> "cmd overlay disable ${Sh.q(key)}"
        "package" -> "pm enable ${Sh.q(key)}"
        "config" -> split(key).let { (n, f) -> "device_config delete ${Sh.q(n)} ${Sh.q(f)}" }
        else -> "settings delete $ns ${Sh.q(key)}"
    }

    /** null means "not set": the key is deleted. Everything is shell-quoted. */
    fun putCommand(ns: String, key: String, value: String?) = if (value == null) deleteCommand(ns, key) else setWith(ns, key, Sh.q(value))

    fun getCommand(ns: String, key: String) = when (ns) {
        "prop" -> "getprop ${Sh.q(key)}"
        "overlay" -> "cmd overlay list | sed 's/^ *//' | grep -qxF -- ${Sh.q("[x] $key")} && echo on || echo off"
        "package" -> "pm list packages -d | grep -qxF -- ${Sh.q("package:$key")} && echo disabled || echo null"
        "config" -> split(key).let { (n, f) -> "device_config get ${Sh.q(n)} ${Sh.q(f)}" }
        else -> "settings get $ns ${Sh.q(key)}"
    }

    /** How "null" shows up when a key isn't set. */
    fun shown(v: String?) = v ?: "null"

    data class SwitchCmds(val on: String, val off: String, val status: String, val onMatch: String)

    /**
     * A switch between two values. The toggle counts as on when the status output contains onMatch, so a plain
     * `settings get` only works if the on value can't be found inside the off value ("1" vs "0" is fine, "0" vs
     * "10" isn't); otherwise the status command compares exactly and prints a marker.
     */
    fun switchCommands(ns: String, key: String, on: String?, off: String?): SwitchCmds {
        val onS = shown(on)
        val offS = shown(off)
        val plain = onS.isNotEmpty() && !offS.contains(onS, ignoreCase = true)
        val status = if (plain) getCommand(ns, key)
            else "[ \"\$(${getCommand(ns, key)})\" = ${Sh.q(onS)} ] && echo PK_ON || echo PK_OFF"
        return SwitchCmds(putCommand(ns, key, on), putCommand(ns, key, off), status, if (plain) onS else "PK_ON")
    }

    /** An option stepper: the command uses {qvalue} (the value, shell-quoted); "null" deletes the key. */
    fun cyclerCommands(ns: String, key: String, values: List<String?>): Pair<String, String> {
        val set = if (null in values) "v={qvalue}; if [ \"\$v\" = null ]; then ${deleteCommand(ns, key)}; " +
            "else ${setWith(ns, key, "\"\$v\"")}; fi"
            else setWith(ns, key, "{qvalue}")
        return set to getCommand(ns, key)
    }

    /** "screen_off_timeout" → "Screen off timeout". */
    fun niceName(key: String) = key.substringAfterLast('/').replace(Regex("[_.\\-]+"), " ").trim().lowercase().replaceFirstChar { it.uppercase() }
}
