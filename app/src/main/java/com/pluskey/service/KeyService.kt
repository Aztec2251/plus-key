package com.pluskey.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.MediaStore
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import com.pluskey.engine.KeyEngine
import com.pluskey.engine.KeyHub
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Binding
import com.pluskey.model.Gesture
import com.pluskey.model.KeyConfig
import com.pluskey.model.Store
import com.pluskey.shell.ShizukuBridge
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class KeyService : AccessibilityService(), KeyEngine.Host, Media.Host {

    // An error in any action must never crash the service (Android would switch it off).
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("Remapt", "action failed", e) },
    )
    private lateinit var lockMedia: LockMedia
    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) = lockMedia.onScreenOn()
    }
    private lateinit var engine: KeyEngine
    private lateinit var media: Media
    private lateinit var audio: AudioManager
    private var mediaJob: Job? = null

    @Volatile private var foreground: String? = null
    private var ignoredPkgs = setOf<String>()
    private var launcherPkgs = setOf<String>()

    // Flashlight state is tracked from the system so it stays right if toggled elsewhere.
    private var torchOn = false
    private var torchId: String? = null
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) torchOn = enabled
        }
    }

    companion object {
        @Volatile var instance: KeyService? = null
    }

    /** Captures the screen's element tree after a delay and saves it to Downloads. */
    fun captureScreenLater(delayMs: Long, done: (String) -> Unit) {
        scope.launch {
            kotlinx.coroutines.delay(delayMs)
            val msg = runCatching { "Saved Download/" + ScreenDump.save(this@KeyService, ScreenDump.capture(this@KeyService)) }
                .getOrElse { "Capture failed: ${it.message}" }
            Haptics.play(this@KeyService, com.pluskey.model.HapticStyle.DOUBLE)
            done(msg)
        }
    }

    override fun onServiceConnected() {
        instance = this
        // Back on (from the toggle, Android's settings or anywhere else): Remapt may keep it on again.
        com.pluskey.toggles.A11ySwitch.clearPause(this)
        audio = getSystemService(AudioManager::class.java)
        engine = KeyEngine(this)
        media = Media(this, this)
        KeyHub.engine = engine
        updateEvents()
        ShizukuBridge.refresh()
        lockMedia = LockMedia(this, scope)
        registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))

        val imes = getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }
        ignoredPkgs = (imes + "com.android.systemui" + packageName).toSet()
        launcherPkgs = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        ).map { it.activityInfo.packageName }.toSet()

        val cm = getSystemService(CameraManager::class.java)
        torchId = cm.cameraIdList.firstOrNull {
            val ch = cm.getCameraCharacteristics(it)
            ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
        cm.registerTorchCallback(torchCallback, null)

        // Make sure media-session access is bound (needed to see/resume players).
        runCatching { NotificationListenerService.requestRebind(android.content.ComponentName(this, MediaListener::class.java)) }
    }

    override fun onDestroy() {
        runCatching { glow.remove() }
        runCatching { egg.remove() }
        runCatching { ringerPopup.remove() }
        instance = null
        KeyHub.engine = null
        runCatching { getSystemService(CameraManager::class.java).unregisterTorchCallback(torchCallback) }
        runCatching { unregisterReceiver(screenOn) }
        windowCheck.removeCallbacksAndMessages(null)
        scope.cancel()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString()
                // Fast path for the refresh rate: vote for the new app before anything else runs.
                if (pkg != null && pkg !in ignoredPkgs && !shadeDown) rateFor(pkg, false)
                pkg?.let(::setForeground)
                windowCheck.removeCallbacks(checkTopWindow)
                windowCheck.post(checkTopWindow)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> if (event.packageName?.toString() == foreground) com.pluskey.toggles.VideoRate.onScroll()
            // An app can close without the screen behind it announcing itself (e.g. after a
            // force stop), so re-check which app window is actually on top, once things settle.
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                // The shade opening or closing shows up here first, so check right away.
                windowCheck.removeCallbacks(checkTopWindow)
                windowCheck.postAtFrontOfQueue(checkTopWindow)
            }
        }
    }

    /** Scroll events only while a 60 Hz video switch is on (they're frequent; no need to hear them otherwise). */
    fun updateEvents() {
        val info = serviceInfo ?: return
        val base = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOWS_CHANGED
        val want = if (com.pluskey.toggles.VideoRate.any) base or AccessibilityEvent.TYPE_VIEW_SCROLLED else base
        if (info.eventTypes != want) { info.eventTypes = want; serviceInfo = info }
    }

    private val windowCheck = android.os.Handler(android.os.Looper.getMainLooper())
    private val checkTopWindow = Runnable {
        // Shade first: it only reads window titles and sizes, which is quick.
        refreshForTop()
        val before = foreground
        val top = runCatching {
            windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }?.root?.packageName?.toString()
        }.getOrNull()
        if (top != null) setForeground(top)
        if (foreground != before) foreground?.let { rateFor(it, shadeDown) }
    }

    /** Per-app refresh rate: the notification shade / lock screen and home screens count as system UI. */
    private fun refreshForTop() {
        if (!Store.current.refresh.enabled && !com.pluskey.toggles.GamingMode.on && !com.pluskey.toggles.EcoMode.on &&
            !com.pluskey.toggles.VideoRate.any) return
        val screenH = resources.displayMetrics.heightPixels
        val keyguard = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        // The shade and quick settings are one tall system window from System UI. Its title is checked first
        // because reading the window's contents is much slower.
        shadeDown = !keyguard && runCatching {
            windows.any { w ->
                w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM && run {
                    val r = android.graphics.Rect(); w.getBoundsInScreen(r)
                    val t = w.title?.toString().orEmpty()
                    r.height() > screenH / 2 && (t.contains("notification", true) || t.contains("quick", true) ||
                        t.contains("shade", true) || w.root?.packageName == com.pluskey.toggles.RefreshRate.SYSTEMUI)
                }
            }
        }.getOrDefault(false)
        val fg = foreground ?: return
        rateFor(fg, shadeDown)
    }
    private var shadeDown = false

    private fun rateFor(pkg: String, shade: Boolean) {
        if (!Store.current.refresh.enabled && !com.pluskey.toggles.GamingMode.on && !com.pluskey.toggles.EcoMode.on &&
            !com.pluskey.toggles.VideoRate.any) return
        com.pluskey.toggles.RefreshRate.onWindow(pkg, pkg in launcherPkgs, shade)
    }

    private fun setForeground(pkg: String) {
        if (pkg in ignoredPkgs || pkg == foreground) return
        val old = foreground
        foreground = pkg
        com.pluskey.toggles.AppDisplay.onApp(pkg)
        com.pluskey.toggles.VideoRate.onForeground(pkg)
        // Flow triggers (the home screen doesn't count as an app here).
        if (old != null && old !in launcherPkgs) com.pluskey.flow.FlowEngine.emit("t_app_close", mapOf("app" to old))
        if (pkg !in launcherPkgs) com.pluskey.flow.FlowEngine.emit("t_app_open", mapOf("app" to pkg))
        else com.pluskey.flow.FlowEngine.emit("t_home", mapOf("app" to pkg))
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean = KeyHub.onKeyEvent(event)

    // ---- KeyEngine.Host / Media.Host ----

    override fun foregroundPkg() = foreground

    private val glow by lazy { KeyGlow(this) }

    /** Keeps a light on while it's being adjusted; null = the Plus Key's. */
    fun holdLight(on: Boolean, spot: KeyGlow.Spot? = null) = glow.hold(on, spot)

    /** Lights the edge briefly, as a real press would ("Flash it"); null = the Plus Key's light. */
    fun previewLight(spot: KeyGlow.Spot? = null) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post { glow.press(spot ?: KeyGlow.plusSpot()) }
        main.postDelayed({ glow.release() }, 700)
    }

    private val egg by lazy { DropEgg(this) }
    private val ringerPopup by lazy { RingerPopup(this) }

    override fun easterEgg() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (getSystemService(android.os.PowerManager::class.java).isInteractive) { glow.remove(); egg.play() }
        }
    }

    override fun keyLight(key: com.pluskey.model.KeyConfig, down: Boolean) {
        val spot = if (down) KeyGlow.spotFor(key) else null
        // Raw key events arrive on a binder thread; windows must be touched on the main one.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (spot != null && getSystemService(android.os.PowerManager::class.java).isInteractive) glow.press(spot) else glow.release()
        }
    }

    override fun screenState(): String = when {
        !getSystemService(android.os.PowerManager::class.java).isInteractive -> "off"
        getSystemService(KeyguardManager::class.java).isKeyguardLocked -> "locked"
        else -> "unlocked"
    }

    /** True when the launcher (home screen) is the app in front. */
    fun homeShowing() = foreground == null || foreground in launcherPkgs

    override fun perform(binding: Binding) {
        val v = binding.vibe
        if (v != null) Haptics.playVibe(this, v) else Haptics.event(this, Haptics.Event.KEY)
        run(binding.action)
    }

    override fun passthrough(key: KeyConfig, gesture: Gesture) {
        when (key.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                val dir = if (key.keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                val steps = when (gesture) { Gesture.HOLD -> 3; Gesture.SINGLE -> 1; else -> gesture.clicks }
                repeat(steps) {
                    audio.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
                }
            }
            0 -> Unit
            else -> {
                val n = if (gesture == Gesture.HOLD) 1 else gesture.clicks
                val cmd = (1..n).joinToString(";") {
                    "input keyevent " + (if (gesture == Gesture.HOLD) "--longpress " else "") + key.keyCode
                }
                ShizukuBridge.execAsync(cmd)
            }
        }
    }

    fun launch(pkg: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(intent)
    }

    override fun launchQuiet(pkg: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return start(intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun goBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    // ---- actions ----

    /** A picture of the screen right now (for the liquid glass quick menu), or null. */
    suspend fun screenshot(): android.graphics.Bitmap? = kotlinx.coroutines.withTimeoutOrNull(800) {
        kotlinx.coroutines.suspendCancellableCoroutine { c ->
            runCatching {
                takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(r: ScreenshotResult) {
                        val b = runCatching { android.graphics.Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace) }.getOrNull()
                        r.hardwareBuffer.close()
                        if (c.isActive) c.resumeWith(Result.success(b))
                    }
                    override fun onFailure(errorCode: Int) { if (c.isActive) c.resumeWith(Result.success(null)) }
                })
            }.onFailure { if (c.isActive) c.resumeWith(Result.success(null)) }
        }
    }

    fun run(a: Action) {
        val cfg = Store.current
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
            ActionType.FLASHLIGHT -> torchId?.let { id -> Torch.set(this, id, !torchOn) }
            ActionType.RINGER_CYCLE, ActionType.RINGER_SOUND, ActionType.RINGER_VIBRATE, ActionType.RINGER_SILENT -> Ringer.set(this, a.type) { from, to -> ringerPopup.show(Ringer.slot(from), Ringer.slot(to)) }
            ActionType.CAMERA -> {
                val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                start(Intent(if (locked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            }
            ActionType.OPEN_APP -> if (a.pkg.isNotEmpty()) launch(a.pkg)
            ActionType.TAP -> gesture(Path().apply { moveTo(a.x1.toFloat(), a.y1.toFloat()) }, 40)
            ActionType.SWIPE -> gesture(Path().apply {
                moveTo(a.x1.toFloat(), a.y1.toFloat()); lineTo(a.x2.toFloat(), a.y2.toFloat())
            }, a.durationMs.toLong().coerceIn(20, 5000))
            ActionType.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            ActionType.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            ActionType.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            ActionType.NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            ActionType.SCREENSHOT -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            ActionType.LOCK -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            ActionType.SHELL -> if (a.text.isNotBlank()) ShizukuBridge.execAsync(a.text)
            ActionType.RUN_FLOW -> com.pluskey.flow.FlowEngine.startById(a.pkg, manual = false)
            ActionType.SCRIPT -> cfg.scripts.firstOrNull { it.id == a.pkg }?.let { s ->
                scope.launch {
                    val r = Toggles.exec(s.cmd)
                    if (!r.ok) android.widget.Toast.makeText(this@KeyService, "${s.name}: ${r.output.take(120)}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            ActionType.QUICK_MENU -> scope.launch {
                val fg = foreground
                val appList = if (cfg.quickMenuPerApp && fg != null) cfg.appQuickMenus[fg]?.takeIf { it.isNotEmpty() } else null
                val items = (appList ?: cfg.quickMenu).filter { it.type != ActionType.QUICK_MENU }
                if (items.isEmpty()) return@launch
                val simple = cfg.lockMenuSimple && screenState() == "locked"
                val title = if (appList != null && fg != null) com.pluskey.ui.Apps.label(this@KeyService, fg) else "Quick menu"
                val opts = items.map { a ->
                    val (label, sub) = com.pluskey.ui.quickLabel(this@KeyService, a)
                    com.pluskey.ui.ChoiceActivity.Option(label, sub, com.pluskey.ui.actionIcon(a))
                }
                if (cfg.look.liquidMenu && !simple) runCatching { com.pluskey.ui.LiquidGlass.set(screenshot(), cfg.look.menuFrost) }
                    .onFailure { com.pluskey.ui.LiquidGlass.clear() }
                val pick = com.pluskey.ui.ChoiceActivity.askRich(this@KeyService, title, opts, cfg.quickMenuGrid && !simple, fromButton = true, big = simple) ?: return@launch
                kotlinx.coroutines.delay(150) // let the menu close first (gestures, back…)
                run(items[pick])
            }
            ActionType.TOGGLE -> cfg.toggles.firstOrNull { it.id == a.pkg }?.let { t -> scope.launch { Toggles.flip(this@KeyService, t) } }
        }
    }

    /** Media actions are serialized: a new press cancels a still-running cold start. */
    private fun media(block: suspend Media.() -> Unit) {
        mediaJob?.cancel()
        mediaJob = scope.launch { media.block() }
    }

    fun tap(x: Float, y: Float) = gesture(Path().apply { moveTo(x, y) }, 50)

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        gesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, ms)

    private fun gesture(path: Path, duration: Long) {
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun startIntent(intent: Intent) = start(intent)

    private fun start(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { startActivity(intent) }.isSuccess
        if (!ok) {
            // Background-launch fallback through the shell.
            val c = intent.resolveActivity(packageManager) ?: return false
            ShizukuBridge.execAsync("am start -n ${c.flattenToShortString()}")
        }
        return true
    }
}
