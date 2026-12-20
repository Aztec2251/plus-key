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
    /** Morse-style patterns (short/long sequences) on. Every press then resolves when you let go. */
    val patterns: Boolean = false,
    /**
     * On: a mapped press replaces what the button normally does (a real remap). Off: the mapped action runs and
     * the button still does its usual job too. Buttons read only through Shizuku (like power) can't be blocked,
     * so they always keep their usual job.
     */
    val replace: Boolean = true,
    /** The light on the screen edge next to this button while it's pressed (the Plus Key's lives in [Look]). */
    val light: KeyLight = KeyLight(),
)

/** Where a button's light shows: which edge, how far down its middle is and how long the lit strip is
 *  (both in tenths of a % of the screen height), always measured with the phone upright. */
@Serializable
data class KeyLight(
    val on: Boolean = true,
    val right: Boolean = true,
    val pos: Int = 320,
    val size: Int = 120,
)

/** [code]: the press sequence, S = short, L = long. [pattern] = only offered with press patterns on. */
enum class Gesture(val label: String, val clicks: Int, val code: String, val pattern: Boolean = false) {
    SINGLE("Single press", 1, "S"),
    DOUBLE("Double press", 2, "SS"),
    TRIPLE("Triple press", 3, "SSS"),
    HOLD("Hold", 0, "L"),
    PRESS_HOLD("Press then hold", 2, "SL"),
    LONG_SHORT("Long, short  ▬ •", 2, "LS", true),
    LONG_LONG("Long, long  ▬ ▬", 2, "LL", true),
    SHORT_SHORT_LONG("Short, short, long  • • ▬", 3, "SSL", true),
    SHORT_LONG_SHORT("Short, long, short  • ▬ •", 3, "SLS", true),
    LONG_SHORT_SHORT("Long, short, short  ▬ • •", 3, "LSS", true),
    /** A pattern you build yourself; its order of shorts and longs is in [Binding.code]. */
    PATTERN("Pattern", 0, "", true);

    companion object {
        fun forClicks(n: Int) = when (n) { 1 -> SINGLE; 2 -> DOUBLE; else -> TRIPLE }
        /** The standard press for a code (single, double, triple, hold, press then hold), if it is one. */
        fun forCode(c: String) = entries.firstOrNull { !it.pattern && it.code == c }
    }
}

/** Press codes: "S" short, "L" long, e.g. "SLS". */
object PressCode {
    val standard = setOf("S", "SS", "SSS", "L", "SL")
    const val MAX = 8
    fun show(c: String) = c.map { if (it == 'S') "•" else "▬" }.joinToString(" ")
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
    RINGER_CYCLE("Ringer: sound → vibrate → silent"),
    RINGER_SOUND("Ringer: sound"),
    RINGER_VIBRATE("Ringer: vibrate"),
    RINGER_SILENT("Ringer: silent"),
    SCRIPT("Run a saved script"),
}

