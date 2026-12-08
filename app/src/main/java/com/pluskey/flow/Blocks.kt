package com.pluskey.flow

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.SearchManager
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.SmsManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.pluskey.R
import com.pluskey.model.Action
import com.pluskey.model.Block
import com.pluskey.model.HapticStyle
import com.pluskey.model.Store
import com.pluskey.service.Haptics
import com.pluskey.service.MediaListener
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

enum class Kind(val label: String) { TRIGGER("When"), CONDITION("Check"), ACTION("Do") }

/** Categories, in the order they're listed. Colors tint the blocks in the editor. */
enum class Cat(val label: String, val color: Long, val icon: Int) {
    SETTINGS("Settings", 0xFF8E9AAF, R.drawable.ic_t_settings),
    SENSORS("Sensors", 0xFF26A69A, R.drawable.ic_t_rotate),
    MESSAGING("Messaging", 0xFF42A5F5, R.drawable.ic_t_message),
    INTERFACE("Interface", 0xFFAB47BC, R.drawable.ic_t_monitor),
    GENERAL("General", 0xFF90A4AE, R.drawable.ic_t_code),
    FLOW("Flow control", 0xFFFFA726, R.drawable.ic_t_flow),
    FILES("Files and storage", 0xFFA1887F, R.drawable.ic_t_download),
    TIME("Date and time", 0xFFEC407A, R.drawable.ic_t_timer),
    CONTENT("Content", 0xFF7986CB, R.drawable.ic_t_link),
    CONNECTIVITY("Connectivity", 0xFF29B6F6, R.drawable.ic_t_wifi),
    CONCURRENCY("Concurrency", 0xFFFF7043, R.drawable.ic_t_sync),
    SOUND("Camera and sound", 0xFFEF5350, R.drawable.ic_t_camera),
    POWER("Battery and power", 0xFF66BB6A, R.drawable.ic_t_battery),
    APPS("Apps", 0xFFFFCA28, R.drawable.ic_t_home),
}

enum class PT { TEXT, CODE, NUMBER, BOOL, CHOICE, APP, TOGGLE, FLOW, TIME, DAYS, ACTION }

data class Param(
    val key: String,
    val label: String,
    val type: PT = PT.TEXT,
    val def: String = "",
    val options: List<Pair<String, String>> = emptyList(),
    val hint: String = "",
)

/** How a block holds other blocks. */
enum class Holds { NONE, IF, LOOP, WHILE, WAIT, BRANCHES, ASK }

class BlockDef(
    val id: String,
    val label: String,
    val cat: Cat,
    val kind: Kind,
    val params: List<Param>,
    val desc: String,
    val holds: Holds = Holds.NONE,
    /** Runtime permission the block needs (asked when it's added). */
    val permission: String? = null,
    val run: (suspend Run.(Block) -> Unit)? = null,
    val test: (suspend Run.(Block) -> Boolean)? = null,
    val match: ((Block, Map<String, String>) -> Boolean)? = null,
)

object Blocks {
    private val defs = LinkedHashMap<String, BlockDef>()
    operator fun get(id: String) = defs[id]
    val all: Collection<BlockDef> get() = defs.values
    fun param(type: String, key: String) = defs[type]?.params?.firstOrNull { it.key == key }

    private val json = Json { ignoreUnknownKeys = true }
    fun encodeAction(a: Action) = json.encodeToString(Action.serializer(), a)
    fun decodeAction(s: String) = runCatching { json.decodeFromString(Action.serializer(), s) }.getOrNull()

    // ---------- definition helpers ----------

    private fun trig(id: String, label: String, cat: Cat, vararg ps: Param, desc: String = "", permission: String? = null,
                     match: ((Block, Map<String, String>) -> Boolean)? = null) {
        defs[id] = BlockDef(id, label, cat, Kind.TRIGGER, ps.toList(), desc, permission = permission, match = match)
    }

    private fun cond(id: String, label: String, cat: Cat, vararg ps: Param, desc: String = "", test: suspend Run.(Block) -> Boolean) {
        defs[id] = BlockDef(id, label, cat, Kind.CONDITION, ps.toList(), desc, test = test)
    }

    private fun act(id: String, label: String, cat: Cat, vararg ps: Param, desc: String = "", holds: Holds = Holds.NONE,
                    permission: String? = null, run: suspend Run.(Block) -> Unit) {
        defs[id] = BlockDef(id, label, cat, Kind.ACTION, ps.toList(), desc, holds, permission, run = run)
    }

    private fun text(key: String, label: String, def: String = "", hint: String = "") = Param(key, label, PT.TEXT, def, hint = hint)
    private fun code(key: String, label: String, def: String = "", hint: String = "") = Param(key, label, PT.CODE, def, hint = hint)
    private fun num(key: String, label: String, def: String = "", hint: String = "") = Param(key, label, PT.NUMBER, def, hint = hint)
    private fun bool(key: String, label: String, def: Boolean = false) = Param(key, label, PT.BOOL, if (def) "1" else "0")
    private fun choice(key: String, label: String, vararg o: Pair<String, String>, def: String = o.first().first) =
        Param(key, label, PT.CHOICE, def, o.toList())
    private fun app(label: String = "App", hint: String = "") = Param("app", label, PT.APP, hint = hint)
    private fun saveTo(def: String) = text("var", "Save to variable", def, "Use it later as {$def}")

    private val SWITCH = arrayOf("on" to "Turn on", "off" to "Turn off", "flip" to "Switch")
    private fun state(label: String = "Action") = choice("state", label, *SWITCH)
    private val NS = arrayOf("system" to "System", "secure" to "Secure", "global" to "Global")

    private fun stateMatch(b: Block, d: Map<String, String>) = (b.p["state"] ?: "any").let { it == "any" || it == d["state"] }
    private fun appMatch(b: Block, d: Map<String, String>) = b.p["app"].isNullOrBlank() || b.p["app"] == d["app"]

    /** Shell on/off block that can also flip by reading the current state. */
    private fun shellSwitch(id: String, label: String, cat: Cat, on: String, off: String, status: String, isOn: (String) -> Boolean) =
        act(id, label, cat, state(), desc = "Through Shizuku") { b ->
            val turnOn = when (raw(b, "state")) { "on" -> true; "off" -> false; else -> !isOn(sh(status).output.trim()) }
            sh(if (turnOn) on else off)
        }

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun Run.toggle(b: Block) = Store.current.toggles.firstOrNull { it.id == raw(b, "toggle") } ?: throw Fail("pick a toggle")

    private fun Run.startActivity(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val s = com.pluskey.service.KeyService.instance
        if (s != null) s.startIntent(i) else ctx.startActivity(i)
    }

    private fun Run.audio() = ctx.getSystemService(AudioManager::class.java)

