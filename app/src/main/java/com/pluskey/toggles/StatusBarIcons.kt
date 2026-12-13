package com.pluskey.toggles

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.provider.Settings
import com.pluskey.flow.FlowEngine
import com.pluskey.model.IconRule
import com.pluskey.model.LinkState
import com.pluskey.model.StatusIconsCfg
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Status bar icons by connection: hides SystemUI icon slots (the secure setting icon_blacklist) according to
 * the first situation that matches the Wi-Fi and Bluetooth state.
 *
 * It works from the state itself, not from connect/disconnect events: every change only starts a short
 * settle timer, and when it runs the actual state is read afresh and the matching icons applied. So the
 * order events arrive in (Wi-Fi lost before or after mobile data comes up, a roam between two access
 * points, a brief drop) can't leave the wrong icons showing.
 */
object StatusBarIcons {
    enum class Link { CONNECTED, ON, OFF }

    data class Now(val wifi: Link, val bt: Link, val rule: String?, val hidden: List<String>, val error: String? = null)

    /** Icons offered in the picker: SystemUI slot name to label. */
    val SLOTS = listOf(
        "wifi" to "Wi-Fi", "mobile" to "Mobile signal", "bluetooth" to "Bluetooth", "airplane" to "Airplane mode",
        "hotspot" to "Hotspot", "vpn" to "VPN", "data_saver" to "Data Saver", "location" to "Location",
        "alarm_clock" to "Alarm", "zen" to "Do Not Disturb", "volume" to "Vibrate / silent", "headset" to "Headphones",
        "nfc" to "NFC", "cast" to "Cast", "rotate" to "Rotation", "ethernet" to "Ethernet", "call_strength" to "Wi-Fi calling",
        "managed_profile" to "Work profile", "speakerphone" to "Speakerphone", "mute" to "Mic muted", "battery" to "Battery", "clock" to "Clock",
    )

    private const val KEY = "icon_blacklist"
    private const val PREF_MANAGED = "status_icons_managed"
    private const val SETTLE_MS = 1500L

    val now = MutableStateFlow<Now?>(null)