enum class TileIcon(@DrawableRes val res: Int, val label: String, val hidden: Boolean = false) {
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
    // Alternates: shown automatically for "different icon when off", not in the picker.
    COFFEE_ON(R.drawable.ic_t_coffee_on, "Coffee (steaming)", hidden = true),
    STAR_OUTLINE(R.drawable.ic_t_star_outline, "Star (outline)", hidden = true),
    POWER_X(R.drawable.ic_t_power_x, "Power (off)", hidden = true),
    BOLT_X(R.drawable.ic_t_bolt_x, "Bolt (off)", hidden = true),
    BATTERY_X(R.drawable.ic_t_battery_x, "Battery (off)", hidden = true),
    CHARGING_X(R.drawable.ic_t_charging_x, "Charging (off)", hidden = true),
    HOTSPOT_X(R.drawable.ic_t_hotspot_x, "Hotspot (off)", hidden = true),
    MOON_X(R.drawable.ic_t_moon_x, "Moon (off)", hidden = true),
    SUN_X(R.drawable.ic_t_sun_x, "Sun (off)", hidden = true),
    BRIGHTNESS_X(R.drawable.ic_t_brightness_half_x, "Brightness (off)", hidden = true),
    CODE_X(R.drawable.ic_t_code_x, "Code (off)", hidden = true),
    BUG_X(R.drawable.ic_t_bug_x, "Bug (off)", hidden = true),
    WRENCH_X(R.drawable.ic_t_wrench_x, "Wrench (off)", hidden = true),
    SETTINGS_X(R.drawable.ic_t_settings_x, "Settings (off)", hidden = true),
    CHIP_X(R.drawable.ic_t_chip_x, "Chip (off)", hidden = true),
    DATA_X(R.drawable.ic_t_data_x, "Data (off)", hidden = true),
    SIGNAL_X(R.drawable.ic_t_signal_x, "Signal (off)", hidden = true),
    AIRPLANE_X(R.drawable.ic_t_airplane_x, "Airplane (off)", hidden = true),
    NFC_X(R.drawable.ic_t_nfc_x, "NFC (off)", hidden = true),
    USB_X(R.drawable.ic_t_usb_x, "USB (off)", hidden = true),
    SYNC_X(R.drawable.ic_t_sync_x, "Sync (off)", hidden = true),
    CLOUD_X(R.drawable.ic_t_cloud_x, "Cloud (off)", hidden = true),
    DOWNLOAD_X(R.drawable.ic_t_download_x, "Download (off)", hidden = true),
    LINK_X(R.drawable.ic_t_link_x, "Link (off)", hidden = true),
    LOCATION_X(R.drawable.ic_t_location_x, "Location (off)", hidden = true),
    ROTATE_X(R.drawable.ic_t_rotate_x, "Rotate (off)", hidden = true),
    RESTART_X(R.drawable.ic_t_restart_x, "Restart (off)", hidden = true),
    SHIELD_X(R.drawable.ic_t_shield_x, "Shield (off)", hidden = true),
    MONITOR_X(R.drawable.ic_t_monitor_x, "Display (off)", hidden = true),
    KEYBOARD_X(R.drawable.ic_t_keyboard_x, "Keyboard (off)", hidden = true),
    PALETTE_X(R.drawable.ic_t_palette_x, "Palette (off)", hidden = true),
    SPEED_X(R.drawable.ic_t_speed_x, "Speed (off)", hidden = true),
    VIBRATION_X(R.drawable.ic_t_vibration_x, "Vibration (off)", hidden = true),
    DND_X(R.drawable.ic_t_dnd_x, "Do not disturb (off)", hidden = true),
    MUSIC_X(R.drawable.ic_t_music_x, "Music (off)", hidden = true),
    HEADPHONES_X(R.drawable.ic_t_headphones_x, "Headphones (off)", hidden = true),
    CAMERA_X(R.drawable.ic_t_camera_x, "Camera (off)", hidden = true),
    IMAGE_X(R.drawable.ic_t_image_x, "Image (off)", hidden = true),
    TIMER_X(R.drawable.ic_t_timer_x, "Timer (off)", hidden = true),
    ALARM_X(R.drawable.ic_t_alarm_x, "Alarm (off)", hidden = true),
    MESSAGE_X(R.drawable.ic_t_message_x, "Message (off)", hidden = true),
    PHONE_X(R.drawable.ic_t_phone_x, "Phone (off)", hidden = true),
    HOME_X(R.drawable.ic_t_home_x, "Home (off)", hidden = true),
    GAME_X(R.drawable.ic_t_game_x, "Game (off)", hidden = true),
    LEAF_X(R.drawable.ic_t_leaf_x, "Eco (off)", hidden = true),
    FLOW_X(R.drawable.ic_t_flow_x, "Flow (off)", hidden = true),
;