    private fun Run.mediaKey(code: Int) {
        val am = audio()
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun minutesOf(hhmm: String): Int? {
        val p = hhmm.trim().split(':')
        val h = p.getOrNull(0)?.toIntOrNull() ?: return null
        return h * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    private fun todayDigit(): String = ((Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1).toString()

    private fun fmt(x: Double) = if (x == Math.floor(x) && !x.isInfinite() && kotlin.math.abs(x) < 1e15) x.toLong().toString() else x.toString()

    // ---------- screen reading (accessibility) ----------

    private fun Run.findText(text: String): AccessibilityNodeInfo? {
        val needle = text.lowercase()
        if (needle.isEmpty()) return null
        fun walk(n: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 60) return null
            val t = (n.text?.toString() ?: "") + "\n" + (n.contentDescription?.toString() ?: "")
            if (n.isVisibleToUser && t.lowercase().contains(needle)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> walk(c, depth + 1)?.let { return it } }
            return null
        }
        for (w in svc.windows) { w.root?.let { r -> walk(r, 0)?.let { return it } } }
        return null
    }

    private fun Run.clickNode(n: AccessibilityNodeInfo, long: Boolean) {
        var c: AccessibilityNodeInfo? = n
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        while (c != null) {
            if ((if (long) c.isLongClickable else c.isClickable) && c.performAction(action)) return
            c = c.parent
        }
        val r = android.graphics.Rect().also(n::getBoundsInScreen)
        if (long) svc.swipe(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 650)
        else svc.tap(r.exactCenterX(), r.exactCenterY())
    }

    // ---------- flashlight ----------

    private var torchOn = false
    private var torchWatching = false
    private fun Run.torchId(): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull {
            val ch = cm.getCameraCharacteristics(it)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: throw Fail("no flashlight")
        watchTorch(cm, id)
        return id
    }

    private fun Run.torch(want: String) {
        val id = torchId()
        com.pluskey.service.Torch.set(ctx, id, when (want) { "on" -> true; "off" -> false; else -> !torchOn })
    }

    private fun watchTorch(cm: CameraManager, id: String) {
        if (torchWatching) return
        torchWatching = true
        cm.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == id) torchOn = enabled }
        }, null)
    }

    // ---------- text to speech ----------

    private suspend fun Run.speak(text: String) {
        var tts: TextToSpeech? = null
        try {
            val ok = withTimeoutOrNull(5000) {
                suspendCancellableCoroutine { c -> tts = TextToSpeech(ctx) { s -> if (c.isActive) c.resume(s == TextToSpeech.SUCCESS) } }
            } == true
            if (!ok) throw Fail("text to speech isn't available")
            val t = tts!!
            withTimeoutOrNull(60_000) {
                suspendCancellableCoroutine { c ->
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { if (c.isActive) c.resume(Unit) }
                        @Deprecated("old api") override fun onError(id: String?) { if (c.isActive) c.resume(Unit) }
                    })
                    t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pk")
                    c.invokeOnCancellation { t.stop() }
                }
            }
        } finally {
            tts?.shutdown()
        }
    }

    init {
        // =========================== SETTINGS ===========================
        trig("t_setting", "Setting changes", Cat.SETTINGS,
            choice("ns", "Table", *NS), text("key", "Setting name", hint = "e.g. screen_brightness"),
            text("value", "Only when it becomes (optional)"),
            desc = "Fires when an Android setting changes. {value} holds the new value.",
            match = { b, d -> b.p["ns"].orEmpty().ifEmpty { "system" } == d["ns"] && b.p["key"]?.trim() == d["key"] &&
                (b.p["value"].isNullOrBlank() || b.p["value"]!!.trim() == d["value"]) })
        trig("t_toggle", "PlusKey toggle switched", Cat.SETTINGS,
            Param("toggle", "Toggle", PT.TOGGLE), choice("state", "When it turns", "any" to "Either way", "on" to "On", "off" to "Off"),
            desc = "One of your toggles changed (from the app, a tile or a flow).",
            match = { b, d -> b.p["toggle"] == d["toggle"] && stateMatch(b, d) })
        trig("t_dnd", "Do Not Disturb changes", Cat.SETTINGS,
            choice("state", "When it turns", "any" to "Either way", "on" to "On", "off" to "Off"), match = ::stateMatch)

        cond("c_setting", "Setting is", Cat.SETTINGS, choice("ns", "Table", *NS), text("key", "Setting name"),
            choice("op", "Compare", "eq" to "Equals", "ne" to "Doesn't equal", "has" to "Contains", "gt" to "Greater than", "lt" to "Less than"),
            text("value", "Value")) { b ->
            compare(Watchers.readSetting(ctx, raw(b, "ns"), s(b, "key").trim()) ?: "", raw(b, "op"), s(b, "value"))
        }
        cond("c_toggle", "Toggle is on", Cat.SETTINGS, Param("toggle", "Toggle", PT.TOGGLE),
            text("value", "Or value equals (options toggles)")) { b ->
            val t = toggle(b)
            if (t.isCycle) Toggles.valueOf(t) == s(b, "value").trim() else { Toggles.refresh(t); Toggles.isOn(t) }
        }
        cond("c_dnd", "Do Not Disturb is on", Cat.SETTINGS) {
            ctx.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        }
        cond("c_dark", "Dark mode is on", Cat.SETTINGS) {
            (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ||
                ctx.getSystemService(UiModeManager::class.java).nightMode == UiModeManager.MODE_NIGHT_YES
        }

        act("a_setting", "Change a setting", Cat.SETTINGS, choice("ns", "Table", *NS), text("key", "Setting name"), text("value", "New value"),
            desc = "settings put … through Shizuku") { b ->
            sh("settings put ${raw(b, "ns")} ${q(s(b, "key").trim())} ${q(s(b, "value"))}")
        }
        act("a_toggle", "Set a PlusKey toggle", Cat.SETTINGS, Param("toggle", "Toggle", PT.TOGGLE),
            choice("state", "Action", *SWITCH, "value" to "Set option"), text("value", "Option (for Set option)")) { b ->
            val t = toggle(b)
            val r = when (raw(b, "state")) {
                "on" -> Toggles.set(ctx, t, true)
                "off" -> Toggles.set(ctx, t, false)
                "value" -> Toggles.setValue(ctx, t, s(b, "value").trim())
                else -> Toggles.flip(ctx, t)
            }
            if (!r.ok) throw Fail(r.output)
        }
        act("a_brightness", "Screen brightness", Cat.SETTINGS,
            choice("mode", "Mode", "level" to "Level", "auto" to "Automatic"), num("level", "Level (0–100 %)", "50")) { b ->
            if (raw(b, "mode") == "auto") sh("settings put system screen_brightness_mode 1")
            else {
                val v = (d(b, "level").coerceIn(0.0, 100.0) / 100.0)
                sh("settings put system screen_brightness_mode 0; cmd display set-brightness $v 2>/dev/null || settings put system screen_brightness ${(v * 254 + 1).toInt()}")
            }
        }
        act("a_timeout", "Screen timeout", Cat.SETTINGS, num("sec", "Seconds", "60")) { b ->
            sh("settings put system screen_off_timeout ${(d(b, "sec") * 1000).toLong().coerceAtLeast(5000)}")
        }
        shellSwitch("a_dark", "Dark mode", Cat.SETTINGS, "cmd uimode night yes", "cmd uimode night no", "cmd uimode night") { it.contains("yes") }
        shellSwitch("a_dnd", "Do Not Disturb", Cat.SETTINGS, "cmd notification set_dnd priority", "cmd notification set_dnd off",
            "settings get global zen_mode") { it.isNotEmpty() && it != "0" }
        shellSwitch("a_rotate", "Auto-rotate", Cat.SETTINGS, "settings put system accelerometer_rotation 1",
            "settings put system accelerometer_rotation 0", "settings get system accelerometer_rotation") { it == "1" }
        act("a_animations", "Animation speed", Cat.SETTINGS,
            choice("scale", "Speed", "0" to "Off", "0.5" to "Fast (0.5×)", "1" to "Normal (1×)")) { b ->
            val v = raw(b, "scale")
            sh("settings put global window_animation_scale $v; settings put global transition_animation_scale $v; settings put global animator_duration_scale $v")
        }

        // =========================== SENSORS ===========================
        trig("t_shake", "Phone shaken", Cat.SENSORS, choice("sensitivity", "Sensitivity", "medium" to "Medium", "low" to "Low", "high" to "High"),
            desc = "A few quick shakes. Works while the screen is on (and often off).")
        trig("t_flip", "Phone flipped", Cat.SENSORS, choice("state", "When placed", "down" to "Face down", "up" to "Face up"), match = ::stateMatch)
        trig("t_proximity", "Proximity sensor", Cat.SENSORS, choice("state", "When", "near" to "Covered", "far" to "Uncovered"), match = ::stateMatch)
        trig("t_light", "Light level", Cat.SENSORS, choice("dir", "When it", "below" to "Drops below", "above" to "Rises above"),
            num("lux", "Lux", "10"), desc = "Ambient light sensor, in lux (dark room ≈ 10, office ≈ 400).",
            match = { b, d ->
                val x = b.p["lux"]?.toFloatOrNull() ?: 10f
                val prev = d["prev"]?.toFloatOrNull() ?: return@trig false
                val now = d["lux"]?.toFloatOrNull() ?: return@trig false
                if (b.p["dir"] == "above") prev <= x && now > x else prev >= x && now < x
            })

        cond("c_orientation", "Phone position", Cat.SENSORS, choice("state", "Is", "down" to "Face down", "up" to "Face up", "upright" to "Upright")) { b ->
            val v = Watchers.readSensor(ctx, Sensor.TYPE_ACCELEROMETER) ?: throw Fail("no accelerometer")
            when (raw(b, "state")) { "down" -> v[2] < -8f; "up" -> v[2] > 8f; else -> v[1] > 6f }
        }
        cond("c_proximity", "Proximity covered", Cat.SENSORS) {
            val v = Watchers.readSensor(ctx, Sensor.TYPE_PROXIMITY) ?: throw Fail("no proximity sensor")
            v[0] < Watchers.proximityMax(ctx)
        }
        cond("c_light", "Light level", Cat.SENSORS, choice("op", "Is", "lt" to "Below", "gt" to "Above"), num("lux", "Lux", "10")) { b ->
            val v = Watchers.readSensor(ctx, Sensor.TYPE_LIGHT) ?: throw Fail("no light sensor")
            if (raw(b, "op") == "gt") v[0] > d(b, "lux") else v[0] < d(b, "lux")
        }
        act("a_sensor", "Read a sensor", Cat.SENSORS,
            choice("sensor", "Sensor", "light" to "Light (lux)", "proximity" to "Proximity (cm)", "pressure" to "Air pressure (hPa)", "tilt" to "Tilt (x, y, z)"),
            saveTo("sensor")) { b ->
            val type = when (raw(b, "sensor")) {
                "light" -> Sensor.TYPE_LIGHT; "proximity" -> Sensor.TYPE_PROXIMITY; "pressure" -> Sensor.TYPE_PRESSURE; else -> Sensor.TYPE_ACCELEROMETER
            }
            val v = Watchers.readSensor(ctx, type) ?: throw Fail("sensor not available")
            set(s(b, "var"), if (type == Sensor.TYPE_ACCELEROMETER) v.joinToString(", ") { "%.1f".format(Locale.US, it) } else "%.1f".format(Locale.US, v[0]))
        }

        // =========================== MESSAGING ===========================
        trig("t_notification", "Notification posted", Cat.MESSAGING, app("From app (optional)"),
            text("text", "Text contains (optional)"),
            desc = "Needs media access (notification access). Gives {notif_app}, {notif_title}, {notif_text}.",
            match = { b, d ->
                (b.p["app"].isNullOrBlank() || b.p["app"] == d["notif_app"]) &&
                    (b.p["text"].isNullOrBlank() || ((d["notif_title"] ?: "") + " " + (d["notif_text"] ?: "")).contains(b.p["text"]!!, ignoreCase = true))
            })

        cond("c_notification", "Notification showing", Cat.MESSAGING, app("From app (optional)"), text("text", "Text contains (optional)")) { b ->
            val l = MediaListener.instance ?: throw Fail("turn on media access")
            val pkg = raw(b, "app"); val txt = s(b, "text")
            l.activeNotifications.any { n ->
                (pkg.isBlank() || n.packageName == pkg) && (txt.isBlank() ||
                    ((n.notification.extras.getCharSequence(Notification.EXTRA_TITLE) ?: "").toString() + " " +
                        (n.notification.extras.getCharSequence(Notification.EXTRA_TEXT) ?: "")).contains(txt, ignoreCase = true))
            }
        }

        act("a_notify", "Show a notification", Cat.MESSAGING, text("title", "Title", "PlusKey"), text("text", "Text"),
            bool("silent", "Silent"), permission = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null) { b ->
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val silent = flag(b, "silent")
            val ch = if (silent) "flows_quiet" else "flows"
            nm.createNotificationChannel(NotificationChannel(ch, if (silent) "Flow messages (silent)" else "Flow messages",
                if (silent) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH))
            nm.notify(b.id.hashCode(), Notification.Builder(ctx, ch).setSmallIcon(R.drawable.ic_t_flow)
                .setContentTitle(s(b, "title")).setContentText(s(b, "text"))
                .setStyle(Notification.BigTextStyle().bigText(s(b, "text"))).setAutoCancel(true).build())
        }
        act("a_toast", "Show a short message", Cat.MESSAGING, text("text", "Message")) { b ->
            Toast.makeText(ctx, s(b, "text"), Toast.LENGTH_SHORT).show()
        }
        act("a_sms", "Send a text message (SMS)", Cat.MESSAGING, text("to", "Phone number"), text("text", "Message"),
            permission = Manifest.permission.SEND_SMS) { b ->
            val sms = ctx.getSystemService(SmsManager::class.java)
            val parts = sms.divideMessage(s(b, "text"))
            sms.sendMultipartTextMessage(s(b, "to").trim(), null, parts, null, null)
        }
        act("a_read_notif", "Read a notification", Cat.MESSAGING, app("From app (optional)"),
            text("pattern", "Find (regular expression, optional)", hint = "e.g. \\b\\d{6}\\b for a 6-digit code"),
            desc = "Newest matching notification into {notif_app}, {notif_title}, {notif_text}; a pattern match goes to {found}.") { b ->
            val l = MediaListener.instance ?: throw Fail("turn on media access")
            val pkg = raw(b, "app")
            val n = l.activeNotifications.filter { pkg.isBlank() || it.packageName == pkg }.maxByOrNull { it.postTime }
            val x = n?.notification?.extras
            vars["notif_app"] = n?.packageName ?: ""
            vars["notif_title"] = x?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            vars["notif_text"] = (x?.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x?.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
            val pat = s(b, "pattern")
            if (pat.isNotBlank()) {
                val re = runCatching { Regex(pat) }.getOrElse { throw Fail("bad pattern") }
                val m = re.find(vars["notif_title"] + "\n" + vars["notif_text"])
                vars["found"] = m?.let { it.groupValues.getOrNull(1)?.takeIf { g -> g.isNotEmpty() } ?: it.value } ?: ""
            }
        }
        act("a_dismiss", "Clear notifications", Cat.MESSAGING, app("From app (empty = all)")) { b ->
            val l = MediaListener.instance ?: throw Fail("turn on media access")
            val pkg = raw(b, "app")
            if (pkg.isBlank()) l.cancelAllNotifications()
            else l.activeNotifications.filter { it.packageName == pkg && it.isClearable }.forEach { l.cancelNotification(it.key) }
        }

        // =========================== INTERFACE ===========================
        trig("t_screen", "Screen on / off", Cat.INTERFACE,
            choice("state", "When the screen", "on" to "Turns on", "off" to "Turns off", "unlocked" to "Is unlocked"), match = ::stateMatch)
        cond("c_screen", "Screen is on", Cat.INTERFACE) { ctx.getSystemService(PowerManager::class.java).isInteractive }
        cond("c_locked", "Phone is locked", Cat.INTERFACE) { ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked }

        act("a_tap", "Tap the screen", Cat.INTERFACE, num("x", "X (px)", "540"), num("y", "Y (px)", "1200"),
            desc = "Tip: Developer options → Pointer location shows coordinates.") { b -> svc.tap(d(b, "x").toFloat(), d(b, "y").toFloat()) }
        act("a_long_press", "Long-press the screen", Cat.INTERFACE, num("x", "X (px)", "540"), num("y", "Y (px)", "1200"), num("ms", "Hold for ms", "700")) { b ->
            val x = d(b, "x").toFloat(); val y = d(b, "y").toFloat()
            svc.swipe(x, y, x, y, i(b, "ms").toLong().coerceIn(100, 5000))
        }
        act("a_swipe", "Swipe", Cat.INTERFACE, num("x1", "From X", "540"), num("y1", "From Y", "1800"),
            num("x2", "To X", "540"), num("y2", "To Y", "600"), num("ms", "Duration ms", "250")) { b ->
            svc.swipe(d(b, "x1").toFloat(), d(b, "y1").toFloat(), d(b, "x2").toFloat(), d(b, "y2").toFloat(), i(b, "ms").toLong().coerceIn(20, 5000))
        }
        act("a_click_text", "Tap text on screen", Cat.INTERFACE, text("text", "Text or label"), bool("long", "Long press"),
            num("wait", "Wait for it up to (s)", "3"), desc = "Finds a button or text by what it says and taps it.") { b ->
            val t = s(b, "text")
            var node: AccessibilityNodeInfo? = null
            waitFor((d(b, "wait") * 1000).toLong().coerceAtLeast(1)) { node = findText(t); node != null }
            clickNode(node ?: throw Fail("\"$t\" isn't on screen"), flag(b, "long"))
        }
        act("a_global", "System button", Cat.INTERFACE, choice("what", "Press",
            "back" to "Back", "home" to "Home", "recents" to "Recent apps", "notifications" to "Notification shade",
            "quick" to "Quick Settings", "power" to "Power menu", "split" to "Split screen", "dismiss" to "Close shade")) { b ->
            svc.performGlobalAction(when (raw(b, "what")) {
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                "quick" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                "power" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
                "split" -> AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
                "dismiss" -> AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE
                else -> AccessibilityService.GLOBAL_ACTION_BACK
            })
        }
        act("a_type", "Type text", Cat.INTERFACE, text("text", "Text"), desc = "Types into the focused text box.") { b ->
            sh("input text " + q(s(b, "text").replace(" ", "%s")))
        }
        act("a_key", "Press a key", Cat.INTERFACE, text("key", "Key", "ENTER", "ENTER, TAB, DPAD_DOWN, MEDIA_NEXT or a number")) { b ->
            val k = s(b, "key").trim().uppercase().let { if (it.toIntOrNull() != null || it.startsWith("KEYCODE_")) it else "KEYCODE_$it" }
            sh("input keyevent $k")
        }

        // =========================== GENERAL ===========================
        trig("t_boot", "Phone started", Cat.GENERAL, desc = "After a reboot.")
        trig("t_key", "Plus Key pressed", Cat.GENERAL,
            choice("gesture", "Press", *com.pluskey.model.Gesture.entries.filter { !it.pattern }.map { it.name to it.label }.toTypedArray()),
            choice("state", "Only when", "any" to "Any time", "off" to "Screen off", "locked" to "Lock screen", "unlocked" to "Unlocked"),
            desc = "Runs the flow on that press. If the press also has a rule on the Plus Key page, both happen.",
            match = { b, d -> (b.p["gesture"] ?: "SINGLE") == d["gesture"] && (b.p["state"] ?: "any").let { it == "any" || it == d["state"] } })
        act("f_ask", "Ask me", Cat.GENERAL, text("q", "Question", "Continue?"), text("yes", "First button", "Yes"), text("no", "Second button", "No"),
            num("timeout", "Give up after (s)", "30"), holds = Holds.ASK,
            desc = "Pops up a question with two buttons and runs the matching branch. {answer} gets the button text (empty if ignored).") { b ->
            val yes = s(b, "yes"); val no = s(b, "no")
            val pick = com.pluskey.ui.ChoiceActivity.ask(ctx, s(b, "q"), listOf(yes, no), (d(b, "timeout") * 1000).toLong().coerceAtLeast(3000))
            vars["answer"] = when (pick) { 0 -> yes; 1 -> no; else -> "" }
            when (pick) { 0 -> steps(b.then); 1 -> steps(b.otherwise) }
        }
        act("a_shell", "Run shell command", Cat.GENERAL, code("cmd", "Command"), saveTo("output"),
            desc = "Runs through Shizuku as the shell user. Output goes to the variable, success to {ok}.") { b ->
            val r = sh(s(b, "cmd"))
            set(s(b, "var"), r.output)
        }
        act("a_set_var", "Set a variable", Cat.GENERAL, text("name", "Name", "x"), text("value", "Value", hint = "Can use {other} variables"),
            bool("keep", "Keep after the flow ends")) { b ->
            val name = s(b, "name").trim()
            val v = s(b, "value")
            set(name, v)
            if (flag(b, "keep")) FlowEngine.setGlobal(name, v)
        }
        act("a_math", "Calculate", Cat.GENERAL, text("a", "Number", "{x}"),
            choice("op", "Operation", "+" to "+", "-" to "−", "*" to "×", "/" to "÷", "%" to "Remainder", "min" to "Min", "max" to "Max"),
            text("b", "Number", "1"), text("var", "Save to variable", "x")) { b ->
            val x = s(b, "a").trim().toDoubleOrNull() ?: 0.0
            val y = s(b, "b").trim().toDoubleOrNull() ?: 0.0
            val r = when (raw(b, "op")) { "-" -> x - y; "*" -> x * y; "/" -> if (y == 0.0) 0.0 else x / y; "%" -> if (y == 0.0) 0.0 else x % y
                "min" -> minOf(x, y); "max" -> maxOf(x, y); else -> x + y }
            set(s(b, "var"), fmt(r))
        }
        cond("c_var", "Compare values", Cat.GENERAL, text("a", "Value", "{x}"),
            choice("op", "Is", "eq" to "Equal to", "ne" to "Not equal to", "has" to "Containing", "gt" to "Greater than", "lt" to "Less than", "empty" to "Empty"),
            text("b", "Value")) { b -> compare(s(b, "a"), raw(b, "op"), s(b, "b")) }
        cond("c_shell", "Shell command check", Cat.GENERAL, code("cmd", "Command"), text("text", "Output contains (empty = succeeds)")) { b ->
            val r = sh(s(b, "cmd"))
            val t = s(b, "text")
            if (t.isEmpty()) r.ok else r.output.contains(t, ignoreCase = true)
        }
        act("a_log", "Write to activity log", Cat.GENERAL, text("text", "Message")) { b -> log(s(b, "text")) }
        act("a_vibrate", "Vibrate", Cat.GENERAL,
            choice("style", "Style", *HapticStyle.entries.map { it.name to it.label }.toTypedArray(), def = HapticStyle.CLICK.name),
            num("strength", "Strength %", "80"), num("ms", "Length ms (Buzz)", "200")) { b ->
            Haptics.play(ctx, HapticStyle.valueOf(raw(b, "style")), i(b, "strength"), i(b, "ms"))
        }
        act("a_key_action", "PlusKey action", Cat.GENERAL, Param("action", "Action", PT.ACTION),
            desc = "Anything a Plus Key press can do: smart play / pause, Spotify, flashlight…") { b ->
            svc.run(decodeAction(raw(b, "action")) ?: throw Fail("pick an action"))
        }
        act("a_run_flow", "Run another flow", Cat.GENERAL, Param("flow", "Flow", PT.FLOW), bool("wait", "Wait for it to finish", true)) { b ->
            val f = Store.current.flows.firstOrNull { it.id == raw(b, "flow") } ?: throw Fail("pick a flow")
            if (f.id == flow.id) throw Fail("a flow can't run itself")
            if (flag(b, "wait")) FlowEngine.runInline(f, vars) else FlowEngine.start(f, mapOf("trigger" to flow.name), manual = false)
        }

        // =========================== FLOW CONTROL ===========================
        act("f_if", "If", Cat.FLOW, choice("mode", "Needs", "all" to "All conditions", "any" to "Any condition"), holds = Holds.IF,
            desc = "Runs Then if the conditions hold, Else if not.") { b ->
            if (test(b.cond, raw(b, "mode") == "any")) steps(b.then) else steps(b.otherwise)
        }
        act("f_wait", "Delay", Cat.FLOW, num("sec", "How long", "1", "Decimals are fine, e.g. 0.25"),
            choice("unit", "Unit", "s" to "Seconds", "ms" to "Milliseconds", "min" to "Minutes", "h" to "Hours", def = "s"),
            desc = "Wait / pause for a set time, then carry on.") { b ->
            val mult = when (raw(b, "unit")) { "ms" -> 1.0; "min" -> 60_000.0; "h" -> 3_600_000.0; else -> 1000.0 }
            delay((d(b, "sec") * mult).toLong().coerceAtLeast(0))
        }
        act("f_wait_until", "Wait until", Cat.FLOW, choice("mode", "Needs", "all" to "All conditions", "any" to "Any condition"),
            num("timeout", "Give up after (s, 0 = never)", "60"), holds = Holds.WAIT,
            desc = "Pauses until the conditions hold. {timed_out} is yes if it gave up.") { b ->
            val ok = waitFor((d(b, "timeout") * 1000).toLong()) { test(b.cond, raw(b, "mode") == "any") }
            vars["timed_out"] = if (ok) "no" else "yes"
        }
        act("f_repeat", "Repeat", Cat.FLOW, num("times", "Times", "3"), holds = Holds.LOOP, desc = "{i} counts 1, 2, 3…") { b ->
            for (n in 1..i(b, "times").coerceIn(0, 100_000)) { vars["i"] = "$n"; steps(b.then); kotlinx.coroutines.yield() }
        }
        act("f_while", "Repeat while", Cat.FLOW, choice("mode", "Needs", "all" to "All conditions", "any" to "Any condition"),
            num("max", "At most (times)", "100"), num("pause", "Pause between (s)", "0.5"), holds = Holds.WHILE) { b ->
            var n = 0
            while (n < i(b, "max").coerceIn(1, 100_000) && test(b.cond, raw(b, "mode") == "any")) {
                n++; vars["i"] = "$n"; steps(b.then)
                delay((d(b, "pause") * 1000).toLong().coerceAtLeast(10))
            }
        }
        act("f_stop", "Stop this flow", Cat.FLOW) { throw StopFlow() }

        // =========================== FILES ===========================
        act("a_file_write", "Write a file", Cat.FILES, text("path", "File", "/sdcard/Download/pluskey.txt"), code("text", "Text"),
            bool("append", "Add to the end instead of replacing")) { b ->
            sh("printf '%s\\n' ${q(s(b, "text"))} ${if (flag(b, "append")) ">>" else ">"} ${q(s(b, "path").trim())}")
        }
        act("a_file_read", "Read a file", Cat.FILES, text("path", "File", "/sdcard/Download/pluskey.txt"), saveTo("file")) { b ->
            val r = sh("cat ${q(s(b, "path").trim())}")
            if (!r.ok) throw Fail(r.output)
            set(s(b, "var"), r.output)
        }
        act("a_file_delete", "Delete a file or folder", Cat.FILES, text("path", "Path")) { b ->
            val p = s(b, "path").trim()
            if (p.length < 6 || p in setOf("/sdcard", "/sdcard/", "/storage/emulated/0", "/storage/emulated/0/")) throw Fail("refusing to delete $p")
            sh("rm -rf ${q(p)}")
        }
        act("a_file_copy", "Copy or move a file", Cat.FILES, text("from", "From"), text("to", "To"), bool("move", "Move instead of copy")) { b ->
            sh("${if (flag(b, "move")) "mv" else "cp -r"} ${q(s(b, "from").trim())} ${q(s(b, "to").trim())}")
        }
        act("a_mkdir", "Make a folder", Cat.FILES, text("path", "Folder", "/sdcard/Download/PlusKey")) { b -> sh("mkdir -p ${q(s(b, "path").trim())}") }
        act("a_list", "List a folder", Cat.FILES, text("path", "Folder", "/sdcard/Download"), saveTo("files")) { b ->
            set(s(b, "var"), sh("ls -1 ${q(s(b, "path").trim())}").output)
        }
        cond("c_file", "File exists", Cat.FILES, text("path", "Path")) { b -> sh("[ -e ${q(s(b, "path").trim())} ]").ok }

        // =========================== DATE AND TIME ===========================
        trig("t_time", "Time of day", Cat.TIME, Param("time", "Time", PT.TIME, "07:00"), Param("days", "Days", PT.DAYS, "1234567"))
        trig("t_interval", "Every few minutes", Cat.TIME, num("minutes", "Every (minutes)", "15"),
            desc = "Android may delay this a little in deep sleep.")
        cond("c_time", "Time is between", Cat.TIME, Param("from", "From", PT.TIME, "22:00"), Param("to", "To", PT.TIME, "07:00")) { b ->
            val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
            val a = minutesOf(raw(b, "from")) ?: 0; val z = minutesOf(raw(b, "to")) ?: 0
            if (a <= z) now in a until z else now >= a || now < z
        }
        cond("c_alarm", "Alarm coming up", Cat.TIME, num("hours", "Within (hours)", "2"),
            desc = "Your next alarm (from the clock app) rings within this time. {next_alarm} holds its time.") { b ->
            val next = ctx.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.triggerTime ?: return@cond false
            next - System.currentTimeMillis() in 0..(d(b, "hours") * 3_600_000).toLong()
        }
        cond("c_day", "Day of the week", Cat.TIME, Param("days", "Days", PT.DAYS, "12345")) { b -> raw(b, "days").contains(todayDigit()) }
        act("a_format_time", "Get date / time", Cat.TIME, text("pattern", "Format", "EEE d MMM, HH:mm", "e.g. HH:mm, yyyy-MM-dd, EEEE"), saveTo("now")) { b ->
            set(s(b, "var"), runCatching { SimpleDateFormat(s(b, "pattern"), Locale.getDefault()).format(Date()) }.getOrElse { throw Fail("bad format") })
        }
        act("a_wait_time", "Wait until a time", Cat.TIME, Param("time", "Time", PT.TIME, "07:00")) { b ->
            val m = minutesOf(s(b, "time")) ?: throw Fail("bad time")
            val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, m / 60); set(Calendar.MINUTE, m % 60); set(Calendar.SECOND, 0) }
            if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, 1)
            delay(c.timeInMillis - System.currentTimeMillis())
        }
        act("a_alarm", "Set an alarm", Cat.TIME, Param("time", "Time", PT.TIME, "07:00"), text("label", "Label")) { b ->
            val m = minutesOf(s(b, "time")) ?: throw Fail("bad time")
            startActivity(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, m / 60).putExtra(AlarmClock.EXTRA_MINUTES, m % 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, s(b, "label")).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        }
        act("a_timer", "Start a timer", Cat.TIME, num("sec", "Seconds", "300"), text("label", "Label")) { b ->
            startActivity(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, i(b, "sec"))
                .putExtra(AlarmClock.EXTRA_MESSAGE, s(b, "label")).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        }

        // =========================== CONTENT ===========================
        act("a_read_screen", "Read text on screen", Cat.CONTENT,
            text("pattern", "Find (regular expression)", "\\b\\d{4,8}\\b", "Default finds a 4–8 digit code. Use ( ) to keep just part of it."),
            saveTo("found"), desc = "Searches everything visible on screen and saves the first match.") { b ->
            val re = runCatching { Regex(s(b, "pattern")) }.getOrElse { throw Fail("bad pattern") }
            val texts = mutableListOf<String>()
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 60) return
                if (n.isVisibleToUser) { n.text?.let { texts += it.toString() }; n.contentDescription?.let { texts += it.toString() } }
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
            }
            svc.windows.forEach { w -> w.root?.let { walk(it, 0) } }
            val m = texts.firstNotNullOfOrNull { re.find(it) }
            set(s(b, "var"), m?.let { it.groupValues.getOrNull(1)?.takeIf { g -> g.isNotEmpty() } ?: it.value } ?: "")
            vars["found_any"] = if (m != null) "yes" else "no"
        }
        cond("c_text_on_screen", "Text on screen", Cat.CONTENT, text("text", "Text")) { b -> findText(s(b, "text")) != null }
        act("a_clipboard", "Copy to clipboard", Cat.CONTENT, text("text", "Text")) { b ->
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PlusKey", s(b, "text")))
        }
        act("a_open_url", "Open a link", Cat.CONTENT, text("url", "Link", "https://")) { b ->
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s(b, "url").trim())))
        }
        act("a_search", "Search the web", Cat.CONTENT, text("q", "Search for")) { b ->
            startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, s(b, "q")))
        }
        act("a_share", "Share text", Cat.CONTENT, text("text", "Text")) { b ->
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s(b, "text")), null))
        }
        act("a_http", "Web request", Cat.CONTENT, text("url", "URL", "https://"), choice("method", "Method", "GET" to "GET", "POST" to "POST"),
            code("body", "Body (POST)"), saveTo("response"), desc = "{status} gets the HTTP status code.") { b ->
            val url = s(b, "url").trim(); val method = raw(b, "method"); val body = s(b, "body")
            val (code, text) = withContext(Dispatchers.IO) {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15_000; c.readTimeout = 20_000; c.requestMethod = method
                    if (method == "POST") {
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", if (body.trimStart().startsWith("{")) "application/json" else "text/plain; charset=utf-8")
                        c.outputStream.use { it.write(body.toByteArray()) }
                    }
                    val code = c.responseCode
                    code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText().take(100_000) } ?: "")
                } finally { c.disconnect() }
            }
            vars["status"] = "$code"
            set(s(b, "var"), text)
        }

        // =========================== CONNECTIVITY ===========================
        trig("t_wifi", "Wi-Fi connection", Cat.CONNECTIVITY, choice("state", "When Wi-Fi", "connected" to "Connects", "disconnected" to "Disconnects"),
            text("name", "Network name contains (optional)", hint = "Only for connecting. Needs Shizuku."),
            desc = "Gives {ssid} when it connects.",
            match = { b, d -> stateMatch(b, d) && (b.p["name"].isNullOrBlank() || d["state"] != "connected" ||
                (d["ssid"] ?: "").contains(b.p["name"]!!.trim(), ignoreCase = true)) })
        trig("t_mobile", "Mobile data connection", Cat.CONNECTIVITY, choice("state", "When mobile data", "connected" to "Connects", "disconnected" to "Disconnects"), match = ::stateMatch)
        trig("t_internet", "Internet connection", Cat.CONNECTIVITY, choice("state", "When the internet", "online" to "Comes back", "offline" to "Drops"),
            desc = "Any network: Wi-Fi, mobile data or other.", match = ::stateMatch)
        trig("t_bt_device", "Bluetooth device", Cat.CONNECTIVITY, choice("state", "When a device", "connected" to "Connects", "disconnected" to "Disconnects"),
            text("name", "Name contains (optional)"), permission = Manifest.permission.BLUETOOTH_CONNECT,
            desc = "Gives {device}.",
            match = { b, d -> stateMatch(b, d) && (b.p["name"].isNullOrBlank() || (d["device"] ?: "").contains(b.p["name"]!!.trim(), ignoreCase = true)) })
        trig("t_airplane", "Airplane mode changes", Cat.CONNECTIVITY, choice("state", "When it turns", "any" to "Either way", "on" to "On", "off" to "Off"), match = ::stateMatch)

        fun transport(t: Int) = ctx().getSystemService(ConnectivityManager::class.java).let { cm ->
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(t) == true
        }
        cond("c_wifi", "Wi-Fi connected", Cat.CONNECTIVITY) { transport(NetworkCapabilities.TRANSPORT_WIFI) }
        cond("c_mobile", "On mobile data", Cat.CONNECTIVITY) { transport(NetworkCapabilities.TRANSPORT_CELLULAR) }
        cond("c_online", "Internet available", Cat.CONNECTIVITY) {
            ctx.getSystemService(ConnectivityManager::class.java).let { cm ->
                cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            }
        }
        cond("c_wifi_name", "Connected to Wi-Fi network", Cat.CONNECTIVITY, text("name", "Name contains"), desc = "Through Shizuku") { b ->
            val n = s(b, "name").trim()
            val w = NetInfo.wifi() ?: throw Fail("couldn't read Wi-Fi (is Shizuku running?)")
            w.ssid.isNotEmpty() && (n.isEmpty() || w.ssid.contains(n, ignoreCase = true))
        }
        cond("c_net_type", "Mobile network is", Cat.CONNECTIVITY,
            choice("type", "Type", "5G" to "5G", "4G" to "4G / LTE", "3G" to "3G", "2G" to "2G", "none" to "No service"),
            bool("orBetter", "Or better"), desc = "Through Shizuku") { b ->
            val m = NetInfo.mobile() ?: throw Fail("couldn't read the mobile network")
            val rank = listOf("none", "2G", "3G", "4G", "5G")
            if (flag(b, "orBetter")) rank.indexOf(m.type) >= rank.indexOf(raw(b, "type")) else m.type == raw(b, "type")
        }
        cond("c_roaming", "Roaming", Cat.CONNECTIVITY, desc = "Through Shizuku") { NetInfo.mobile()?.roaming == true }
        cond("c_metered", "Connection is metered", Cat.CONNECTIVITY, desc = "Mobile data or a Wi-Fi marked as metered.") {
            ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        }
        cond("c_data_saver", "Data saver is on", Cat.CONNECTIVITY) {
            ctx.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        }
        cond("c_bt", "Bluetooth is on", Cat.CONNECTIVITY) { Watchers.readSetting(ctx, "global", "bluetooth_on") == "1" }
        cond("c_airplane", "Airplane mode is on", Cat.CONNECTIVITY) { Watchers.readSetting(ctx, "global", "airplane_mode_on") == "1" }
        cond("c_hotspot", "Hotspot is on", Cat.CONNECTIVITY) { sh("@hotspot status").output.trim() == "on" }

        shellSwitch("a_wifi", "Wi-Fi", Cat.CONNECTIVITY, "svc wifi enable", "svc wifi disable", "settings get global wifi_on") { it.isNotEmpty() && it != "0" }
        shellSwitch("a_bt", "Bluetooth", Cat.CONNECTIVITY, "svc bluetooth enable", "svc bluetooth disable", "settings get global bluetooth_on") { it == "1" }
        shellSwitch("a_data", "Mobile data", Cat.CONNECTIVITY, "svc data enable", "svc data disable", "settings get global mobile_data") { it == "1" }
        shellSwitch("a_airplane", "Airplane mode", Cat.CONNECTIVITY, "cmd connectivity airplane-mode enable",
            "cmd connectivity airplane-mode disable", "settings get global airplane_mode_on") { it == "1" }
        shellSwitch("a_hotspot", "Hotspot", Cat.CONNECTIVITY, "@hotspot on", "@hotspot off", "@hotspot status") { it == "on" }
        act("a_wifi_info", "Get Wi-Fi info", Cat.CONNECTIVITY,
            desc = "Sets {ssid}, {wifi_signal} (dBm), {wifi_speed} (Mbps), {wifi_band} and {wifi_ip}. Through Shizuku.") {
            val w = NetInfo.wifi() ?: throw Fail("couldn't read Wi-Fi (is Shizuku running?)")
            set("ssid", w.ssid); set("wifi_signal", w.rssi); set("wifi_speed", w.speed); set("wifi_band", w.band); set("wifi_ip", w.ip)
        }
        act("a_mobile_info", "Get mobile network info", Cat.CONNECTIVITY,
            desc = "Sets {network_type} (5G, 4G, 3G, 2G or none), {carrier}, {roaming} (yes/no) and {signal_bars} (0–4). Through Shizuku.") {
            val m = NetInfo.mobile() ?: throw Fail("couldn't read the mobile network")
            set("network_type", m.type); set("carrier", m.carrier); set("roaming", if (m.roaming) "yes" else "no"); set("signal_bars", m.level)
        }
        act("a_wifi_connect", "Connect to Wi-Fi network", Cat.CONNECTIVITY, text("ssid", "Network name"),
            choice("sec", "Security", "wpa2" to "WPA2", "wpa3" to "WPA3", "open" to "Open"), text("pass", "Password"),
            desc = "Through Shizuku. Turns Wi-Fi on first.") { b ->
            val ssid = s(b, "ssid").trim()
            if (ssid.isEmpty()) throw Fail("enter a network name")
            val sec = raw(b, "sec")
            sh("svc wifi enable")
            val r = sh("cmd wifi connect-network ${q(ssid)} $sec" + if (sec != "open") " ${q(s(b, "pass"))}" else "")
            if (!r.ok) throw Fail(r.output.ifBlank { "couldn't connect" })
        }
        act("a_wifi_disconnect", "Disconnect from Wi-Fi", Cat.CONNECTIVITY, desc = "Stays on, just drops the network. Through Shizuku.") {
            sh("cmd wifi disconnect 2>/dev/null || (svc wifi disable; sleep 1; svc wifi enable)")
        }
        shellSwitch("a_data_saver", "Data saver", Cat.CONNECTIVITY, "cmd netpolicy set restrict-background true",
            "cmd netpolicy set restrict-background false", "cmd netpolicy get restrict-background") { it.contains("enabled") }
        act("a_private_dns", "Private DNS", Cat.CONNECTIVITY,
            choice("mode", "Mode", "off" to "Off", "opportunistic" to "Automatic", "hostname" to "Provider"),
            text("host", "Provider hostname", hint = "e.g. dns.adguard.com"), desc = "Through Shizuku") { b ->
            val mode = raw(b, "mode")
            if (mode == "hostname") {
                val h = s(b, "host").trim()
                if (h.isEmpty()) throw Fail("enter a hostname")
                sh("settings put global private_dns_specifier ${q(h)}")
            }
            sh("settings put global private_dns_mode $mode")
        }
        shellSwitch("a_nfc", "NFC", Cat.CONNECTIVITY, "svc nfc enable", "svc nfc disable", "dumpsys nfc | grep -m1 mState=") { it.contains("on") }

        // =========================== CONCURRENCY ===========================
        act("x_parallel", "Do both at once", Cat.CONCURRENCY, holds = Holds.BRANCHES,
            desc = "Runs branch A and branch B at the same time, then carries on when both are done.") { b ->
            coroutineScope { launch { steps(b.then) }; launch { steps(b.otherwise) } }
        }
        act("x_background", "In the background", Cat.CONCURRENCY, holds = Holds.LOOP,
            desc = "Starts these blocks and carries on right away without waiting for them.") { b ->
            val inner = b.then
            FlowEngine.scope.launch(kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]!!) {
                try { steps(inner) } catch (_: StopFlow) {}
            }
        }
        act("x_stop_flow", "Stop another flow", Cat.CONCURRENCY, Param("flow", "Flow", PT.FLOW)) { b ->
            val id = raw(b, "flow")
            if (id == flow.id) throw StopFlow() else FlowEngine.stop(id)
        }
        cond("x_running", "Flow is running", Cat.CONCURRENCY, Param("flow", "Flow", PT.FLOW)) { b -> raw(b, "flow") in FlowEngine.running.value }

        // =========================== CAMERA AND SOUND ===========================
        trig("t_media", "Music starts / stops", Cat.SOUND, choice("state", "When music", "playing" to "Starts playing", "stopped" to "Stops"), match = ::stateMatch)
        trig("t_headphones", "Headphones", Cat.SOUND, choice("state", "When headphones", "connected" to "Connect", "disconnected" to "Disconnect"),
            desc = "Wired, USB or Bluetooth. Gives {device}.", match = ::stateMatch)
        trig("t_ringer", "Ringer mode changes", Cat.SOUND, choice("state", "To", "any" to "Anything", "normal" to "Sound", "vibrate" to "Vibrate", "silent" to "Silent"), match = ::stateMatch)

        cond("c_music", "Music is playing", Cat.SOUND) { audio().isMusicActive }
        cond("c_headphones", "Headphones connected", Cat.SOUND) { Watchers.headphonesConnected(ctx) }
        cond("c_ringer", "Ringer mode is", Cat.SOUND, choice("state", "Mode", "normal" to "Sound", "vibrate" to "Vibrate", "silent" to "Silent")) { b ->
            audio().ringerMode == when (raw(b, "state")) { "silent" -> AudioManager.RINGER_MODE_SILENT; "vibrate" -> AudioManager.RINGER_MODE_VIBRATE; else -> AudioManager.RINGER_MODE_NORMAL }
        }
        cond("c_torch", "Flashlight is on", Cat.SOUND) {
            if (!torchWatching) { torchId(); delay(150) } // the first callback reports the current state
            torchOn
        }

        act("a_media", "Media control", Cat.SOUND, choice("what", "Press", "toggle" to "Play / pause", "play" to "Play", "pause" to "Pause",
            "next" to "Next", "previous" to "Previous", "stop" to "Stop")) { b ->
            mediaKey(when (raw(b, "what")) {
                "play" -> KeyEvent.KEYCODE_MEDIA_PLAY; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "stop" -> KeyEvent.KEYCODE_MEDIA_STOP; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            })
        }
        act("a_smart_media", "Smart play / pause", Cat.SOUND, desc = "Same as the Plus Key preset: resumes the last player, or starts your music app.") {
            svc.run(Action(com.pluskey.model.ActionType.SMART_MEDIA))
        }
        act("a_volume", "Set volume", Cat.SOUND, choice("stream", "Volume", "music" to "Media", "ring" to "Ring", "notification" to "Notifications", "alarm" to "Alarm"),
            num("level", "Level (0–100 %)", "50"), bool("ui", "Show the volume slider")) { b ->
            val st = when (raw(b, "stream")) { "ring" -> AudioManager.STREAM_RING; "notification" -> AudioManager.STREAM_NOTIFICATION; "alarm" -> AudioManager.STREAM_ALARM; else -> AudioManager.STREAM_MUSIC }
            val am = audio()
            val max = am.getStreamMaxVolume(st); val min = am.getStreamMinVolume(st)
            val v = (min + (max - min) * d(b, "level").coerceIn(0.0, 100.0) / 100.0).let { Math.round(it).toInt() }
            try { am.setStreamVolume(st, v, if (flag(b, "ui")) AudioManager.FLAG_SHOW_UI else 0) }
            catch (e: SecurityException) { sh("cmd notification allow_dnd ${ctx.packageName}"); am.setStreamVolume(st, v, 0) }
        }
        act("a_ringer", "Ringer mode", Cat.SOUND, choice("state", "Set to", "normal" to "Sound", "vibrate" to "Vibrate", "silent" to "Silent")) { b ->
            val mode = when (raw(b, "state")) { "silent" -> AudioManager.RINGER_MODE_SILENT; "vibrate" -> AudioManager.RINGER_MODE_VIBRATE; else -> AudioManager.RINGER_MODE_NORMAL }
            try { audio().ringerMode = mode }
            catch (e: SecurityException) { sh("cmd notification allow_dnd ${ctx.packageName}"); audio().ringerMode = mode }
        }
        act("a_torch", "Flashlight", Cat.SOUND, state()) { b -> torch(raw(b, "state")) }
        act("a_camera", "Open camera", Cat.SOUND, choice("mode", "For", "photo" to "Photo", "video" to "Video")) { b ->
            if (raw(b, "mode") == "video") startActivity(Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA))
            else svc.run(Action(com.pluskey.model.ActionType.CAMERA))
        }
        act("a_screenshot", "Take a screenshot", Cat.SOUND) { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }
        act("a_speak", "Say something", Cat.SOUND, text("text", "Text"), desc = "Text to speech; waits until it's done.") { b -> speak(s(b, "text")) }
        act("a_sound", "Play a sound", Cat.SOUND, choice("which", "Sound", "notification" to "Notification", "alarm" to "Alarm", "ringtone" to "Ringtone"),
            num("max", "Stop after (s)", "5")) { b ->
            val type = when (raw(b, "which")) { "alarm" -> RingtoneManager.TYPE_ALARM; "ringtone" -> RingtoneManager.TYPE_RINGTONE; else -> RingtoneManager.TYPE_NOTIFICATION }
            val r = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(type)) ?: throw Fail("no sound set")
            r.play()
            try { waitFor((d(b, "max") * 1000).toLong().coerceAtLeast(300)) { !r.isPlaying } } finally { r.stop() }
        }

        // =========================== BATTERY AND POWER ===========================
        trig("t_charger", "Charger", Cat.POWER, choice("state", "When the charger is", "connected" to "Plugged in", "disconnected" to "Unplugged"), match = ::stateMatch)
        trig("t_battery", "Battery level", Cat.POWER, choice("dir", "When it", "below" to "Drops to", "above" to "Rises to"), num("level", "Level %", "20"),
            match = { b, d ->
                val x = b.p["level"]?.toIntOrNull() ?: 20
                val prev = d["prev"]?.toIntOrNull() ?: return@trig false
                val now = d["level"]?.toIntOrNull() ?: return@trig false
                if (b.p["dir"] == "above") prev < x && now >= x else prev > x && now <= x
            })
        trig("t_temp", "Battery temperature", Cat.POWER, choice("dir", "When it", "above" to "Rises to", "below" to "Drops to"),
            num("temp", "Temperature °C", "40"),
            desc = "Fires once when the battery crosses that temperature. {temp} holds the temperature in °C.",
            match = { b, d ->
                val x = (b.p["temp"]?.replace(',', '.')?.toDoubleOrNull() ?: 40.0) * 10
                val prev = d["prev"]?.toIntOrNull() ?: return@trig false
                val now = d["now"]?.toIntOrNull() ?: return@trig false
                if (b.p["dir"] == "below") prev > x && now <= x else prev < x && now >= x
            })
        trig("t_nfc", "NFC tag scanned", Cat.GENERAL, text("id", "Tag ID (blank = any tag)", hint = "e.g. 04A2B3C4D5"),
            desc = "Hold the phone to an NFC tag (screen on and unlocked). {tag} holds the tag's ID: run it once with " +
                "a Notify block showing {tag} to learn an ID, then paste it here to react to just that tag.",
            match = { b, d -> (b.p["id"] ?: "").trim().let { it.isEmpty() || it.equals(d["tag"], ignoreCase = true) } })
        trig("t_saver", "Battery saver changes", Cat.POWER, choice("state", "When it turns", "any" to "Either way", "on" to "On", "off" to "Off"), match = ::stateMatch)

        cond("c_battery", "Battery level", Cat.POWER, choice("op", "Is", "lt" to "Below", "gt" to "Above"), num("level", "Level %", "20")) { b ->
            val lvl = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (raw(b, "op") == "gt") lvl > d(b, "level") else lvl < d(b, "level")
        }
        cond("c_charging", "Charging", Cat.POWER) { ctx.getSystemService(BatteryManager::class.java).isCharging }
        cond("c_saver", "Battery saver is on", Cat.POWER) { ctx.getSystemService(PowerManager::class.java).isPowerSaveMode }

        shellSwitch("a_saver", "Battery saver", Cat.POWER, "cmd power set-mode 1", "cmd power set-mode 0", "settings get global low_power") { it == "1" }
        shellSwitch("a_caffeine", "Keep screen on", Cat.POWER,
            "t=\$(settings get system screen_off_timeout); [ \"\$t\" != 2147483647 ] && echo \"\$t\" > /data/local/tmp/pluskey_timeout; settings put system screen_off_timeout 2147483647",
            "settings put system screen_off_timeout \"\$(cat /data/local/tmp/pluskey_timeout 2>/dev/null || echo 60000)\"",
            "settings get system screen_off_timeout") { it == "2147483647" }
        act("a_lock", "Lock the phone", Cat.POWER) { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }
        act("a_wake", "Wake the screen", Cat.POWER) { sh("input keyevent KEYCODE_WAKEUP") }
        act("a_battery_var", "Get battery info", Cat.POWER, saveTo("battery_info"),
            desc = "Saves level, charging and temperature, e.g. \"76% charging 31.5°C\".") { b ->
            val i = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
            val chg = if (ctx.getSystemService(BatteryManager::class.java).isCharging) "charging" else "not charging"
            set(s(b, "var"), "$lvl% $chg ${temp}°C")
        }

        // =========================== APPS ===========================
        trig("t_home", "Home screen shown", Cat.APPS, desc = "When you go to the home screen (launcher).")
        cond("c_home", "Home screen is showing", Cat.APPS, desc = "The launcher is the app in front.") {
            com.pluskey.service.KeyService.instance?.homeShowing() ?: throw Fail("turn on button access (accessibility) first")
        }
        trig("t_app_open", "App opened", Cat.APPS, app("App (empty = any)"), desc = "Gives {app}. Needs button access (accessibility).", match = ::appMatch)
        trig("t_app_close", "App closed", Cat.APPS, app("App (empty = any)"), desc = "When you leave the app.", match = ::appMatch)
        trig("t_installed", "App installed / removed", Cat.APPS, choice("state", "When an app is", "installed" to "Installed", "removed" to "Removed"),
            match = ::stateMatch)

        cond("c_app", "App in front", Cat.APPS, app()) { b -> com.pluskey.service.KeyService.instance?.foregroundPkg() == raw(b, "app") }
        cond("c_installed", "App installed", Cat.APPS, app()) { b ->
            runCatching { ctx.packageManager.getPackageInfo(raw(b, "app"), 0) }.isSuccess
        }

        act("a_open_app", "Open an app", Cat.APPS, app()) { b ->
            val pkg = raw(b, "app").ifEmpty { throw Fail("pick an app") }
            val s = com.pluskey.service.KeyService.instance
            if (s != null) { if (!s.launch(pkg)) throw Fail("can't open $pkg") }
            else startActivity(ctx.packageManager.getLaunchIntentForPackage(pkg) ?: throw Fail("can't open $pkg"))
        }
        act("a_force_stop", "Close an app (force stop)", Cat.APPS, app()) { b -> sh("am force-stop ${q(raw(b, "app"))}") }
        act("a_app_info", "Open app settings", Cat.APPS, app()) { b ->
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + raw(b, "app"))))
        }
        act("a_intent", "Start an activity (am start)", Cat.APPS, code("args", "am start arguments", hint = "e.g. -a android.intent.action.VIEW -d https://…")) { b ->
            val r = sh("am start " + s(b, "args"))
            if (!r.ok || r.output.contains("Error")) throw Fail(r.output)
        }
        act("a_kill_bg", "Clear background apps", Cat.APPS, desc = "Asks Android to close cached background apps.") { sh("am kill-all") }
    }

    private fun ctx() = FlowEngine.app

    /** Shared comparison for "Compare values" and "Setting is". */
    private fun compare(a: String, op: String, b: String): Boolean {
        val x = a.trim().toDoubleOrNull(); val y = b.trim().toDoubleOrNull()
        return when (op) {
            "ne" -> if (x != null && y != null) x != y else a.trim() != b.trim()
            "has" -> a.contains(b, ignoreCase = true)
            "gt" -> x != null && y != null && x > y
            "lt" -> x != null && y != null && x < y
            "empty" -> a.isBlank()
            else -> if (x != null && y != null) x == y else a.trim() == b.trim()
        }
    }
}
