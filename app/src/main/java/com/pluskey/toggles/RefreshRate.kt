package com.pluskey.toggles

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * Per-app refresh rate through OnePlus's own display service (`oplusscreenmode`).
 *
 * The service keeps a rate for each package and applies it by itself whenever that package's windows are
 * on screen, so no settings have to be rewritten on every app switch, and it accepts 165 Hz. It's the
 * same vendor call games use to ask for their rate, and it needs no special permission. PlusKey sends one
 * vote when the app in front changes (seen by the accessibility service), so the switch is immediate.
 *
 * Votes are cleared at reboot; since a vote is sent on every app switch, that needs no special handling.
 *
 * How it reaches the service, best first: directly from this app, through Shizuku's binder, then as a
 * `service call` shell command.
 */
object RefreshRate {
    const val SYSTEMUI = "com.android.systemui"
    private const val TAG = "PlusKeyRefresh"
    private const val SERVICE = "oplusscreenmode"
    private const val IFACE = "com.oplus.screenmode.IOplusScreenMode"

    /** Rates on offer, in Hz. */
    val RATES = listOf(60, 90, 120, 144, 165)

    /** The service's own ids for each rate (they aren't in Hz order). 0 withdraws a vote. */
    private fun rateId(hz: Int) = when (hz) { 60 -> 2; 90 -> 1; 120 -> 3; 144 -> 4; 165 -> 7; else -> 0 }

    enum class Route(val label: String) {
        UNKNOWN("Not checked yet"), DIRECT("Connected directly"), SHIZUKU("Connected through Shizuku"),
        SHELL("Using shell commands (slower)"), NONE("This phone's display service didn't answer")
    }

