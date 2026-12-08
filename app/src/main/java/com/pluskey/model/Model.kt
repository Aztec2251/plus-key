package com.pluskey.model

import androidx.annotation.DrawableRes
import com.pluskey.R
import kotlinx.serialization.Serializable
import java.util.UUID

/** A physical button, identified by its Linux scan code (stable across reboots). */
@Serializable
data class KeyConfig(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val scanCode: Int,
    /** Android key code, or 0 if the accessibility service never sees this key (raw-only). */
    val keyCode: Int = 0,
    val multiClickMs: Int = 400,
    val longPressMs: Int = 450,
    /** Off = triple press ignored, so a double press fires instantly on the second release. */
    val tripleEnabled: Boolean = true,
)

enum class Gesture(val label: String, val clicks: Int) {
    SINGLE("Single press", 1),
    DOUBLE("Double press", 2),
    TRIPLE("Triple press", 3),
    HOLD("Hold", 0),
    PRESS_HOLD("Press then hold", 2);

    companion object {
        fun forClicks(n: Int) = when (n) { 1 -> SINGLE; 2 -> DOUBLE; else -> TRIPLE }
    }
}

enum class ActionType(val label: String) {
    NONE("Do nothing"),
    SMART_MEDIA("Smart play / pause"),
    SPOTIFY("Spotify play / pause"),
    FLASHLIGHT("Flashlight"),
    CAMERA("Camera"),
    OPEN_APP("Open app"),
    PLAY_PAUSE("Media: play / pause"),
    NEXT("Media: next track"),
    PREVIOUS("Media: previous track"),
    VOLUME_UP("Volume up"),
    VOLUME_DOWN("Volume down"),
    MUTE("Mute / unmute media"),
    TAP("Tap screen"),
    SWIPE("Swipe screen"),
    BACK("Back"),
    HOME("Home"),
    RECENTS("Recent apps"),
    NOTIFICATIONS("Notification shade"),
    SCREENSHOT("Screenshot"),
    LOCK("Lock screen"),
    SHELL("Shell command (Shizuku)"),
    TOGGLE("Flip a toggle"),
    RUN_FLOW("Run a flow"),
    QUICK_MENU("Quick menu"),
}

enum class TileIcon(@DrawableRes val res: Int, val label: String) {
    POWER(R.drawable.ic_t_power, "Power"),
    BOLT(R.drawable.ic_t_bolt, "Bolt"),
    BATTERY(R.drawable.ic_t_battery, "Battery"),
    CHARGING(R.drawable.ic_t_charging, "Charging"),
    HOTSPOT(R.drawable.ic_t_hotspot, "Hotspot"),
    COFFEE(R.drawable.ic_t_coffee, "Coffee"),
    MOON(R.drawable.ic_t_moon, "Moon"),
    SUN(R.drawable.ic_t_sun, "Sun"),
    BRIGHTNESS(R.drawable.ic_t_brightness_half, "Brightness"),
    CODE(R.drawable.ic_t_code, "Code"),
    BUG(R.drawable.ic_t_bug, "Bug"),
    WRENCH(R.drawable.ic_t_wrench, "Wrench"),
    SETTINGS(R.drawable.ic_t_settings, "Settings"),
    CHIP(R.drawable.ic_t_chip, "Chip"),
    WIFI(R.drawable.ic_t_wifi, "Wi-Fi"),
    WIFI_OFF(R.drawable.ic_t_wifi_off, "Wi-Fi off"),
    BLUETOOTH(R.drawable.ic_t_bluetooth, "Bluetooth"),
    BLUETOOTH_OFF(R.drawable.ic_t_bluetooth_off, "Bluetooth off"),
    DATA(R.drawable.ic_t_data, "Data"),
    SIGNAL(R.drawable.ic_t_signal, "Signal"),
    AIRPLANE(R.drawable.ic_t_airplane, "Airplane"),
    NFC(R.drawable.ic_t_nfc, "NFC"),
    USB(R.drawable.ic_t_usb, "USB"),
    SYNC(R.drawable.ic_t_sync, "Sync"),
    CLOUD(R.drawable.ic_t_cloud, "Cloud"),
    DOWNLOAD(R.drawable.ic_t_download, "Download"),
    LINK(R.drawable.ic_t_link, "Link"),
    LOCATION(R.drawable.ic_t_location, "Location"),
    EYE(R.drawable.ic_t_eye, "Eye"),
    EYE_OFF(R.drawable.ic_t_eye_off, "Eye off"),
    ROTATE(R.drawable.ic_t_rotate, "Rotate"),
    RESTART(R.drawable.ic_t_restart, "Restart"),
    LOCK(R.drawable.ic_t_lock, "Lock"),
    LOCK_OPEN(R.drawable.ic_t_lock_open, "Unlocked"),
    SHIELD(R.drawable.ic_t_shield, "Shield"),
    MONITOR(R.drawable.ic_t_monitor, "Display"),
    KEYBOARD(R.drawable.ic_t_keyboard, "Keyboard"),
    PALETTE(R.drawable.ic_t_palette, "Palette"),
    SPEED(R.drawable.ic_t_speed, "Speed"),
    VOLUME(R.drawable.ic_t_volume, "Volume"),
    VOLUME_OFF(R.drawable.ic_t_volume_off, "Muted"),
    VIBRATION(R.drawable.ic_t_vibration, "Vibration"),
    BELL(R.drawable.ic_t_bell, "Bell"),
    BELL_OFF(R.drawable.ic_t_bell_off, "Bell off"),
    DND(R.drawable.ic_t_dnd, "Do not disturb"),
    MUSIC(R.drawable.ic_t_music, "Music"),
    HEADPHONES(R.drawable.ic_t_headphones, "Headphones"),
    MIC(R.drawable.ic_t_mic, "Mic"),
    MIC_OFF(R.drawable.ic_t_mic_off, "Mic off"),
    CAMERA(R.drawable.ic_t_camera, "Camera"),
    IMAGE(R.drawable.ic_t_image, "Image"),
    FLASHLIGHT(R.drawable.ic_t_flashlight, "Flashlight"),
    FLASH_OFF(R.drawable.ic_t_flash_off, "Flash off"),
    TIMER(R.drawable.ic_t_timer, "Timer"),
    ALARM(R.drawable.ic_t_alarm, "Alarm"),
    MESSAGE(R.drawable.ic_t_message, "Message"),
    PHONE(R.drawable.ic_t_phone, "Phone"),
    HOME(R.drawable.ic_t_home, "Home"),
    GAME(R.drawable.ic_t_game, "Game"),
    LEAF(R.drawable.ic_t_leaf, "Eco"),
    STAR(R.drawable.ic_t_star, "Star"),
    FLOW(R.drawable.ic_t_flow, "Flow"),
}

