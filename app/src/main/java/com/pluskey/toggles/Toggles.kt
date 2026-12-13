package com.pluskey.toggles

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.service.quicksettings.TileService
import com.pluskey.R
import com.pluskey.model.Store
import com.pluskey.model.TileIcon
import com.pluskey.model.Toggle
import com.pluskey.shell.ShizukuBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

object Toggles {
    data class Result(val ok: Boolean, val output: String)

    const val TILE_SLOTS = 8

    private lateinit var prefs: SharedPreferences
    private lateinit var app: Context
    private val _on = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _output = MutableStateFlow<Map<String, Result>>(emptyMap())
    private val _value = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Current option of cycle toggles. */
    val value: StateFlow<Map<String, String>> get() = _value
    val on: StateFlow<Map<String, Boolean>> get() = _on
    /** Last command result per toggle, shown under it so a broken command is obvious. */
    val output: StateFlow<Map<String, Result>> get() = _output

    fun init(ctx: Context) {
        app = ctx.applicationContext
        prefs = ctx.getSharedPreferences("toggle_state", Context.MODE_PRIVATE)
        @Suppress("UNCHECKED_CAST")
        _on.value = prefs.all.filterValues { it is Boolean } as Map<String, Boolean>
        _value.value = prefs.all.filter { it.key.startsWith("v_") && it.value is String }
            .map { it.key.removePrefix("v_") to it.value as String }.toMap()
    }

    fun isOn(t: Toggle) = _on.value[t.id] == true

    // ---------- live updates ----------

