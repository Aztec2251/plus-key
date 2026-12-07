package com.pluskey.model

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
    HOLD("Hold", 0);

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
}

enum class TileIcon {
    POWER, BOLT, BATTERY, HOTSPOT, COFFEE, MOON, CODE,
    WIFI, BLUETOOTH, DATA, AIRPLANE, LOCATION, SUN, EYE, ROTATE, LOCK, SHIELD, VOLUME, BELL, MUSIC, MIC, CAMERA, FLASHLIGHT, TIMER, GAME, PHONE, STAR,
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
) {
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
) {
    fun key(id: String) = keys.firstOrNull { it.id == id }
    fun keyByScan(scan: Int) = keys.firstOrNull { it.scanCode == scan }
}
