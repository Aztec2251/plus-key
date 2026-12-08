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
    private val worker = Executors.newSingleThreadExecutor()
    private var voteCode = 12
    private var holdCode = 13
    private var resolved = false

    private var lastPkg: String? = null
    private var lastRate = -1
    private var lastAt = 0L
    private val voted = HashSet<String>()

    /* ---------- reaching the service ---------- */

    private fun directBinder(): IBinder? = runCatching {
        Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, SERVICE) as? IBinder
    }.getOrNull()

    private fun shizukuBinder(): IBinder? = runCatching {
        if (!rikka.shizuku.Shizuku.pingBinder()) return null
        rikka.shizuku.SystemServiceHelper.getSystemService(SERVICE)?.let { rikka.shizuku.ShizukuBinderWrapper(it) }
    }.getOrNull()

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

    /** The rate the app in front should get, in Hz. 0 = leave it to the phone. */
    fun target(pkg: String, system: Boolean): Int {
        if (GamingMode.on && Store.current.gaming.maxRefresh) return Store.current.refresh.high
        val r = Store.current.refresh
        if (!r.enabled) return 0
        return when {
            system && r.systemOn -> r.systemRate
            else -> r.apps[pkg] ?: r.others
        }
    }

    /** The window in front changed. [system]: notification shade, lock screen or home screen. */
    fun onWindow(pkg: String, system: Boolean) {
        cur = pkg to system
        val want = target(pkg, system)
        // A package with no rate of its own still needs a withdrawal if we voted for it earlier.
        if (want == 0 && pkg !in voted) return
        val now = SystemClock.uptimeMillis()
        // The same vote again within a few seconds changes nothing; later ones refresh it in case a game overrode it.
        if (pkg == lastPkg && want == lastRate && now - lastAt < 4000) return
        lastPkg = pkg; lastRate = want; lastAt = now
        worker.execute {
            if (send(pkg, rateId(want))) { if (want == 0) voted -= pkg else voted += pkg }
        }
    }

    /** Settings changed: the next window gets a fresh vote. Turning the feature off withdraws every vote. */
    fun reset() {
        lastPkg = null; lastRate = -1
        val r = Store.current.refresh
        val drop = voted.filter { r.enabled.not() || (it !in r.apps && r.others == 0 && it != SYSTEMUI) }
        if (drop.isNotEmpty()) worker.execute { drop.forEach { if (send(it, 0)) voted -= it } }
        syncLock()
        cur?.let { onWindow(it.first, it.second) }
    }
    private var cur: Pair<String, Boolean>? = null

    /** Checks the connection, for the settings page. */
    fun probe() = worker.execute {
        // Withdrawing a vote for a package that doesn't exist changes nothing, so it's a safe test.
        send("com.pluskey.probe", 0)
    }

    /* ---------- lock screen ---------- */

    private val lockToken: IBinder = Binder()
    private var lockHeld = false
    private var locked = false
    private var app: Context? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            locked = when (i.action) {
                Intent.ACTION_USER_PRESENT -> false
                Intent.ACTION_SCREEN_OFF -> true
                else -> (c.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).isKeyguardLocked
            }
            syncLock()
        }
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        ctx.applicationContext.registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
    }

    /**
     * Holds a display-wide vote while the phone is locked (and while the screen turns off), so the lock screen
     * isn't stuck at 60 Hz when the phone's own setting is Standard. The vote is tied to this app's process:
     * if PlusKey is killed the phone drops it by itself.
     */
    private fun syncLock() {
        val r = Store.current.refresh
        val want = r.enabled && r.lockRate > 0 && locked
        if (want == lockHeld && !(want && r.lockRate != heldRate)) return
        val rate = r.lockRate
        worker.execute {
            resolveCodes()
            val b = binderFor(route.value) ?: directBinder() ?: shizukuBinder() ?: return@execute
            val ok = if (want) call(b, holdCode) { it.writeInt(1); it.writeInt(rateId(rate)); it.writeStrongBinder(lockToken) }
            else call(b, holdCode) { it.writeInt(0); it.writeInt(0); it.writeStrongBinder(lockToken) }
            if (ok != null) { lockHeld = want; heldRate = rate }
        }
    }
    private var heldRate = 0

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
