package com.pluskey.service

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import com.pluskey.CrashLog
import com.pluskey.engine.KeyEngine
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Binding
import com.pluskey.model.Gesture
import com.pluskey.model.KeyConfig
import com.pluskey.model.Store
import com.pluskey.shell.Sh
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the button engine talks to. While the accessibility service is connected it does the work (it can block
 * buttons, knows the app in front and opens screens from anywhere). Without it, the same actions run with plain
 * Android calls and Shizuku's shell: `am start` opens apps, `input` sends back/home/taps, and the app in front
 * comes from usage history. So a button keeps working when accessibility is off, or when Android stops it.
 */
object ButtonHost : KeyEngine.Host, Media.Host {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val svc get() = KeyService.instance

    /** The flashlight's state, tracked from the system so it stays right when it's switched elsewhere. */
    private var torchId: String? = null
    @Volatile private var torchOn = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
        runCatching {
            torchId = Torch.backId(app)
            app.getSystemService(CameraManager::class.java).registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == torchId) torchOn = enabled }
            }, main)
        }
    }

    /** The accessibility service is connected and doing the work. */
    val accessibilityRunning get() = svc != null

    // ---- KeyEngine.Host / Media.Host ----

    override fun foregroundPkg(): String? = svc?.foregroundPkg() ?: Foreground.top(app)

    override fun screenState(): String = when {
        !app.getSystemService(PowerManager::class.java).isInteractive -> "off"
        app.getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "locked"
        else -> "unlocked"
    }

    override fun perform(binding: Binding) {
        runCatching {
            val v = binding.vibe
            if (v != null) Haptics.playVibe(app, v) else Haptics.event(app, Haptics.Event.KEY)
        }
        run(binding.action)
    }

    override fun passthrough(key: KeyConfig, gesture: Gesture) {
        when (key.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                val audio = app.getSystemService(AudioManager::class.java)
                val dir = if (key.keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                val steps = when (gesture) { Gesture.HOLD -> 3; Gesture.SINGLE -> 1; else -> gesture.clicks }
                repeat(steps) { audio.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI) }
            }
            0 -> Unit
            else -> {
                val n = if (gesture == Gesture.HOLD) 1 else gesture.clicks
                ShizukuBridge.execAsync((1..n).joinToString(";") {
                    "input keyevent " + (if (gesture == Gesture.HOLD) "--longpress " else "") + key.keyCode
                })
            }
        }
    }

    override fun keyLight(key: KeyConfig, down: Boolean) {
        val s = svc
        if (s != null) { s.keyLight(key, down); return }
        val spot = if (down) KeyGlow.spotFor(key) else null
        main.post {
            runCatching {
                val g = overlayGlow() ?: return@runCatching
                if (spot != null && app.getSystemService(PowerManager::class.java).isInteractive) g.press(spot) else g.release()
            }
        }
    }

    override fun easterEgg() { svc?.easterEgg() }

    override fun launchQuiet(pkg: String) = launchApp(pkg, quiet = true)

    override fun goBack() = key(KeyEvent.KEYCODE_BACK)

    // ---- actions ----

    /** Runs an action: through the accessibility service when it's connected, otherwise without it. Never throws. */
    fun run(a: Action) {
        val s = svc
        runCatching { if (s != null) s.run(a) else runWithoutAccessibility(a) }
            .onFailure { CrashLog.caught(app, "action ${a.type}", it) }
    }

    private val media by lazy { Media(app, this) }
    private var mediaJob: Job? = null

    /** Media actions are serialized: a new press cancels a still-running cold start. */
    private fun media(block: suspend Media.() -> Unit) {
        mediaJob?.cancel()
        mediaJob = FlowEngine.scope.launch { media.block() }
    }

    private fun runWithoutAccessibility(a: Action) {
        val cfg = Store.current
        val audio = app.getSystemService(AudioManager::class.java)
        when (a.type) {
            ActionType.NONE -> Unit
            ActionType.SMART_MEDIA -> media { smartToggle(cfg.musicPkg, cfg.returnToApp) }
            ActionType.SPOTIFY -> media { musicAppToggle(a.pkg.ifEmpty { cfg.musicPkg }, cfg.returnToApp) }
            ActionType.PLAY_PAUSE -> media.key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            ActionType.NEXT -> media.key(KeyEvent.KEYCODE_MEDIA_NEXT)
            ActionType.PREVIOUS -> media.key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            ActionType.VOLUME_UP -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            ActionType.VOLUME_DOWN -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            ActionType.MUTE -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            ActionType.FLASHLIGHT -> (torchId ?: Torch.backId(app)?.also { torchId = it })?.let { Torch.set(app, it, !torchOn) }
            // No popup without accessibility (it's drawn over other apps by the service): a short message instead.
            ActionType.RINGER_CYCLE, ActionType.RINGER_SOUND, ActionType.RINGER_VIBRATE, ActionType.RINGER_SILENT -> Ringer.set(app, a.type)
            ActionType.CAMERA -> {
                val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                val action = if (locked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
                if (!amStart("-a $action -f 0x10000000")) startDirect(Intent(action))
            }
            ActionType.OPEN_APP -> if (a.pkg.isNotEmpty()) launchApp(a.pkg, quiet = false)
            ActionType.TAP -> sh("input tap ${a.x1} ${a.y1}")
            ActionType.SWIPE -> sh("input swipe ${a.x1} ${a.y1} ${a.x2} ${a.y2} ${a.durationMs.coerceIn(20, 5000)}")
            ActionType.BACK -> key(KeyEvent.KEYCODE_BACK)
            ActionType.HOME -> key(KeyEvent.KEYCODE_HOME)
            ActionType.RECENTS -> key(KeyEvent.KEYCODE_APP_SWITCH)
            ActionType.NOTIFICATIONS -> sh("cmd statusbar expand-notifications")
            ActionType.SCREENSHOT -> key(KeyEvent.KEYCODE_SYSRQ)
            ActionType.LOCK -> key(KeyEvent.KEYCODE_SLEEP)
            ActionType.SHELL -> if (a.text.isNotBlank()) ShizukuBridge.execAsync(a.text)
            ActionType.RUN_FLOW -> FlowEngine.startById(a.pkg, manual = false)
            ActionType.SCRIPT -> cfg.scripts.firstOrNull { it.id == a.pkg }?.let { s ->
                FlowEngine.scope.launch {
                    val r = Toggles.exec(s.cmd)
                    if (!r.ok) android.widget.Toast.makeText(app, "${s.name}: ${r.output.take(120)}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            ActionType.QUICK_MENU -> FlowEngine.scope.launch { quickMenu() }
            ActionType.TOGGLE -> cfg.toggles.firstOrNull { it.id == a.pkg }?.let { t -> FlowEngine.scope.launch { Toggles.flip(app, t) } }
        }
    }

    private suspend fun quickMenu() {
        val cfg = Store.current
        val fg = foregroundPkg()
        val appList = if (cfg.quickMenuPerApp && fg != null) cfg.appQuickMenus[fg]?.takeIf { it.isNotEmpty() } else null
        val items = (appList ?: cfg.quickMenu).filter { it.type != ActionType.QUICK_MENU }
        if (items.isEmpty()) return
        val simple = cfg.lockMenuSimple && screenState() == "locked"
        val title = if (appList != null && fg != null) com.pluskey.ui.Apps.label(app, fg) else "Quick menu"
        val opts = items.map { a ->
            val (label, sub) = com.pluskey.ui.quickLabel(app, a)
            com.pluskey.ui.ChoiceActivity.Option(label, sub, com.pluskey.ui.actionIcon(a))
        }
        // The liquid glass needs a picture of the screen, which only the accessibility service can take: blur instead.
        com.pluskey.ui.LiquidGlass.clear()
        val pick = com.pluskey.ui.ChoiceActivity.askRich(app, title, opts, cfg.quickMenuGrid && !simple, fromButton = true, big = simple) ?: return
        delay(150) // let the menu close first
        run(items[pick])
    }

    // ---- without accessibility ----

    private fun sh(cmd: String) = ShizukuBridge.execAsync(cmd)
    private fun key(code: Int) = sh("input keyevent $code")

    /** Opens a screen through the shell, which Android lets start activities from the background. */
    private fun amStart(args: String): Boolean {
        if (ShizukuBridge.service == null) return false
        sh("am start $args")
        return true
    }

    private fun startDirect(i: Intent) = runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    /** Like tapping its icon: brings its task to the front, or starts it. */
    fun launchApp(pkg: String, quiet: Boolean): Boolean {
        val i = app.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        val c = i.component ?: return startDirect(i)
        // NEW_TASK | RESET_TASK_IF_NEEDED, as a launcher sends, plus NO_ANIMATION when quiet.
        val flags = if (quiet) "0x10210000" else "0x10200000"
        return amStart("-a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $flags -n ${Sh.q(c.flattenToShortString())}") ||
            startDirect(if (quiet) i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION) else i)
    }

    /** The edge light without accessibility: an ordinary overlay, once "display over other apps" is allowed. */
    private var glow: KeyGlow? = null
    private fun overlayGlow(): KeyGlow? {
        if (!Settings.canDrawOverlays(app)) return null
        return glow ?: KeyGlow(app, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY).also { glow = it }
    }
}
