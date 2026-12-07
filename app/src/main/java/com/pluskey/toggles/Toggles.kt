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

    private fun remember(t: Toggle, value: Boolean) {
        _on.value = _on.value + (t.id to value)
        prefs.edit().putBoolean(t.id, value).apply()
    }

    private fun rememberValue(t: Toggle, v: String) {
        val changed = _value.value[t.id] != v
        _value.value = _value.value + (t.id to v)
        prefs.edit().putString("v_" + t.id, v).apply()
        if (changed || t.statusBar) StatusIcon.update(app, t)
        if (changed) updateTile(app, t)
    }

    fun valueOf(t: Toggle) = _value.value[t.id]

    fun valueLabel(t: Toggle) = valueOf(t)?.let { it + t.suffix } ?: "?"

    suspend fun setValue(ctx: Context, t: Toggle, v: String): Result {
        val r = exec(t.onCmd.replace("{value}", v))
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

    suspend fun exec(cmd: String): Result {
        appCommand(cmd)?.let { return it }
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

    fun freeSlot(): Int {
        val used = Store.current.toggles.map { it.tileSlot }.toSet()
        return (0 until TILE_SLOTS).firstOrNull { it !in used } ?: -1
    }

    /** Only assigned slots are enabled, so unused ones don't clutter the tile picker. */
    fun syncTiles(ctx: Context) {
        val used = Store.current.toggles.map { it.tileSlot }.toSet()
        for (slot in 0 until TILE_SLOTS) {
            val state = if (slot in used) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ctx.packageManager.setComponentEnabledSetting(tileComponent(ctx, slot), state, PackageManager.DONT_KILL_APP)
            if (slot in used) runCatching { TileService.requestListeningState(ctx, tileComponent(ctx, slot)) }
        }
    }

    fun updateTile(ctx: Context, t: Toggle) {
        if (t.tileSlot >= 0) runCatching { TileService.requestListeningState(ctx, tileComponent(ctx, t.tileSlot)) }
    }

    fun iconRes(i: TileIcon) = when (i) {
        TileIcon.POWER -> R.drawable.ic_t_power
        TileIcon.BOLT -> R.drawable.ic_t_bolt
        TileIcon.BATTERY -> R.drawable.ic_t_battery
        TileIcon.HOTSPOT -> R.drawable.ic_t_hotspot
        TileIcon.COFFEE -> R.drawable.ic_t_coffee
        TileIcon.MOON -> R.drawable.ic_t_moon
        TileIcon.CODE -> R.drawable.ic_t_code
        TileIcon.WIFI -> R.drawable.ic_t_wifi
        TileIcon.BLUETOOTH -> R.drawable.ic_t_bluetooth
        TileIcon.DATA -> R.drawable.ic_t_data
        TileIcon.AIRPLANE -> R.drawable.ic_t_airplane
        TileIcon.LOCATION -> R.drawable.ic_t_location
        TileIcon.SUN -> R.drawable.ic_t_sun
        TileIcon.EYE -> R.drawable.ic_t_eye
        TileIcon.ROTATE -> R.drawable.ic_t_rotate
        TileIcon.LOCK -> R.drawable.ic_t_lock
        TileIcon.SHIELD -> R.drawable.ic_t_shield
        TileIcon.VOLUME -> R.drawable.ic_t_volume
        TileIcon.BELL -> R.drawable.ic_t_bell
        TileIcon.MUSIC -> R.drawable.ic_t_music
        TileIcon.MIC -> R.drawable.ic_t_mic
        TileIcon.CAMERA -> R.drawable.ic_t_camera
        TileIcon.FLASHLIGHT -> R.drawable.ic_t_flashlight
        TileIcon.TIMER -> R.drawable.ic_t_timer
        TileIcon.GAME -> R.drawable.ic_t_game
        TileIcon.PHONE -> R.drawable.ic_t_phone
        TileIcon.STAR -> R.drawable.ic_t_star
    }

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
            title = "Hotspot", icon = TileIcon.HOTSPOT,
            onCmd = "@hotspot on", offCmd = "@hotspot off",
            statusCmd = "@hotspot status", onMatch = "on",
        ),
        Toggle(
            title = "Caffeine", icon = TileIcon.COFFEE,
            onCmd = "t=\$(settings get system screen_off_timeout); [ \"\$t\" != 2147483647 ] && echo \"\$t\" > /data/local/tmp/pluskey_timeout; settings put system screen_off_timeout 2147483647",
            offCmd = "settings put system screen_off_timeout \"\$(cat /data/local/tmp/pluskey_timeout 2>/dev/null || echo 60000)\"",
            statusCmd = "settings get system screen_off_timeout", onMatch = "2147483647",
        ),
        Toggle(
            title = "Dark mode", icon = TileIcon.MOON,
            onCmd = "cmd uimode night yes", offCmd = "cmd uimode night no",
            statusCmd = "cmd uimode night", onMatch = "yes",
        ),
        Toggle(
            title = "Battery saver", icon = TileIcon.BATTERY,
            onCmd = "settings put global low_power 1", offCmd = "settings put global low_power 0",
            statusCmd = "settings get global low_power", onMatch = "1",
        ),
    )
}