/**
 * A shell-command switch. With no off command it's a one-shot "Run" button.
 * statusCmd (optional) reads the real state: on when its output contains onMatch.
 */
@Serializable
data class Toggle(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val onCmd: String,
    val offCmd: String = "",
    val statusCmd: String = "",
    val onMatch: String = "",
    val icon: TileIcon = TileIcon.POWER,
    /** Quick Settings slot 0..7, or -1 for none. */
    val tileSlot: Int = -1,
    /** Cycle toggle: tapping steps through these; onCmd uses {value}. Empty = normal switch. */
    val values: List<String> = emptyList(),
    /** Shown after the value, e.g. "%". */
    val suffix: String = "",
    /** Cycle toggles: show the current value as an icon in the status bar. */
    val statusBar: Boolean = false,
    /** Switches only: icon shown while off. null = same icon both ways. */
    val offIcon: TileIcon? = null,
    /** Vibration for this toggle's tile; null = the default from Settings. */
    val haptic: HapticStyle? = null,
) {
    fun iconFor(on: Boolean) = if (!on && offIcon != null && !isCycle && !oneShot) offIcon else icon
    val isCycle get() = values.isNotEmpty()
    val oneShot get() = !isCycle && offCmd.isBlank()
    val checkable get() = statusCmd.isNotBlank() && onMatch.isNotBlank()
}

@Serializable
data class Action(
    val type: ActionType = ActionType.NONE,
    val pkg: String = "",
    val x1: Int = 0, val y1: Int = 0,
    val x2: Int = 0, val y2: Int = 0,
    val durationMs: Int = 250,
    val text: String = "",
)

@Serializable
data class Binding(
    val id: String = UUID.randomUUID().toString(),
    val keyId: String,
    val gesture: Gesture,
    /** null = everywhere; otherwise only while this app is in the foreground (wins over "everywhere"). */
    val appPkg: String? = null,
    /** null = any time; else only when the screen is "off", "locked" or "unlocked". */
    val state: String? = null,
    val action: Action,
)

@Serializable
data class Config(
    val keys: List<KeyConfig> = emptyList(),
    val bindings: List<Binding> = emptyList(),
    val toggles: List<Toggle> = emptyList(),
    val plusKeyId: String? = null,
    val vibrate: Boolean = true,
    /** Player used by the Spotify preset and as the smart preset's last-resort fallback. */
    val musicPkg: String = "com.spotify.music",
    /** After cold-starting the music app, jump back to whatever was open. */
    val returnToApp: Boolean = true,
    /** After cold-starting the music app, wait this long before pressing play. */
    val resumeDelayMs: Int = 500,
    val haptics: Haptics = Haptics(),
    val flows: List<Flow> = emptyList(),
    /** Actions offered by the Plus Key quick menu. */
    val quickMenu: List<Action> = emptyList(),
    /** Lock-screen full-screen player only for these apps (empty = any player). */
    val lockMediaApps: List<String> = emptyList(),
    /** Set the charge limit to 100 % this long before the next alarm. */
    val alarmCharge: Boolean = false,
    val alarmChargeMinutes: Int = 60,
    /** …and put the old limit back when the alarm rings. */
    val alarmChargeRestore: Boolean = false,
    /** Only for alarms ringing from this hour… */
    val alarmChargeFrom: Int = 2,
    /** …up to this hour (24 h clock). */
    val alarmChargeTo: Int = 10,
    /** Turn on bypass charging while plugged in at the charge limit. */
    val bypassAtLimit: Boolean = false,
) {
    fun key(id: String) = keys.firstOrNull { it.id == id }
    fun keyByScan(scan: Int) = keys.firstOrNull { it.scanCode == scan }
}

enum class HapticStyle(val label: String) {
    TICK("Tick"), CLICK("Click"), HEAVY("Heavy"), DOUBLE("Double"), BUZZ("Buzz"),
}

/** Vibration feedback. [Config.vibrate] stays the switch for key rules. */
@Serializable
data class Haptics(
    val style: HapticStyle = HapticStyle.TICK,
    /** 1..100 %. */
    val strength: Int = 70,
    /** Buzz length. */
    val lengthMs: Int = 40,
    val onTile: Boolean = false,
    val onFlow: Boolean = true,
)