    companion object {
        /** Icon when on -> its matching icon when off. */
        private val onToOff: Map<TileIcon, TileIcon> by lazy {
            mapOf(
            WIFI to WIFI_OFF,
            BLUETOOTH to BLUETOOTH_OFF,
            EYE to EYE_OFF,
            LOCK to LOCK_OPEN,
            VOLUME to VOLUME_OFF,
            BELL to BELL_OFF,
            MIC to MIC_OFF,
            FLASHLIGHT to FLASH_OFF,
            COFFEE_ON to COFFEE,
            STAR to STAR_OUTLINE,
            POWER to POWER_X,
            BOLT to BOLT_X,
            BATTERY to BATTERY_X,
            CHARGING to CHARGING_X,
            HOTSPOT to HOTSPOT_X,
            MOON to MOON_X,
            SUN to SUN_X,
            BRIGHTNESS to BRIGHTNESS_X,
            CODE to CODE_X,
            BUG to BUG_X,
            WRENCH to WRENCH_X,
            SETTINGS to SETTINGS_X,
            CHIP to CHIP_X,
            DATA to DATA_X,
            SIGNAL to SIGNAL_X,
            AIRPLANE to AIRPLANE_X,
            NFC to NFC_X,
            USB to USB_X,
            SYNC to SYNC_X,
            CLOUD to CLOUD_X,
            DOWNLOAD to DOWNLOAD_X,
            LINK to LINK_X,
            LOCATION to LOCATION_X,
            ROTATE to ROTATE_X,
            RESTART to RESTART_X,
            SHIELD to SHIELD_X,
            MONITOR to MONITOR_X,
            KEYBOARD to KEYBOARD_X,
            PALETTE to PALETTE_X,
            SPEED to SPEED_X,
            VIBRATION to VIBRATION_X,
            DND to DND_X,
            MUSIC to MUSIC_X,
            HEADPHONES to HEADPHONES_X,
            CAMERA to CAMERA_X,
            IMAGE to IMAGE_X,
            TIMER to TIMER_X,
            ALARM to ALARM_X,
            MESSAGE to MESSAGE_X,
            PHONE to PHONE_X,
            HOME to HOME_X,
            GAME to GAME_X,
            LEAF to LEAF_X,
            FLOW to FLOW_X,
            )
        }
        private val offToOn by lazy { onToOff.entries.associate { (k, v) -> v to k } }

        /** The matching (when on, when off) pair for an icon, from either side. */
        fun pair(i: TileIcon): Pair<TileIcon, TileIcon> =
            onToOff[i]?.let { i to it } ?: offToOn[i]?.let { it to i } ?: (i to i)
    }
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
    /** Cycle toggles: a name for each of [values] (same order), e.g. "Low" for "0". Blank = show the value. */
    val names: List<String> = emptyList(),
) {
    /** What to show for one option: its name if it has one, else the value and unit. */
    fun labelFor(v: String): String = names.getOrNull(values.indexOf(v))?.takeIf { it.isNotBlank() } ?: (v + suffix)

    fun iconFor(on: Boolean): TileIcon {
        val off = offIcon
        if (off == null || isCycle || oneShot) return icon
        // Older toggles stored the same icon twice: use the matching pair instead.
        val (onI, offI) = if (off == icon) TileIcon.pair(icon) else icon to off
        return if (on) onI else offI
    }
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
    /** Its own vibration; null = the general setting. */
    val vibe: Vibe? = null,
    /** For [Gesture.PATTERN]: the order of short (S) and long (L) presses. */
    val code: String? = null,
) {
    /** The press sequence this rule answers to. */
    val pressCode: String get() = code ?: gesture.code
    val pressLabel: String get() = if (gesture.pattern) PressCode.show(pressCode) else gesture.label
}

@Serializable
data class Config(
    val keys: List<KeyConfig> = emptyList(),
    val bindings: List<Binding> = emptyList(),
    val toggles: List<Toggle> = emptyList(),
    val plusKeyId: String? = null,
    /** Emergency off (power held 10 s, or by hand): every button does only its normal job until turned back on. */
    val remapsPaused: Boolean = false,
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
    /** Instead of raising the limit at a set time: pace charging with bypass so it's full right at the alarm. */
    val alarmChargePaced: Boolean = false,
    /** Paced: spread the charging evenly over the night (else wait and charge as late as possible). */
    val alarmPaceEven: Boolean = true,
    /** Paced: be full this many minutes before the alarm. */
    val alarmFullBefore: Int = 5,
    /** Turn on bypass charging while plugged in at the charge limit. */
    val bypassAtLimit: Boolean = false,
    /** Flashlight brightness when it's switched on, 1..100 % of the phone's maximum. */
    val torchLevel: Int = 100,
    /** Switch wireless debugging off once Shizuku is running. */
    val adbWifiOff: Boolean = false,
    /** Colors, panels and background. */
    val look: Look = Look(),
    /** Quick menu as a grid of icons (else a list). */
    val quickMenuGrid: Boolean = true,
    /** Per-app quick menus: when on, an app with its own list shows that instead of [quickMenu]. */
    val quickMenuPerApp: Boolean = false,
    val appQuickMenus: Map<String, List<Action>> = emptyMap(),
    /** On the lock screen, show the quick menu as a simple list of big rows (no liquid glass). */
    val lockMenuSimple: Boolean = false,
    /** Per-app refresh rate / brightness, by package. */
    val appDisplay: Map<String, AppDisplayRule> = emptyMap(),
    val gaming: Gaming = Gaming(),
    val refresh: RefreshConfig = RefreshConfig(),
    val battery: BatteryCfg = BatteryCfg(),
    val eco: EcoCfg = EcoCfg(),
    /** Status bar icons shown or hidden by the Wi-Fi and Bluetooth state. */
    val statusIcons: StatusIconsCfg = StatusIconsCfg(),
    /** Saved Terminal scripts (also usable as button actions). */
    val scripts: List<Script> = emptyList(),
    /** Home screen widget buttons (empty = first four toggles). */
    val widgetItems: List<Action> = emptyList(),
    /** Notify (with a fix) when button access or Shizuku stops. */
    val watchdog: Boolean = true,
    /** Check GitHub for a newer PlusKey (when the app opens, and every few hours in the background with a notification). */
    val updateCheck: Boolean = true,
    /** Install updates by themselves through Shizuku (signature checked first) instead of only notifying. */
    val autoInstallUpdates: Boolean = false,
    /** Buttons without the accessibility service: Shizuku reads them and runs the actions; a small notification keeps PlusKey running. */
    val shizukuOnly: Boolean = false,
    /** Automatic backups into [backupFolder] (a folder you picked), every [backupEveryDays], keeping [backupKeep]. */
    val autoBackup: Boolean = false,
    val backupFolder: String = "",
    val backupEveryDays: Int = 1,
    val backupKeep: Int = 7,
) {
    fun key(id: String) = keys.firstOrNull { it.id == id }
    fun keyByScan(scan: Int) = keys.firstOrNull { it.scanCode == scan }
}

