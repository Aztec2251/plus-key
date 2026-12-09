package com.pluskey.wear

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import com.pluskey.watch.WatchActionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * Shizuku on the watch: lets PlusKey hold the watch's buttons (see [WatchShell]), so a mapped button stops doing
 * its own job, and buttons the system never hands to apps (like the main one) can be mapped too.
 */
object WatchShizuku {
    enum class State(val label: String) {
        OFF("Shizuku isn't running"), NEEDS_PERMISSION("Allow PlusKey in Shizuku"), CONNECTING("Connecting…"), READY("Holding your buttons")
    }

    val state = MutableStateFlow(State.OFF)
    val report = MutableStateFlow("")
    @Volatile var shell: IWatchShell? = null
        private set
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    private var binding = false

    /** When the accessibility service last saw each scan code: a press it saw isn't counted again from here. */
    private val a11ySeen = HashMap<Int, Long>()
    fun sawByAccessibility(scan: Int) { a11ySeen[scan] = SystemClock.uptimeMillis() }

    private val engine by lazy {
        WatchEngine({ a, v -> if (v) buzz(force = true); WatchActions.run(app, a) }, { buzz(true) }, replay = ::replay)
    }

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, WatchShell::class.java.name))
            .daemon(false).processNameSuffix("shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
    }

    private val keys = object : IWatchKeys.Stub() {
        override fun onKey(scan: Int, keyCode: Int, down: Boolean, held: Boolean) {
            shell?.let { s -> runCatching { s.ack() } }
            main.post { onKey(scan, keyCode, down, held) }
        }

        override fun onLog(text: String) { main.post { WLog.add("shizuku: $text") } }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder == null || !binder.pingBinder()) return
            val s = IWatchShell.Stub.asInterface(binder)
            shell = s
            state.value = State.READY
            Thread {
                runCatching { pushTaken(s); report.value = s.start(keys) }
                    .onFailure { report.value = "Couldn't start: ${it.message}" }
                W.scope.launch { SelfUpdate.publishVersion(app) }
            }.start()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shell = null; binding = false; refresh()
        }
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        hold.value = prefs.getBoolean("hold", true)
        Shizuku.addBinderReceivedListenerSticky { main.post { refresh() } }
        Shizuku.addBinderDeadListener { shell = null; binding = false; main.post { refresh() } }
        Shizuku.addRequestPermissionResultListener { _, _ -> main.post { refresh() } }
        // Tell the holder which buttons are mapped whenever the mapping changes.
        W.scope.launch {
            W.store.state.map { c -> Triple(c.keys, c.bindings, c.input) }.distinctUntilChanged().collect {
                sync(); WatchKeyService.instance?.applyInput(); SelfUpdate.publishVersion(app)
            }
        }
    }

    fun refresh() {
        val s = when {
            !Shizuku.pingBinder() || Shizuku.isPreV11() -> State.OFF
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.NEEDS_PERMISSION
            shell != null -> State.READY
            else -> { bind(); State.CONNECTING }
        }
        if (s != state.value) { WLog.add("shizuku: ${s.label}"); state.value = s; W.scope.launch { SelfUpdate.publishVersion(app) } }
    }

    fun requestPermission() { if (Shizuku.pingBinder()) Shizuku.requestPermission(11) }

    private fun bind() {
        if (binding) return
        binding = true
        runCatching { Shizuku.bindUserService(args, conn) }.onFailure { binding = false }
    }

    /** Sends the mapped buttons to the holder (everything while a button is being learned or recorded). */
    fun sync() {
        val s = shell ?: return
        Thread { runCatching { pushTaken(s) } }.start()
    }

    /** "Hold buttons" (watch Settings): off = never take a button over, just watch. */
    val hold = MutableStateFlow(true)
    private val prefs by lazy { app.getSharedPreferences("shizuku", Context.MODE_PRIVATE) }

    fun setHold(on: Boolean) {
        prefs.edit().putBoolean("hold", on).apply()
        hold.value = on
        WLog.add(if (on) "holding buttons turned on" else "holding buttons turned off: buttons do their own job again")
        sync()
        W.scope.launch { SelfUpdate.publishVersion(app) }
    }

    private fun pushTaken(s: IWatchShell) {
        val cfg = W.store.current
        val mode = cfg.input
        if (mode == com.pluskey.watch.WatchInput.ACCESSIBILITY) { s.setTaken(IntArray(0), IntArray(0), false); return }
        val mapped = if (!hold.value) emptyList()
            else cfg.keys.filter { k -> cfg.bindings.any { it.keyId == k.id && it.action.type != WatchActionType.NONE } }
        s.setTaken(mapped.map { it.scanCode }.filter { it != 0 }.toIntArray(),
            mapped.filter { it.scanCode == 0 }.map { it.keyCode }.toIntArray(), WatchRecorder.active)
    }

    /** One-line state for the phone's Watch page. */
    fun summary(): String = when {
        W.store.current.input == com.pluskey.watch.WatchInput.ACCESSIBILITY ->
            if (WatchKeyService.instance != null) "accessibility only" else "accessibility only, but the watch's accessibility service is off"
        W.store.current.input == com.pluskey.watch.WatchInput.SHIZUKU && state.value != State.READY ->
            "Shizuku only, but " + shizukuSummary()
        else -> shizukuSummary()
    }

    private fun shizukuSummary(): String = when (state.value) {
        State.READY -> if (hold.value) "held by PlusKey (Shizuku)" else "Shizuku connected, holding turned off"
        State.NEEDS_PERMISSION -> "Shizuku is running; allow PlusKey in it"
        State.CONNECTING -> "connecting to Shizuku"
        State.OFF -> if (WatchKeyService.instance != null) "accessibility only (start Shizuku on the watch to stop their own actions)"
            else "accessibility is off on the watch"
    }

    private fun onKey(scan: Int, keyCode: Int, down: Boolean, held: Boolean) {
        val mode = W.store.current.input
        if (mode == com.pluskey.watch.WatchInput.ACCESSIBILITY) return
        WLog.add("shizuku: key $keyCode scan $scan ${if (down) "down" else "up"} (${if (held) "held" else "system also gets it"})")
        if (!held && mode == com.pluskey.watch.WatchInput.SHIZUKU) { deliver(scan, keyCode, down, false); return }
        if (!held) {
            // The system still gets this press, and so may the accessibility service: only use it if that stays quiet.
            val t = SystemClock.uptimeMillis()
            main.postDelayed({ if ((a11ySeen[scan] ?: 0) < t - 50) deliver(scan, keyCode, down, false) }, 120)
            return
        }
        deliver(scan, keyCode, down, true)
    }

    private fun deliver(scan: Int, keyCode: Int, down: Boolean, held: Boolean) {
        val t = SystemClock.uptimeMillis()
        val ev = KeyEvent(t, t, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, keyCode, 0, 0, 0, scan)
        if (WatchRecorder.handle(ev)) return
        val awake = app.getSystemService(PowerManager::class.java).isInteractive
        if (held && !awake) { give(keyCode, scan, down); return } // screen off: the button wakes the watch as usual
        if (!engine.onKeyEvent(ev) && held) give(keyCode, scan, down)
    }

    private fun give(keyCode: Int, scan: Int, down: Boolean) {
        val s = shell ?: return
        if (keyCode == 0) return
        Thread { runCatching { s.inject(keyCode, scan, down) } }.start()
    }

    /** Plays back presses that turned out not to be mapped (say one press, when only a double press is). */
    fun replay(keyCode: Int, scan: Int, code: String) {
        val s = shell ?: return
        if (keyCode == 0) return
        val hold = maxOf(W.store.current.longPressMs, 600) + 100L
        Thread {
            runCatching {
                code.forEach { c ->
                    s.inject(keyCode, scan, true)
                    Thread.sleep(if (c == 'L') hold else 40)
                    s.inject(keyCode, scan, false)
                    Thread.sleep(80)
                }
            }
        }.start()
    }

    private fun buzz(light: Boolean = false, force: Boolean = false) {
        if (!force && !W.store.current.vibrate) return
        runCatching {
            app.getSystemService(android.os.Vibrator::class.java).vibrate(
                android.os.VibrationEffect.createPredefined(
                    if (light) android.os.VibrationEffect.EFFECT_TICK else android.os.VibrationEffect.EFFECT_CLICK))
        }
    }
}
