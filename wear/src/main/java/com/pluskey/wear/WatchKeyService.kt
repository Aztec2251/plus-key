package com.pluskey.wear

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.pluskey.watch.PhoneRequest
import com.pluskey.watch.WatchAction
import com.pluskey.watch.WatchActionType
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import kotlinx.coroutines.launch

/** Sees the watch's buttons (accessibility key filtering) and runs what's mapped to them. */
class WatchKeyService : AccessibilityService() {
    companion object {
        @Volatile var instance: WatchKeyService? = null
    }

    private val engine = WatchEngine({ a, v -> if (v) buzz(force = true); WatchActions.run(this, a) }, { buzz(light = true) }, WatchShizuku::replay)

    override fun onServiceConnected() { instance = this; applyInput() }

    /** In "Shizuku only" mode, stop asking the system for key events at all, so nothing goes through here. */
    fun applyInput() {
        val info = serviceInfo ?: return
        val want = W.store.current.input != com.pluskey.watch.WatchInput.SHIZUKU
        val has = info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0
        if (want == has) return
        info.flags = if (want) info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            else info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        runCatching { serviceInfo = info }
        WLog.add(if (want) "accessibility: reading buttons" else "accessibility: not reading buttons (Shizuku only)")
    }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // Presses PlusKey handed back to the system itself (Shizuku): let them through untouched.
        if (event.deviceId == android.view.KeyCharacterMap.VIRTUAL_KEYBOARD) return false
        if (W.store.current.input == com.pluskey.watch.WatchInput.SHIZUKU) return false
        if (event.scanCode != 0) WatchShizuku.sawByAccessibility(event.scanCode)
        if (event.repeatCount == 0) WLog.add("accessibility: key ${event.keyCode} scan ${event.scanCode} " +
            (if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"))
        if (event.keyCode == KeyEvent.KEYCODE_POWER) {
            // Wear OS shows apps the power button going down but keeps the release to itself, so each down
            // counts as a whole short press here (long presses of it can't be told apart without Shizuku).
            if (event.action != KeyEvent.ACTION_DOWN) return false
            if (event.repeatCount > 0) return false
            val up = KeyEvent(event.downTime, event.eventTime + 40, KeyEvent.ACTION_UP, event.keyCode, 0, event.metaState,
                event.deviceId, event.scanCode, event.flags, event.source)
            return if (WatchRecorder.handle(event)) { WatchRecorder.handle(up); true }
            else engine.onKeyEvent(event).also { engine.onKeyEvent(up) }
        }
        if (WatchRecorder.handle(event)) return true
        return engine.onKeyEvent(event)
    }

    private fun buzz(light: Boolean = false, force: Boolean = false) {
        if (!force && !W.store.current.vibrate) return
        runCatching {
            getSystemService(Vibrator::class.java).vibrate(
                VibrationEffect.createPredefined(if (light) VibrationEffect.EFFECT_TICK else VibrationEffect.EFFECT_CLICK))
        }
    }
}

/**
 * Button capture for the watch's own screens: learning a new button, and recording a pattern by pressing it.
 * Fed by the accessibility service and, when that's off, by the screen that's open.
 */
object WatchRecorder {
    private val main = Handler(Looper.getMainLooper())
    private var learn: ((KeyEvent) -> Unit)? = null
    private var pressKey: com.pluskey.watch.WatchKey? = null
    private var onPress: ((Char) -> Unit)? = null
    private var downAt = 0L
    private var isDown = false
    private var lastLearn = 0L

    val active get() = learn != null || onPress != null
    fun learn(cb: (KeyEvent) -> Unit) { stop(); learn = cb; WatchShizuku.sync() }
    fun presses(key: com.pluskey.watch.WatchKey, cb: (Char) -> Unit) { stop(); pressKey = key; onPress = cb; WatchShizuku.sync() }
    fun stop() { val was = active; learn = null; pressKey = null; onPress = null; isDown = false; if (was) WatchShizuku.sync() }

    fun handle(ev: KeyEvent): Boolean {
        learn?.let { cb ->
            if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0 && SystemClock.uptimeMillis() - lastLearn > 400) {
                lastLearn = SystemClock.uptimeMillis()
                val copy = KeyEvent(ev)
                main.post { cb(copy) }
            }
            return true
        }
        val k = pressKey ?: return false
        val cb = onPress ?: return false
        val match = k.keyCode == ev.keyCode || (k.scanCode != 0 && k.scanCode == ev.scanCode)
        if (!match) return false
        if (ev.repeatCount > 0) return true
        if (ev.action == KeyEvent.ACTION_DOWN && !isDown) { isDown = true; downAt = SystemClock.uptimeMillis() }
        else if (ev.action == KeyEvent.ACTION_UP && isDown) {
            isDown = false
            val c = if (SystemClock.uptimeMillis() - downAt >= W.store.current.longPressMs) 'L' else 'S'
            main.post { cb(c) }
        }
        return true
    }