enum class HapticStyle(val label: String) {
    TICK("Tick"), CLICK("Click"), HEAVY("Heavy"), DOUBLE("Double"), TRIPLE("Triple"),
    HEARTBEAT("Heartbeat"), RISE("Rise"), SPIN("Spin"), BUZZ("Buzz"),
}

/** The app's look (More → Look). Colors are ARGB. */
@Serializable
data class Look(
    val accent: Long = 0xFFFF5A3C,
    /** Plus Key light: on/off, follow the accent color or use [lightColor]. */
    val lightOn: Boolean = true,
    val lightAccent: Boolean = true,
    val lightColor: Long = 0xFFFF5A3C,
    /** 0..100: how bright the light is at the button. */
    val lightIntensity: Int = 45,
    /** 0..100: how quickly it fades going outwards (0 = evenly, 100 = only a glow right at the key). */
    val lightFade: Int = 65,
    /** Length of the lit strip along the edge (the key's size), % of the screen height ×10 (70 = 7%). */
    val lightKey: Int = 70,
    /** How far the light spreads out from that strip, % of the screen width. */
    val lightReach: Int = 35,
    /** Where the middle of the Plus Key is, in tenths of a % of the way down the screen (240 = 24%).
     *  The quick menu grows from here too. */
    val lightPosK: Int = 240,
    /** The Plus Key's light on the right edge instead of the left. */
    val lightRight: Boolean = false,
    /** How long the light takes to come on when pressed, and to disappear when let go, in ms. */
    val lightInMs: Int = 140,
    val lightOutMs: Int = 420,
    /** Three soft lights behind the glass (top left, right, bottom left). */
    val glow: List<Long> = listOf(0xFFBF5AF2, 0xFFFF2D55, 0xFF5E5CE6), // "Grape"
    /** How bright the lights are, 0..100. */
    val glowStrength: Int = 35,
    val base: Long = 0xFF0B070F,
    /** How dark (solid) the panels are behind their text, 0..100. Higher = easier to read. */
    val panel: Int = 55,
    /** Background picture copied into the app, "" = none. */
    val image: String = "",
    /** Darkening over the picture, 0..90. */
    val imageDim: Int = 45,
    /** Blur on the picture in dp, 0..30. */
    val imageBlur: Int = 0,
    /** Quick menu as liquid glass over a picture of the screen. */
    val liquidMenu: Boolean = true,
    /** 0 = crystal clear, 100 = heavily frosted. */
    val menuFrost: Int = 35,
    /** How much the edge bends what's behind it, 0..100. */
    val menuBend: Int = 60,
    /** Darkening inside the glass for legible text, 0..80. */
    val menuTint: Int = 22,
)

/** A key rule's own vibration, instead of the general one. */
@Serializable
data class Vibe(
    /** false = this press doesn't vibrate at all. */
    val on: Boolean = true,
    val style: HapticStyle = HapticStyle.CLICK,
    val strength: Int = 70,
    /** "on, off, on, …" in ms. When set, it's used instead of [style]. */
    val pattern: String = "",
)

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

/** While this app is open. refresh: 0 = leave alone, -1 = the screen's highest, else Hz. brightness: -1 = leave alone, else 0..100 %. */
@Serializable
data class AppDisplayRule(val refresh: Int = 0, val brightness: Int = -1)