    // The key may be shell-quoted ('key'), as toggles made by Find a setting are.
    private val settingRe = Regex("""^\s*settings\s+get\s+(system|secure|global)\s+'?([^\s']+)'?\s*$""")
    private val observers = mutableListOf<android.database.ContentObserver>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Toggles whose status command is a plain "settings get …" are watched directly, so the
     * list, tile and status-bar icon change the moment the setting does (from a flow, the alarm
     * charge feature, the system's own settings, anything). Other toggles re-check when the
     * screen turns on.
     */
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        observers.forEach { app.contentResolver.unregisterContentObserver(it) }
        observers.clear()
        for (t in Store.current.toggles) {
            val m = settingRe.find(t.statusCmd) ?: continue
            val (ns, key) = m.destructured
            val uri = com.pluskey.flow.Watchers.settingsUri(ns, key)
            val obs = object : android.database.ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    val cur = Store.current.toggles.firstOrNull { it.id == t.id } ?: return
                    val v = com.pluskey.flow.Watchers.readSetting(app, ns, key)
                    // Some settings can't be read by apps directly: ask through Shizuku instead.
                    if (v != null) applyStatus(cur, v) else com.pluskey.flow.FlowEngine.scope.launch { refresh(cur) }
                }
            }
            app.contentResolver.registerContentObserver(uri, false, obs)
            observers += obs
            // Read it right away too (no Shizuku needed for this).
            com.pluskey.flow.Watchers.readSetting(app, ns, key)?.let { applyStatus(t, it) }
        }
    }

    private fun applyStatus(t: Toggle, out: String) {
        val v = out.trim()
        if (t.isCycle) (t.values.firstOrNull { it == v } ?: t.values.firstOrNull { v.contains(it) })?.let { rememberValue(t, it) }
        else if (t.checkable) { remember(t, v.contains(t.onMatch, ignoreCase = true)); updateTile(app, t) }
    }

    /** Screen on: re-check toggles that can't be watched directly. */
    suspend fun refreshUnwatched() {
        Store.current.toggles.filter { it.statusCmd.isNotBlank() && settingRe.find(it.statusCmd) == null }.forEach { runCatching { refresh(it) } }
    }

    private fun remember(t: Toggle, value: Boolean) {
        val changed = _on.value[t.id] != value
        _on.value = _on.value + (t.id to value)
        prefs.edit().putBoolean(t.id, value).apply()
        if (changed) com.pluskey.flow.FlowEngine.emit("t_toggle", mapOf("toggle" to t.id, "state" to if (value) "on" else "off"))
    }

    private fun rememberValue(t: Toggle, v: String) {
        val changed = _value.value[t.id] != v
        _value.value = _value.value + (t.id to v)
        prefs.edit().putString("v_" + t.id, v).apply()
        if (changed || t.statusBar) StatusIcon.update(app, t)
        if (changed) updateTile(app, t)
    }

    fun valueOf(t: Toggle) = _value.value[t.id]

    fun valueLabel(t: Toggle) = valueOf(t)?.let { t.labelFor(it) } ?: "?"

    suspend fun setValue(ctx: Context, t: Toggle, v: String): Result {
        // {qvalue} is the value shell-quoted (safe for anything); {value} is pasted in as it is.
        val r = exec(t.onCmd.replace("{qvalue}", com.pluskey.shell.Sh.q(v)).replace("{value}", v))
        _output.value = _output.value + (t.id to r)
        if (r.ok) {
            if (t.statusCmd.isNotBlank()) refresh(t) else rememberValue(t, v)
        }
        updateTile(ctx, t)
        return r
    }

    /** Next option after the current one (wraps around). */
    fun nextValue(t: Toggle): String = t.values[(t.values.indexOf(valueOf(t)) + 1) % t.values.size]

    /** In-app switches, used by "@app <name> on|off|status" commands (no Shizuku needed). */
    fun flag(name: String) = prefs.getBoolean("flag_$name", false)
    fun setFlag(name: String, v: Boolean) = prefs.edit().putBoolean("flag_$name", v).apply()

    private fun appCommand(cmd: String): Result? {
        val p = cmd.trim().split(Regex("\\s+"))
        if (p.firstOrNull() != "@app" || p.size < 3) return null
        val key = "flag_" + p[1]
        return when (p[2]) {
            "on" -> { prefs.edit().putBoolean(key, true).apply(); Result(true, "on") }
            "off" -> { prefs.edit().putBoolean(key, false).apply(); Result(true, "off") }
            "status" -> Result(true, if (prefs.getBoolean(key, false)) "on" else "off")
            else -> Result(false, "Use @app ${p[1]} on|off|status")
        }
    }

    /** "@flow <name>": runs a flow (so a toggle or tile can start one). */
    private fun flowCommand(cmd: String): Result? {
        val c = cmd.trim()
        if (!c.startsWith("@flow ")) return null
        val name = c.removePrefix("@flow ").trim()
        return if (com.pluskey.flow.FlowEngine.startByName(name)) Result(true, "") else Result(false, "No flow called \"$name\"")
    }

    suspend fun exec(cmd: String): Result {
        Regex("""^\s*@app\s+gaming\s+(on|off)\s*$""").find(cmd)?.let { return GamingMode.set(it.groupValues[1] == "on") }
        Regex("""^\s*@app\s+eco\s+(on|off)\s*$""").find(cmd)?.let {
            val v = it.groupValues[1] == "on"
            if (!v) EcoMode.userOff()
            return EcoMode.set(v)
        }
        Regex("""^\s*@app\s+video60\s+(on|off)\s*$""").find(cmd)?.let { return VideoRate.set(it.groupValues[1] == "on") }
        Regex("""^\s*@app\s+feed60\s+(on|off)\s*$""").find(cmd)?.let { return VideoRate.set(it.groupValues[1] == "on", feed = true) }
        Regex("""^\s*@app\s+a11y\s+(on|off|status)\s*$""").find(cmd)?.let {
            val v = it.groupValues[1]
            return if (v == "status") Result(true, A11ySwitch.status(app)) else A11ySwitch.set(app, v == "on")
        }
        appCommand(cmd)?.let { return it }
        flowCommand(cmd)?.let { return it }
        if (!ShizukuBridge.awaitReady()) return Result(false, "Shizuku isn't connected")
        val wrapped = if (cmd.trimStart().startsWith("@")) cmd.trim() else "( $cmd\n) 2>&1; echo \"__pk_exit=$?\""
        val raw = ShizukuBridge.exec(wrapped) ?: return Result(false, "Shizuku call failed")
        val code = Regex("__pk_exit=(\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        return Result(code == 0, raw.replace(Regex("\\n?__pk_exit=\\d+\\s*$"), "").trim())
    }

    suspend fun set(ctx: Context, t: Toggle, value: Boolean): Result {
        val r = exec(if (value || t.oneShot) t.onCmd else t.offCmd)
        _output.value = _output.value + (t.id to r)
        if (r.ok) {
            if (t.checkable) refresh(t) else if (!t.oneShot) remember(t, value)
        }
        updateTile(ctx, t)
        return r
    }

    suspend fun flip(ctx: Context, t: Toggle) =
        if (t.isCycle) setValue(ctx, t, nextValue(t)) else set(ctx, t, !isOn(t))

    /** Re-reads the real state for toggles that have a status command. */
    suspend fun refresh(t: Toggle) {
        if (t.isCycle) {
            if (t.statusCmd.isBlank()) return
            val out = exec(t.statusCmd).output.trim()
            (t.values.firstOrNull { it == out } ?: t.values.firstOrNull { out.contains(it) })?.let { rememberValue(t, it) }
            return
        }
        if (!t.checkable) return
        val r = exec(t.statusCmd)
        if (r.ok || r.output.isNotEmpty()) remember(t, r.output.contains(t.onMatch, ignoreCase = true))
    }

    // ---------- Quick Settings slots ----------

    fun tileComponent(ctx: Context, slot: Int) =
        ComponentName(ctx, "com.pluskey.toggles.Tile$slot")

    private fun usedSlots() = Store.current.toggles.map { it.tileSlot }.toSet() + Store.current.flows.map { it.tileSlot }

    fun freeSlot(): Int {
        val used = usedSlots()
        return (0 until TILE_SLOTS).firstOrNull { it !in used } ?: -1
    }

    /** Only assigned slots are enabled, so unused ones don't clutter the tile picker. */
    fun syncTiles(ctx: Context) {
        val used = usedSlots()
        for (slot in 0 until TILE_SLOTS) {
            val state = if (slot in used) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ctx.packageManager.setComponentEnabledSetting(tileComponent(ctx, slot), state, PackageManager.DONT_KILL_APP)
            if (slot in used) runCatching { TileService.requestListeningState(ctx, tileComponent(ctx, slot)) }
        }
    }

    /** Slots the system has told us are in Quick Settings (set by the tile itself in onTileAdded). */
    private fun added(ctx: Context) = ctx.getSharedPreferences("tiles", Context.MODE_PRIVATE)
    fun markAdded(ctx: Context, slot: Int, on: Boolean) { added(ctx).edit().putBoolean("s$slot", on).apply() }

    /**
     * Android 13+: ask the system to drop a slot's tile into Quick Settings. The slot's service was usually switched on a
     * moment ago, and if Quick Settings hasn't caught up yet it shows the prompt but quietly drops the tile. So wait until
     * the slot is on and give Quick Settings a moment; if it says it added the tile but the tile never shows up, ask once more.
     */
    fun offerTile(ctx: Context, slot: Int, label: String, iconRes: Int) {
        if (android.os.Build.VERSION.SDK_INT < 33 || slot < 0) return
        val app = ctx.applicationContext
        val cn = tileComponent(app, slot)
        val sbm = app.getSystemService(android.app.StatusBarManager::class.java) ?: return
        val icon = android.graphics.drawable.Icon.createWithResource(app, iconRes)
        kotlinx.coroutines.MainScope().launch {
            var waited = 0
            while (waited < 3000 && app.packageManager.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                kotlinx.coroutines.delay(100); waited += 100
            }
            kotlinx.coroutines.delay(900)
            fun ask(retry: Boolean) {
                markAdded(app, slot, false)
                runCatching {
                    sbm.requestAddTileService(cn, label, icon, app.mainExecutor) { result ->
                        if (result != android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || !retry) return@requestAddTileService
                        launch {
                            kotlinx.coroutines.delay(2500)
                            if (!added(app).getBoolean("s$slot", false)) ask(false)
                        }
                    }
                }
            }
            ask(true)
        }
    }

    fun updateSlot(ctx: Context, slot: Int) {
        if (slot >= 0) runCatching { TileService.requestListeningState(ctx, tileComponent(ctx, slot)) }
    }

    fun updateTile(ctx: Context, t: Toggle) {
        if (t.tileSlot >= 0) runCatching { TileService.requestListeningState(ctx, tileComponent(ctx, t.tileSlot)) }
    }

    fun iconRes(i: TileIcon) = i.res

    /** Icon for the toggle's current state (switches can have a separate off icon). */
    fun iconFor(t: Toggle) = t.iconFor(isOn(t)).res

    /** Built-in starting points. Hotspot and charge limit use your own commands (they're device-specific). */
    val presets: List<Toggle> = listOf(
        Toggle(
            title = "Charge limit", icon = TileIcon.BATTERY, suffix = "%", statusBar = true,
            values = listOf("80", "85", "90", "95", "100"),
            onCmd = "settings put system regular_charge_protection_open_power_level {value}",
            statusCmd = "settings get system regular_charge_protection_open_power_level",
        ),
        Toggle(
            title = "Lock screen music full screen", icon = TileIcon.MUSIC,
            onCmd = "@app lockmedia on", offCmd = "@app lockmedia off",
            statusCmd = "@app lockmedia status", onMatch = "on",
        ),
        Toggle(
            title = "Idle battery saver", icon = TileIcon.LEAF,
            onCmd = "@app idlesaver on", offCmd = "@app idlesaver off",
            statusCmd = "@app idlesaver status", onMatch = "on",
        ),
        Toggle(
            title = "Hotspot", icon = TileIcon.HOTSPOT,
            onCmd = "@hotspot on", offCmd = "@hotspot off",
            statusCmd = "@hotspot status", onMatch = "on",
        ),
        Toggle(
            title = "Caffeine", icon = TileIcon.COFFEE_ON, offIcon = TileIcon.COFFEE,
            onCmd = "t=\$(settings get system screen_off_timeout); [ \"\$t\" != 2147483647 ] && echo \"\$t\" > /data/local/tmp/pluskey_timeout; settings put system screen_off_timeout 2147483647",
            offCmd = "settings put system screen_off_timeout \"\$(cat /data/local/tmp/pluskey_timeout 2>/dev/null || echo 60000)\"",
            statusCmd = "settings get system screen_off_timeout", onMatch = "2147483647",
        ),
        Toggle(
            title = "Private DNS", icon = TileIcon.SHIELD, offIcon = TileIcon.SHIELD_X,
            // On: back to the mode it had (your provider, or Automatic when none is set).
            onCmd = "m=\$(cat /data/local/tmp/pluskey_dns 2>/dev/null); h=\$(settings get global private_dns_specifier); " +
                "if [ -z \"\$m\" ]; then if [ -n \"\$h\" ] && [ \"\$h\" != null ]; then m=hostname; else m=opportunistic; fi; fi; " +
                "settings put global private_dns_mode \"\$m\"",
            offCmd = "m=\$(settings get global private_dns_mode); case \"\$m\" in hostname|opportunistic) echo \"\$m\" > /data/local/tmp/pluskey_dns;; esac; " +
                "settings put global private_dns_mode off",
            statusCmd = "m=\$(settings get global private_dns_mode); [ \"\$m\" = off ] && echo PK_OFF || echo PK_ON", onMatch = "PK_ON",
        ),
        Toggle(
            title = "PlusKey accessibility", icon = TileIcon.KEYBOARD, offIcon = TileIcon.KEYBOARD_X,
            // Off for apps that refuse to run while an accessibility service is on (some banking apps). Key rules stop while it's off.
            onCmd = "@app a11y on", offCmd = "@app a11y off",
            statusCmd = "@app a11y status", onMatch = "on",
        ),
        Toggle(
            title = "Gaming mode", icon = TileIcon.GAME, offIcon = TileIcon.GAME_X,
            onCmd = "@app gaming on", offCmd = "@app gaming off",
            statusCmd = "@app gaming status", onMatch = "on",
        ),
        Toggle(
            title = "60 Hz for videos", icon = TileIcon.MONITOR, offIcon = TileIcon.MONITOR_X,
            onCmd = "@app video60 on", offCmd = "@app video60 off",
            statusCmd = "@app video60 status", onMatch = "on",
        ),
        Toggle(
            title = "60 Hz for Reels & feeds", icon = TileIcon.MONITOR, offIcon = TileIcon.MONITOR_X,
            onCmd = "@app feed60 on", offCmd = "@app feed60 off",
            statusCmd = "@app feed60 status", onMatch = "on",
        ),
        Toggle(
            title = "Eco mode", icon = TileIcon.LEAF, offIcon = TileIcon.LEAF_X,
            onCmd = "@app eco on", offCmd = "@app eco off",
            statusCmd = "@app eco status", onMatch = "on",
        ),
        Toggle(
            title = "Dark mode", icon = TileIcon.MOON,
            onCmd = "cmd uimode night yes", offCmd = "cmd uimode night no",
            statusCmd = "cmd uimode night", onMatch = "yes",
        ),
        Toggle(
            title = "Wi-Fi", icon = TileIcon.WIFI, offIcon = TileIcon.WIFI_OFF,
            onCmd = "svc wifi enable", offCmd = "svc wifi disable",
            statusCmd = "settings get global wifi_on", onMatch = "1",
        ),
        Toggle(
            title = "Run a flow", icon = TileIcon.FLOW,
            onCmd = "@flow My flow",
        ),
        Toggle(
            title = "Battery saver", icon = TileIcon.BATTERY,
            onCmd = "settings put global low_power 1", offCmd = "settings put global low_power 0",
            statusCmd = "settings get global low_power", onMatch = "1",
        ),
    )
}