    fun label(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_STEM_PRIMARY -> "Main button"
        KeyEvent.KEYCODE_STEM_1 -> "Button 1"
        KeyEvent.KEYCODE_STEM_2 -> "Button 2"
        KeyEvent.KEYCODE_STEM_3 -> "Button 3"
        KeyEvent.KEYCODE_BACK -> "Back button"
        KeyEvent.KEYCODE_HOME -> "Home button"
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").lowercase().replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
    }
}

/** Runs a watch action. */
object WatchActions {
    fun run(ctx: Context, a: WatchAction) {
        val svc = WatchKeyService.instance
        fun global(g: Int) {
            if (svc != null) { svc.performGlobalAction(g); return }
            // No accessibility service: do it through Shizuku instead.
            val cmd = when (g) {
                AccessibilityService.GLOBAL_ACTION_BACK -> "input keyevent 4"
                AccessibilityService.GLOBAL_ACTION_HOME -> "input keyevent 3"
                AccessibilityService.GLOBAL_ACTION_RECENTS -> "input keyevent 187"
                AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS -> "cmd statusbar expand-notifications"
                AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS -> "cmd statusbar expand-settings"
                AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT -> "input keyevent 120"
                else -> null
            }
            val sh = WatchShizuku.shell
            if (sh == null || cmd == null) toast(ctx, "Needs PlusKey's accessibility service or Shizuku on the watch")
            else Thread { runCatching { sh.exec(cmd) } }.start()
        }
        fun start(i: Intent, fail: String) {
            runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast(ctx, fail) }
        }
        val audio = ctx.getSystemService(AudioManager::class.java)
        fun media(code: Int) {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        when (a.type) {
            WatchActionType.NONE -> Unit
            WatchActionType.BACK -> global(AccessibilityService.GLOBAL_ACTION_BACK)
            WatchActionType.HOME -> global(AccessibilityService.GLOBAL_ACTION_HOME)
            WatchActionType.RECENTS -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            WatchActionType.NOTIFICATIONS -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            WatchActionType.QUICK_SETTINGS -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            WatchActionType.SCREENSHOT -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            WatchActionType.PLAY_PAUSE -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            WatchActionType.NEXT -> media(KeyEvent.KEYCODE_MEDIA_NEXT)
            WatchActionType.PREVIOUS -> media(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            WatchActionType.VOLUME_UP -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            WatchActionType.VOLUME_DOWN -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            WatchActionType.OPEN_APP -> ctx.packageManager.getLaunchIntentForPackage(a.arg)?.let { start(it, "Couldn't open it") }
                ?: toast(ctx, "That app isn't on the watch")
            WatchActionType.TIMER -> start(Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, (a.arg.toIntOrNull() ?: 5) * 60)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false), "No timer app found")
            WatchActionType.STOPWATCH -> start(Intent("com.google.android.wearable.action.STOPWATCH"), "No stopwatch app found")
            WatchActionType.ASSISTANT -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { start(Intent(Intent.ACTION_ASSIST), "No assistant found") }
            WatchActionType.FLASHLIGHT -> start(Intent(ctx, LightActivity::class.java), "Couldn't open the light")
            WatchActionType.QUICK_MENU -> start(Intent(ctx, QuickMenuActivity::class.java), "Couldn't open the menu")
            WatchActionType.DND -> {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (!nm.isNotificationPolicyAccessGranted) {
                    toast(ctx, "Allow PlusKey to change Do Not Disturb first")
                    start(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), "Allow it with adb (see the phone app)")
                } else {
                    val on = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                    nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    toast(ctx, if (on) "Do not disturb off" else "Do not disturb on")
                }
            }
            else -> if (a.type.phone) PhoneCall.run(ctx, a.type, a.arg) else WLog.add("no handler for ${a.type}")
        }
    }

    fun toast(ctx: Context, t: String) = Handler(Looper.getMainLooper()).post { Toast.makeText(ctx, t, Toast.LENGTH_SHORT).show() }
}
