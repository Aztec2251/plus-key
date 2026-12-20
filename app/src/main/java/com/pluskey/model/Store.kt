package com.pluskey.model

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File

object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private lateinit var file: File
    private val state = MutableStateFlow(Config())
    val config: StateFlow<Config> get() = state
    val current: Config get() = state.value

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "config.json")
        state.value = runCatching { json.decodeFromString<Config>(file.readText()) }.getOrDefault(Config())
        // Repair: an older Re-detect made a second "Plus Key" on whatever button was pressed (with the Plus Key's
        // presets), and left it behind when the Plus Key was moved back, so that button stayed taken.
        val c = state.value
        val strays = c.keys.filter { it.label == "Plus Key" && it.id != c.plusKeyId }.map { it.id }.toSet()
        if (strays.isNotEmpty()) update { it.copy(keys = it.keys.filterNot { k -> k.id in strays },
            bindings = it.bindings.filterNot { b -> b.keyId in strays }) }
        pruneEmptyKeys(null)
    }

    /** Drops buttons (other than the Plus Key and [keep]) with nothing mapped and press patterns off: a new button is kept once you set it up. */
    fun pruneEmptyKeys(keep: String?) {
        val c = current
        val empty = c.keys.filter { k -> k.id != c.plusKeyId && k.id != keep && !k.patterns && c.bindings.none { it.keyId == k.id } }.map { it.id }.toSet()
        if (empty.isNotEmpty()) update { it.copy(keys = it.keys.filterNot { k -> k.id in empty }) }
    }

    /**
     * Points an existing key at a different physical button, keeping all its settings. Any other key already
     * on that button is dropped (with its rules), so one button never belongs to two keys.
     */
    fun moveKey(keyId: String, scan: Int, keyCode: Int) = update { c ->
        val other = c.keys.firstOrNull { it.scanCode == scan && it.id != keyId }
        c.copy(
            keys = c.keys.filterNot { it.id == other?.id }.map { if (it.id == keyId) it.copy(scanCode = scan, keyCode = keyCode) else it },
            bindings = c.bindings.filterNot { it.keyId == other?.id },
        )
    }

    @Synchronized
    fun update(block: (Config) -> Config) {
        val next = block(state.value)
        state.value = next
        val tmp = File(file.parentFile, "config.json.tmp")
        tmp.writeText(json.encodeToString(Config.serializer(), next))
        tmp.renameTo(file)
    }

    /** Everything (toggles, flows, keys, settings) as JSON, for backups. */
    fun export(): String = Json { encodeDefaults = true; prettyPrint = true }.encodeToString(Config.serializer(), current)

    /** Replaces everything with a backup; false if the text isn't a PlusKey backup. */
    fun import(text: String): Boolean {
        val c = runCatching { json.decodeFromString(Config.serializer(), text) }.getOrNull() ?: return false
        update { c }
        return true
    }

    /** Sets (or clears, with NONE) the "everywhere" binding for a key + gesture. */
    fun setGlobal(keyId: String, gesture: Gesture, action: Action) = update { c ->
        val old = c.bindings.firstOrNull { it.keyId == keyId && it.gesture == gesture && it.appPkg == null && it.state == null }
        val rest = c.bindings.filterNot { it.keyId == keyId && it.gesture == gesture && it.appPkg == null && it.state == null }
        c.copy(bindings = if (action.type == ActionType.NONE) rest
            else rest + (old?.copy(action = action) ?: Binding(keyId = keyId, gesture = gesture, action = action)))
    }

    fun setVibe(bindingId: String, vibe: com.pluskey.model.Vibe?) = update { c ->
        c.copy(bindings = c.bindings.map { if (it.id == bindingId) it.copy(vibe = vibe) else it })
    }

    /** Registers a recorded key, or refreshes it if that scan code is already known. */
    fun upsertKey(label: String, scan: Int, keyCode: Int): KeyConfig {
        var result: KeyConfig? = null
        update { c ->
            val existing = c.keyByScan(scan)
            if (existing != null) {
                result = existing.copy(keyCode = if (keyCode != 0) keyCode else existing.keyCode)
                c.copy(keys = c.keys.map { if (it.id == existing.id) result!! else it })
            } else {
                result = KeyConfig(label = label, scanCode = scan, keyCode = keyCode)
                c.copy(keys = c.keys + result!!)
            }
        }
        return result!!
    }
}