    private lateinit var app: Context
    private val wifiNets = mutableMapOf<Network, Boolean>() // network → has working internet
    private val btConnected = mutableSetOf<String>()
    private var job: Job? = null
    private var watching = false
    private var undo = mutableListOf<() -> Unit>()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        FlowEngine.scope.launch {
            Store.config.map { it.statusIcons }.distinctUntilChanged().collect { c ->
                if (c.enabled) watch() else unwatch()
                poke(0)
            }
        }
    }

    /** Something changed: apply once things have settled. */
    fun poke(wait: Long = SETTLE_MS) {
        job?.cancel()
        job = FlowEngine.scope.launch { delay(wait); apply() }
    }

    /** Screen on: check nothing else changed the setting behind our back. */
    fun onScreenOn() { if (Store.current.statusIcons.enabled) poke(300) }

    /* ---------- state ---------- */

    private fun wifiLink(): Link = when {
        // Connected means the phone is actually using it: a Wi-Fi network with working internet, or the main
        // network being Wi-Fi. Wi-Fi that's joined but has fallen back to mobile data counts as on, not connected.
        synchronized(wifiNets) { wifiNets.values.any { it } } || defaultIsWifi() -> Link.CONNECTED
        runCatching { app.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrDefault(false) -> Link.ON
        else -> Link.OFF
    }

    private fun defaultIsWifi(): Boolean = runCatching {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private fun btOn() = runCatching { Settings.Global.getInt(app.contentResolver, "bluetooth_on") != 0 }.getOrDefault(false)

    fun btAllowed() = android.os.Build.VERSION.SDK_INT < 31 ||
        app.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun btLink(): Link {
        if (!btOn()) return Link.OFF
        if (!btAllowed()) return Link.ON
        val any = synchronized(btConnected) { btConnected.isNotEmpty() } || runCatching {
            val a = app.getSystemService(BluetoothManager::class.java).adapter
            a.bondedDevices.any { d -> BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean }
        }.getOrDefault(false)
        return if (any) Link.CONNECTED else Link.ON
    }

    private fun LinkState.matches(l: Link) = when (this) {
        LinkState.ANY -> true
        LinkState.CONNECTED -> l == Link.CONNECTED
        LinkState.DISCONNECTED -> l != Link.CONNECTED
        LinkState.ON -> l == Link.ON
        LinkState.OFF -> l == Link.OFF
    }

    fun pick(c: StatusIconsCfg, wifi: Link, bt: Link): IconRule? = c.rules.firstOrNull { it.wifi.matches(wifi) && it.bt.matches(bt) }

    /* ---------- applying ---------- */

    private val prefs get() = app.getSharedPreferences("status_icons", Context.MODE_PRIVATE)

    private fun clean(slot: String) = slot.trim().filter { it.isLetterOrDigit() || it == '_' || it == '.' || it == '-' }

    private suspend fun apply() {
        val c = Store.current.statusIcons
        val wifi = wifiLink()
        val bt = btLink()
        val rule = if (c.enabled) pick(c, wifi, bt) else null
        val hide = if (!c.enabled) emptyList() else (rule?.hide ?: c.otherwise).map(::clean).filter { it.isNotEmpty() }.distinct()
        // Slots this feature looks after: anything in a situation now, or hidden by it before. Anything else in
        // the list (hidden by you some other way) is left alone.
        val before = prefs.getStringSet(PREF_MANAGED, emptySet()).orEmpty()
        val managed = before + c.rules.flatMap { it.hide } + c.otherwise
        val current = read()
        val others = current.filter { it !in managed }
        val want = (others + hide).distinct()
        var error: String? = null
        if (want.toSet() != current.toSet()) {
            if (!write(want)) error = "Couldn't change the status bar (is Shizuku running?)"
        }
        if (error == null) prefs.edit().putStringSet(PREF_MANAGED, if (c.enabled) hide.toSet() else emptySet()).apply()
        now.value = Now(wifi, bt, rule?.name?.ifBlank { "Situation ${c.rules.indexOf(rule) + 1}" } ?: if (c.enabled) "Everything else" else null, hide, error)
    }

    private suspend fun read(): List<String> {
        val v = runCatching { Settings.Secure.getString(app.contentResolver, KEY) }.getOrNull()
            ?: Toggles.exec("settings get secure $KEY").takeIf { it.ok }?.output?.takeIf { it != "null" }
        return v.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }
    }

    private suspend fun write(slots: List<String>): Boolean {
        val v = slots.joinToString(",")
        // Directly if PlusKey has been given WRITE_SECURE_SETTINGS, else through Shizuku.
        val direct = runCatching { Settings.Secure.putString(app.contentResolver, KEY, v) }.getOrDefault(false)
        if (direct) return true
        return Toggles.exec(if (v.isEmpty()) "settings delete secure $KEY" else "settings put secure $KEY '$v'").ok
    }

    /** Asks SystemUI which icon slots this phone has. */
    /**
     * This phone's status bar icon names, from SystemUI's dump. The dump is filtered in the shell: a whole SystemUI dump is
     * megabytes, too big to hand back to the app, which is why this used to fail. Null = Shizuku isn't connected.
     */
    suspend fun phoneSlots(): List<String>? {
        val ui = "dumpsys activity service com.android.systemui/.SystemUIService"
        val r = Toggles.exec("for a in StatusBarIconList StatusBarIconControllerImpl StatusBarIconController ''; do " +
            "o=\$($ui \$a 2>/dev/null | grep -i -A160 'icon slots' | head -400); " +
            "[ -n \"\$o\" ] && { echo \"\$o\"; break; }; done; " +
            "dumpsys statusbar 2>/dev/null | grep -E '^ +[A-Za-z0-9_.-]+ -> ' | head -200; true")
        if (!r.ok && r.output.contains("Shizuku", true)) return null
        return parseSlots(r.output)
    }

    /** Slot names from "icon slots" lists ("  3: (wifi) …") and the status bar service's "  wifi -> StatusBarIcon(…)" lines. */
    internal fun parseSlots(out: String): List<String> {
        val found = linkedSetOf<String>()
        var inSlots = false
        out.lines().forEach { line ->
            if (line.contains("icon slots", ignoreCase = true)) { inSlots = true; return@forEach }
            Regex("""^\s+([A-Za-z0-9_.\-]+) -> """).find(line)?.let { found += it.groupValues[1]; return@forEach }
            if (inSlots) {
                val m = Regex("""^\s*\[?\d+\]?\s*:\s*\(?([A-Za-z0-9_.\-]+)""").find(line)
                if (m != null) found += m.groupValues[1] else if (line.isNotBlank() && !line.startsWith(" ")) inSlots = false
            }
        }
        return found.filter { it.length in 2..40 && it != "null" }.toList()
    }

    /* ---------- watching ---------- */

    private fun watch() {
        if (watching) return
        watching = true
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { synchronized(wifiNets) { wifiNets.putIfAbsent(n, false) }; poke() }
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
                val ok = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (synchronized(wifiNets) { wifiNets.put(n, ok) } != ok) poke()
            }
            override fun onLost(n: Network) { synchronized(wifiNets) { wifiNets.remove(n) }; poke() }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
        // Any change of the main network too (Wi-Fi ↔ mobile data), as one more nudge to re-check.
        val def = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) = poke()
            override fun onLost(n: Network) = poke()
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = Unit
        }
        cm.registerDefaultNetworkCallback(def)
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val dev = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                val addr = runCatching { dev?.address }.getOrNull()
                when (i.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> addr?.let { synchronized(btConnected) { btConnected += it } }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> addr?.let { synchronized(btConnected) { btConnected -= it } }
                    BluetoothAdapter.ACTION_STATE_CHANGED ->
                        if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_OFF) synchronized(btConnected) { btConnected.clear() }
                }
                poke()
            }
        }
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED); addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(rx, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(rx, f)
        undo += { runCatching { cm.unregisterNetworkCallback(cb) }; runCatching { cm.unregisterNetworkCallback(def) }; runCatching { app.unregisterReceiver(rx) } }
    }

    private fun unwatch() {
        if (!watching) return
        watching = false
        undo.forEach { it() }
        undo.clear()
        synchronized(wifiNets) { wifiNets.clear() }
        synchronized(btConnected) { btConnected.clear() }
    }

    /** Re-reads the state now (e.g. after Bluetooth access was granted). */
    fun refresh() = poke(0)
}
