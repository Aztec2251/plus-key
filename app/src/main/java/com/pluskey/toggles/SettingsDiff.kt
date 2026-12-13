package com.pluskey.toggles

import com.pluskey.shell.Sh

/**
 * Find a setting: compares snapshots of the phone's settings store (`settings list global|system|secure`)
 * taken while the user flips something in the Settings app, to find which key it is. Pure, so it's unit tested.
 */
object SettingsDiff {
    val NAMESPACES = listOf("global", "system", "secure")
    private const val MARK = "@@pk_ns="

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

    /** One shell command that lists all three namespaces, each after a marker line. */
    fun snapshotCommand() = NAMESPACES.joinToString("; ") { "echo '$MARK$it'; settings list $it" }

    /** Reads [snapshotCommand]'s output. */
    fun parseSnapshot(out: String): Map<Key, String> {
        val res = LinkedHashMap<Key, String>()
        var ns: String? = null
        val chunk = StringBuilder()
        fun flush() {
            val n = ns ?: return
            parseList(chunk.toString()).forEach { (k, v) -> res[Key(n, k)] = v }
        }
        for (line in out.split('\n')) {
            val t = line.trim()
            if (t.startsWith(MARK) && t.removePrefix(MARK) in NAMESPACES) {
                flush(); chunk.clear(); ns = t.removePrefix(MARK)
            } else chunk.append(line).append('\n')
        }
        flush()
        return res
    }

    /** Keys that changed between snapshots taken while nobody touched anything (clocks, counters…). */
    fun noise(snaps: List<Map<Key, String>>): Set<Key> {
        if (snaps.size < 2) return emptySet()
        val keys = snaps.flatMap { it.keys }.toSet()
        return keys.filter { k -> snaps.map { it[k] }.distinct().size > 1 }.toSet()
    }

    data class Candidate(val key: Key, val before: String?, val after: String?)

    /**
     * The keys that followed the user: changed when they changed the setting, and went back when they changed
     * it back. If none went back exactly (some settings land on a slightly different value), falls back to
     * keys that changed both times; [exact] says which it was.
     */
    data class Found(val list: List<Candidate>, val exact: Boolean)

    fun candidates(base: Map<Key, String>, changed: Map<Key, String>, back: Map<Key, String>, noise: Set<Key>): Found {
        val keys = (base.keys + changed.keys + back.keys).filter { it !in noise }
        val moved = keys.filter { changed[it] != base[it] }
        val strict = moved.filter { back[it] == base[it] }
        val pick = strict.ifEmpty { moved.filter { back[it] != changed[it] } }
        return Found(pick.sortedWith(compareBy({ it.ns }, { it.key })).map { Candidate(it, base[it], changed[it]) }, strict.isNotEmpty())
    }

    /** Values in the order first seen, each once. null = the key didn't exist. */
    fun distinctValues(seen: List<String?>): List<String?> = seen.distinct()

    // ---------- making toggles ----------

    /** null means "not set": the key is deleted. Everything is shell-quoted. */
    fun putCommand(ns: String, key: String, value: String?) =
        if (value == null) "settings delete $ns ${Sh.q(key)}" else "settings put $ns ${Sh.q(key)} ${Sh.q(value)}"

    fun getCommand(ns: String, key: String) = "settings get $ns ${Sh.q(key)}"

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
        val set = if (null in values) "v={qvalue}; if [ \"\$v\" = null ]; then settings delete $ns ${Sh.q(key)}; " +
            "else settings put $ns ${Sh.q(key)} \"\$v\"; fi"
            else "settings put $ns ${Sh.q(key)} {qvalue}"
        return set to getCommand(ns, key)
    }

    /** "screen_off_timeout" → "Screen off timeout". */
    fun niceName(key: String) = key.replace(Regex("[_.\\-]+"), " ").trim().lowercase().replaceFirstChar { it.uppercase() }
}