    val route = MutableStateFlow(Route.UNKNOWN)
    /** App switches go out on their own high-priority thread so a bulk re-arm never holds them up. */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY); r.run() }, "pk-rate")
    }
    private val bulk = Executors.newSingleThreadExecutor { r -> Thread(r, "pk-rate-bulk") }
    private var voteCode = 12
    private var holdCode = 13
    private var resolved = false

    private var lastPkg: String? = null
    private var lastRate = -1
    private var lastAt = 0L
    private val voted: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /* ---------- reaching the service ---------- */

    @Volatile private var cachedDirect: IBinder? = null
    @Volatile private var cachedShizuku: IBinder? = null

    /** The service's binder, looked up once and kept while it's alive (the lookup is the slow part). */
    private fun directBinder(): IBinder? = cachedDirect?.takeIf { it.isBinderAlive } ?: runCatching {
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, SERVICE) as? IBinder
    }.getOrNull()?.also { cachedDirect = it }

    private fun shizukuBinder(): IBinder? = cachedShizuku?.takeIf { rikka.shizuku.Shizuku.pingBinder() } ?: runCatching {
        if (!rikka.shizuku.Shizuku.pingBinder()) return null
        rikka.shizuku.SystemServiceHelper.getSystemService(SERVICE)?.let { rikka.shizuku.ShizukuBinderWrapper(it) }
    }.getOrNull()?.also { cachedShizuku = it }

    /** Reads this build's transaction numbers by name when the system lets us; the OnePlus 15's otherwise. */
    private fun resolveCodes() {
        if (resolved) return
        resolved = true
        fun code(m: String) = runCatching {
            Class.forName("$IFACE\$Stub").getDeclaredField("TRANSACTION_$m").apply { isAccessible = true }.getInt(null)
        }.getOrNull()
        code("requestGameRefreshRate")?.let { voteCode = it }
        holdCode = code("requestRefreshRateWithToken") ?: (voteCode + 1)
    }

    /** One transaction. Returns the reply's int, or null if it couldn't be sent. */
    private fun call(binder: IBinder, code: Int, write: (Parcel) -> Unit): Int? {
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(IFACE); write(data)
            binder.transact(code, data, reply, 0)
            reply.readException()
            reply.readInt()
        } catch (t: Throwable) {
            Log.w(TAG, "transact $code failed: ${t.message}")
            null
        } finally { data.recycle(); reply.recycle() }
    }

    private fun binderFor(r: Route) = when (r) { Route.DIRECT -> directBinder(); Route.SHIZUKU -> shizukuBinder(); else -> null }

    /** Sends the per-app vote by the best route that works, and remembers that route. Off the main thread. */
    private fun send(pkg: String, id: Int): Boolean {
        resolveCodes()
        val tryOrder = when (route.value) {
            Route.DIRECT -> listOf(Route.DIRECT, Route.SHIZUKU, Route.SHELL)
            Route.SHIZUKU -> listOf(Route.SHIZUKU, Route.DIRECT, Route.SHELL)
            Route.SHELL -> listOf(Route.SHELL, Route.DIRECT, Route.SHIZUKU)
            else -> listOf(Route.DIRECT, Route.SHIZUKU, Route.SHELL)
        }
        for (r in tryOrder) {
            val ok = if (r == Route.SHELL) shellVote(pkg, id)
            else binderFor(r)?.let { b -> call(b, voteCode) { it.writeString(pkg); it.writeInt(id) } == 1 } ?: false
            if (ok) { route.value = r; return true }
        }
        route.value = Route.NONE
        return false
    }

    private fun shellVote(pkg: String, id: Int): Boolean {
        if (com.pluskey.shell.ShizukuBridge.state.value != com.pluskey.shell.ShizukuState.READY) return false
        val out = kotlinx.coroutines.runBlocking {
            com.pluskey.shell.ShizukuBridge.exec("service call $SERVICE $voteCode s16 '$pkg' i32 $id")
        } ?: return false
        // A good answer reads: Result: Parcel(00000000 00000001 ...)
        return Regex("""Parcel\(\s*0+\s+0*1\s""").containsMatchIn(out)
    }

    /* ---------- choosing the rate ---------- */

    /** The rate [pkg] should get, in Hz. 0 = leave it to the phone. [system]: home screen or system UI. */
    fun target(pkg: String, system: Boolean): Int {
        if (GamingMode.on && Store.current.gaming.maxRefresh) return Store.current.refresh.high
        val r = Store.current.refresh
        val cap = EcoMode.cap()
        val want = if (!r.enabled) 0 else when {
            system && r.systemOn -> r.systemRate
            else -> r.apps[pkg] ?: r.others
        }
        // Eco mode's cap: lowers any rate above it, and caps "Auto" too.
        return if (cap > 0 && (want == 0 || want > cap)) cap else want
    }

    private var cur: Pair<String, Boolean>? = null
    private val HOLD_APPS = setOf("com.oplus.camera", "com.oneplus.camera", "com.android.camera", "com.android.camera2")
    private var shadeOpen = false
    private var launchers = emptySet<String>()

    /**
     * The window in front changed. [system]: home screen. [shade]: the notification shade or quick
     * settings is pulled down over [pkg].
     */
    fun onWindow(pkg: String, system: Boolean, shade: Boolean = false) {
        cur = pkg to system
        val r = Store.current.refresh
        val shadeRate = shade && r.enabled && r.systemOn
        // The app's own windows stay on screen under the shade and its rate wins there, so while the shade
        // is down the app is voted at the shade's rate too, and put back when it goes up.
        val want = if (shadeRate) r.systemRate else withVideo(target(pkg, system), system)
        shadeOpen = shade
        syncHold()
        vote(pkg, want)
        if (shadeRate) vote(SYSTEMUI, r.systemRate)
    }

    /** "60 Hz for videos": the app in front drops to 60 while it plays a video (Gaming mode's max rate wins). */
    private fun withVideo(want: Int, system: Boolean) =
        if (VideoRate.playing && !system && !(GamingMode.on && Store.current.gaming.maxRefresh)) VideoRate.RATE else want

    /** A video started or stopped: vote the app in front again. */
    fun revoteCurrent() {
        val (p, sys) = cur ?: return
        lastPkg = null
        onWindow(p, sys, shadeOpen)
    }

    private fun vote(pkg: String, want: Int, force: Boolean = false) {
        // A package with no rate of its own still needs a withdrawal if we voted for it earlier.
        if (want == 0 && pkg !in voted) return
        val now = SystemClock.uptimeMillis()
        // The same vote again within a few seconds changes nothing; later ones refresh it in case a game overrode it.
        if (!force && pkg == lastPkg && want == lastRate && now - lastAt < 4000) return
        lastPkg = pkg; lastRate = want; lastAt = now
        worker.execute { if (send(pkg, rateId(want))) { if (want == 0) voted -= pkg else voted += pkg } }
    }

    /**
     * Votes every app ahead of time. The phone keeps each app's rate and applies it as the app's window
     * appears, so by the time PlusKey hears about the switch the screen is usually already at the right
     * rate. The app in front is voted last, because the panel follows the newest vote.
     */
    private fun armAll() {
        val c = app ?: return
        bulk.execute {
            val pm = c.packageManager
            launchers = runCatching {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                    .map { it.activityInfo.packageName }.toSet()
            }.getOrDefault(emptySet())
            val pkgs = runCatching {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName }.toSet()
            }.getOrDefault(emptySet()) + Store.current.refresh.apps.keys + launchers + voted + SYSTEMUI
            for (p in pkgs) {
                val want = target(p, p in launchers || p == SYSTEMUI)
                if (want == 0 && p !in voted) continue
                if (!send(p, rateId(want))) { if (route.value == Route.NONE) return@execute else continue }
                if (want == 0) voted -= p else voted += p
            }
            cur?.let { (p, sys) -> send(p, rateId(if (shadeOpen) Store.current.refresh.systemRate else withVideo(target(p, sys), sys))) }
        }
    }

    /** Settings changed: re-vote everything. Turning the feature off withdraws every vote. */
    fun reset() {
        lastPkg = null; lastRate = -1
        syncHold()
        armAll()
    }

    /** Checks the connection, for the settings page. */
    fun probe() = worker.execute {
        // Withdrawing a vote for a package that doesn't exist changes nothing, so it's a safe test.
        send("com.pluskey.probe", 0)
    }

    /* ---------- lock screen and shade ---------- */

    private val holdToken: IBinder = Binder()
    private var locked = false
    private var app: Context? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            locked = when (i.action) {
                Intent.ACTION_USER_PRESENT -> false
                Intent.ACTION_SCREEN_OFF -> true
                else -> (c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked
            }
            syncHold()
        }
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        ctx.applicationContext.registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
        // Votes are forgotten at reboot, so arm everything when PlusKey starts.
        armAll()
    }

    /**
     * A display-wide vote, held while the phone is locked (so the lock screen isn't stuck at 60 Hz on Standard)
     * and while the shade is down. It's tied to this app's process: if PlusKey is killed the phone drops it.
     */
    private fun syncHold() {
        val r = Store.current.refresh
        val want = when {
            !r.enabled -> 0
            locked && r.lockRate > 0 -> r.lockRate
            shadeOpen && r.systemOn && !locked -> r.systemRate
            // Apps that ask the screen for their own rate (the camera) ignore the per-app vote, so they get the
            // screen-wide one while they're in front.
            !locked && cur?.first in HOLD_APPS -> cur?.let { target(it.first, it.second) } ?: 0
            else -> 0
        }
        if (want == heldRate) return
        val had = heldRate
        heldRate = want
        worker.execute {
            resolveCodes()
            val b = binderFor(route.value) ?: directBinder() ?: shizukuBinder() ?: return@execute
            // Swapping one held rate for another: drop the old one first.
            if (had > 0 && want > 0) call(b, holdCode) { it.writeInt(0); it.writeInt(0); it.writeStrongBinder(holdToken) }
            if (want > 0) call(b, holdCode) { it.writeInt(1); it.writeInt(rateId(want)); it.writeStrongBinder(holdToken) }
            else call(b, holdCode) { it.writeInt(0); it.writeInt(0); it.writeStrongBinder(holdToken) }
        }
    }
    @Volatile private var heldRate = 0

    /* ---------- the phone's own setting ---------- */

    /** The phone's Screen refresh rate option: 2 = Standard, otherwise High (or Auto). */
    fun phoneStandard(ctx: Context) = runCatching {
        android.provider.Settings.Secure.getInt(ctx.contentResolver, "oplus_customize_screen_refresh_rate", 0) == 2
    }.getOrDefault(false)

    /** Same thing the Settings app writes when you pick Standard. */
    const val STANDARD_CMD = "settings put secure oplus_customize_screen_refresh_rate 2; settings put system peak_refresh_rate 60.000004"
    const val HIGH_CMD = "settings put secure oplus_customize_screen_refresh_rate 0; settings put system peak_refresh_rate 165.0"

    fun setPhoneStandard(on: Boolean, done: (Boolean) -> Unit) = FlowEngine.scope.launch {
        val ok = Toggles.exec(if (on) STANDARD_CMD else HIGH_CMD).ok
        lastPkg = null
        done(ok)
    }
}
