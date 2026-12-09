package com.pluskey.watch

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/** Shared by the phone app and the Wear OS app: what the watch's buttons do, kept in sync between the two. */

val WatchJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Data Layer paths. */
object WatchPaths {
    const val CONFIG = "/pluskey/config"
    const val WATCH_APPS = "/pluskey/watch_apps"
    const val PHONE_INFO = "/pluskey/phone_info"
    /** Phone → watch: open the "press a button" screen. */
    const val LEARN = "/pluskey/learn"
    /** Watch → phone: run something. Payload: [PhoneRequest] JSON. */
    const val RUN = "/pluskey/run"
    /** Phone → watch: a short message to show (result of a run). */
    const val RESULT = "/pluskey/result"
    /** Watch's installed version ([WatchVersion]). */
    const val VERSION = "/pluskey/watch_version"
    /** Watch → phone [PhoneRequest] as a synced data item: the second route, in case the message is lost. */
    const val REQUEST = "/pluskey/request"
    /** Phone → watch [PhoneReply] as a synced data item. */
    const val REPLY = "/pluskey/reply"
    /** Phone → watch: "send me a link test". */
    const val PING = "/pluskey/ping"
    /** Watch's recent button/request log (JSON list of lines), for the phone's Watch page. */
    const val WATCH_LOG = "/pluskey/watch_log"
    /** Phone → watch: stop holding buttons (emergency off). */
    const val RELEASE = "/pluskey/release"
    /** Channel phone → watch carrying a new watch APK. */
    const val APK = "/pluskey/apk"
    /** Watch → phone: how an update went (plain text). */
    const val INSTALL_STATUS = "/pluskey/install_status"
    /** Phone → watch: send your version and apps again. */
    const val HELLO = "/pluskey/hello"
}

@Serializable
data class WatchVersion(val code: Long, val name: String, val canInstall: Boolean, val buttons: String = "")

/** A watch button PlusKey has learned. Matched by [scanCode] when it has one, else by [keyCode]. */
@Serializable
data class WatchKey(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val keyCode: Int,
    val scanCode: Int = 0,
) {
    /** The main/power button: the system never shows its presses to apps, so it needs Shizuku on the watch. */
    val needsShizuku get() = keyCode == 26 || keyCode == 264 || keyCode == 3
}

enum class WatchActionType(val label: String, val phone: Boolean = false, val group: String = "Watch") {
    NONE("Nothing"),
    BACK("Back"), HOME("Watch face"), RECENTS("Recent apps"), NOTIFICATIONS("Notifications"),
    QUICK_SETTINGS("Quick settings"), SCREENSHOT("Screenshot"),
    PLAY_PAUSE("Play / pause", group = "Media"), NEXT("Next track", group = "Media"), PREVIOUS("Previous track", group = "Media"),
    VOLUME_UP("Volume up", group = "Media"), VOLUME_DOWN("Volume down", group = "Media"),
    OPEN_APP("Open an app"), TIMER("Start a timer"), STOPWATCH("Stopwatch"), ASSISTANT("Assistant"),
    FLASHLIGHT("Screen light"), DND("Do not disturb on/off"), QUICK_MENU("Quick menu"),
    PHONE_TOGGLE("Phone toggle", true, "Phone"), PHONE_FLOW("Run a phone flow", true, "Phone"),
    PHONE_PLAY_PAUSE("Phone: play / pause", true, "Phone"), PHONE_NEXT("Phone: next track", true, "Phone"),
    PHONE_PREVIOUS("Phone: previous track", true, "Phone"), PHONE_FLASHLIGHT("Phone flashlight", true, "Phone"),
    FIND_PHONE("Find my phone", true, "Phone"),
    /** Any Plus Key action, set up in the phone app ([WatchAction.arg] holds it as JSON). */
    PHONE_ACTION("Phone action", true, "Phone"),
}

/** [arg]: app package, timer minutes, phone toggle id, flow name or phone action JSON. [label]: how to show it. */
@Serializable
data class WatchAction(val type: WatchActionType = WatchActionType.NONE, val arg: String = "", val label: String = "") {
    fun title() = label.ifEmpty { type.label }
}

/** What a press [code] ("S", "SS", "L", "SL", or any pattern of S and L) on a key does. */
@Serializable
data class WatchBinding(
    val id: String = UUID.randomUUID().toString(),
    val keyId: String,
    val code: String,
    val action: WatchAction,
    /** Buzz when this press runs; null = the general "Vibrate on press" setting. */
    val vibrate: Boolean? = null,
)

@Serializable
data class WatchConfig(
    /** When this was last changed (either side); the newer copy wins when syncing. */
    val updated: Long = 0,
    val keys: List<WatchKey> = emptyList(),
    val bindings: List<WatchBinding> = emptyList(),
    val quickMenu: List<WatchAction> = listOf(
        WatchAction(WatchActionType.FLASHLIGHT), WatchAction(WatchActionType.FIND_PHONE),
        WatchAction(WatchActionType.PHONE_PLAY_PAUSE), WatchAction(WatchActionType.TIMER, "5", "5 min timer"),
    ),
    val longPressMs: Int = 450,
    val multiClickMs: Int = 350,
    val vibrate: Boolean = true,
    /** Where button presses come from: [WatchInput]. */
    val input: String = WatchInput.BOTH,
) {
    fun key(id: String) = keys.firstOrNull { it.id == id }
    fun binding(keyId: String, code: String) = bindings.firstOrNull { it.keyId == keyId && it.code == code }
}

/** The phone's toggles and flows, so the watch can offer them. */
@Serializable
data class PhoneInfo(val toggles: List<Pair<String, String>> = emptyList(), val flows: List<String> = emptyList())

@Serializable
data class WatchApp(val pkg: String, val label: String)

/** Watch → phone. */
@Serializable
data class PhoneRequest(val type: WatchActionType, val arg: String = "", val id: String = UUID.randomUUID().toString(), val at: Long = System.currentTimeMillis())

/** Phone → watch: the answer to a [PhoneRequest] with the same [id]. Empty [text] = done, nothing to show. */
@Serializable
data class PhoneReply(val id: String = "", val text: String = "", val failed: Boolean = false)

/** Press codes: S = short, L = long. */
object WatchCodes {
    const val MAX = 8
    val standard = listOf("S" to "Single press", "SS" to "Double press", "SSS" to "Triple press", "L" to "Long press", "SL" to "Short, then long")
    fun show(code: String) = code.map { if (it == 'L') "▬" else "•" }.joinToString(" ")
    fun label(code: String) = standard.firstOrNull { it.first == code }?.second ?: show(code)
}

/** Button input sources on the watch. */
object WatchInput {
    const val BOTH = "both"
    const val SHIZUKU = "shizuku"
    const val ACCESSIBILITY = "accessibility"
    val all = listOf(SHIZUKU to "Shizuku only", ACCESSIBILITY to "Accessibility only", BOTH to "Both")
    fun label(v: String) = all.firstOrNull { it.first == v }?.second ?: "Both"
}