/** What gaming mode does. [plusAction]: Plus Key single press while it's on (NONE = unchanged). */
@Serializable
data class Gaming(
    val dnd: Boolean = true,
    val maxRefresh: Boolean = true,
    val clearBackground: Boolean = true,
    val plusAction: Action = Action(ActionType.NONE),
)

@Serializable
data class Script(val id: String = UUID.randomUUID().toString(), val name: String, val cmd: String)

/**
 * Per-app refresh rate (OnePlus). Rates are 60 or [high]; 0 = leave the screen as it is.
 * [apps]: package -> rate. [others]: every app without its own rate. [systemOn]: system UI
 * (notification shade, lock screen) and home screens use [systemRate] instead.
 */
@Serializable
data class RefreshConfig(
    val enabled: Boolean = false,
    val apps: Map<String, Int> = emptyMap(),
    val others: Int = 0,
    val systemOn: Boolean = false,
    val systemRate: Int = 165,
    /** Gaming mode's rate. */
    val high: Int = 165,
    /** Rate held while locked, 0 = off. */
    val lockRate: Int = 0,
)

/** Battery page: alerts and corrections. 0 = off / automatic. */
@Serializable
data class BatteryCfg(
    /** Alert when charging reaches this %. */
    val chargeAlert: Int = 0,
    /** Alert when the battery gets this hot, in °C. */
    val tempAlert: Int = 0,
    /** Alert when the screen-off drain goes over this, in tenths of a %/hour. */
    val drainAlert: Int = 0,
    /** The battery's design capacity in mAh; 0 = read it from the phone. */
    val designMah: Int = 0,
    /** Flip the current's sign, for phones that report it backwards. */
    val flipCurrent: Boolean = false,
)

/** How a connection must be for a situation to apply. */
enum class LinkState(val label: String) {
    ANY("Any"), CONNECTED("Connected"), DISCONNECTED("Not connected"), ON("On, not connected"), OFF("Off"),
}

/** One situation: when Wi-Fi and Bluetooth are like this, hide these status bar icons (by SystemUI slot name). */
@Serializable
data class IconRule(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "",
    val wifi: LinkState = LinkState.ANY,
    val bt: LinkState = LinkState.ANY,
    val hide: List<String> = emptyList(),
)

@Serializable
data class StatusIconsCfg(
    val enabled: Boolean = false,
    /** First match wins. */
    val rules: List<IconRule> = listOf(IconRule(name = "On Wi-Fi", wifi = LinkState.CONNECTED, hide = listOf("mobile"))),
    /** Hidden when no situation matches. */
    val otherwise: List<String> = emptyList(),
    /** Slot names added by hand or read from the phone, offered alongside the usual ones. */
    val extraSlots: List<String> = emptyList(),
)

/** Eco mode: savings that don't use Android's battery saver, so nothing gets limited. */
@Serializable
data class EcoCfg(
    /** Highest refresh rate while Eco is on; 0 = leave it. */
    val refreshCap: Int = 120,
    /** Put the phone into deep sleep a minute after the screen goes off. */
    val deepSleep: Boolean = true,
    /** Stop Wi-Fi and Bluetooth scanning while they're switched off. */
    val scanOff: Boolean = true,
    /** Half-length animations. */
    val fastAnim: Boolean = true,
    val darkMode: Boolean = false,
    /** Clear cached background apps a minute after the screen goes off. */
    val clearBackground: Boolean = false,
    /** Seconds after the screen goes off before deep sleep / clearing / the screen-off savings (15–600). */
    val sleepDelaySec: Int = 60,
    /** Android's own Doze timers shortened, so it also gets back into deep sleep quickly by itself. */
    val quickDoze: Boolean = true,
    /** Longer deep-sleep stretches between the phone's check-ins (fewer wake-ups; notifications may wait longer). */
    val longerSleep: Boolean = false,
    /** Battery saver's main trick: apps can't run in the background while the screen is off (messengers and music kept). */
    val restrictBackground: Boolean = false,
    /** Location off while the screen is off (back on when it's on). */
    val locationOff: Boolean = false,
    /** Data Saver: no background mobile data for apps you aren't using. */
    val dataSaver: Boolean = false,
    /** Animations off entirely (instead of 0.5×). */
    val noAnim: Boolean = false,
    /** Touch vibration off. */
    val hapticsOff: Boolean = false,
    /** Screen turns off after 30 seconds. */
    val shortTimeout: Boolean = false,
    /** Turn on by itself at or below this %; 0 = never. */
    val autoBelow: Int = 0,
    /** Turn off by itself when you plug in (only if it turned on by itself). */
    val offWhenCharging: Boolean = true,
)
