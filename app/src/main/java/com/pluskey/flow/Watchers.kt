package com.pluskey.flow

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import com.pluskey.model.Block
import com.pluskey.model.Flow
import com.pluskey.model.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import kotlin.coroutines.resume
import kotlin.math.sqrt

/**
 * Listens for exactly the events that enabled flows use, and nothing else (no sensors or
 * receivers run when no flow needs them). Rebuilt whenever flows change.
 */
object Watchers {
    private val main = Handler(Looper.getMainLooper())
    private val undo = mutableListOf<() -> Unit>()

    /** Events right after (re)registering just describe the current state; they don't start flows. */
    private var quietUntil = 0L
    private fun emit(event: String, data: Map<String, String>) {
        if (System.currentTimeMillis() < quietUntil) return
        FlowEngine.emit(event, data)
    }

    // remembered between events, to detect "crossing" a level
    private var lastBattery = -1
    private var lastTemp = Int.MIN_VALUE
    private var lastLux = -1f
    private var lastMedia = false

    fun sync(ctx: Context, flows: List<Flow>) {
        undo.forEach { runCatching { it() } }
        undo.clear()
        quietUntil = System.currentTimeMillis() + 1500
        val triggers = flows.filter { it.enabled }.flatMap { f -> f.triggers.filter { it.on }.map { f to it } }
        val types = triggers.map { it.second.type }.toSet()

        receivers(ctx, types)
        if ("t_wifi" in types) wifi(ctx)
        if ("t_mobile" in types) mobile(ctx)
        if ("t_internet" in types) internet(ctx)
        if ("t_headphones" in types) headphones(ctx)
        runCatching {
            ctx.packageManager.setComponentEnabledSetting(android.content.ComponentName(ctx, com.pluskey.ui.NfcActivity::class.java),
                if ("t_nfc" in types) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP)
        }
        if ("t_media" in types) media(ctx)
        triggers.filter { it.second.type == "t_setting" }.map { it.second }.forEach { setting(ctx, it) }
        sensors(ctx, triggers.map { it.second }.filter { it.type in setOf("t_shake", "t_flip", "t_proximity", "t_light") })
        Alarms.sync(ctx, triggers)
    }

    // ---------- broadcasts ----------

    private fun receivers(ctx: Context, types: Set<String>) {
        val f = IntentFilter()
        if ("t_screen" in types) listOf(Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT).forEach(f::addAction)
        if ("t_charger" in types) listOf(Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED).forEach(f::addAction)
        if ("t_battery" in types || "t_temp" in types) f.addAction(Intent.ACTION_BATTERY_CHANGED)
        if ("t_saver" in types) f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if ("t_airplane" in types) f.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        if ("t_ringer" in types) f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        if ("t_dnd" in types) f.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        if ("t_bt_device" in types) listOf(BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED).forEach(f::addAction)
        if (f.countActions() > 0) register(ctx, f) { i -> onBroadcast(ctx, i) }

        if ("t_installed" in types) {
            val pf = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED); addDataScheme("package")
            }
            register(ctx, pf) { i ->
                if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return@register
                val pkg = i.data?.schemeSpecificPart ?: return@register
                emit("t_installed", mapOf("state" to if (i.action == Intent.ACTION_PACKAGE_ADDED) "installed" else "removed", "app" to pkg))
            }
        }
    }

    private fun register(ctx: Context, f: IntentFilter, on: (Intent) -> Unit) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = on(i) }
        ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
        undo += { ctx.unregisterReceiver(r) }
    }

    @SuppressLint("MissingPermission")
    private fun onBroadcast(ctx: Context, i: Intent) {
        when (i.action) {
            Intent.ACTION_SCREEN_ON -> emit("t_screen", mapOf("state" to "on"))
            Intent.ACTION_SCREEN_OFF -> emit("t_screen", mapOf("state" to "off"))
            Intent.ACTION_USER_PRESENT -> emit("t_screen", mapOf("state" to "unlocked"))
            Intent.ACTION_POWER_CONNECTED -> emit("t_charger", mapOf("state" to "connected"))
            Intent.ACTION_POWER_DISCONNECTED -> emit("t_charger", mapOf("state" to "disconnected"))
            Intent.ACTION_BATTERY_CHANGED -> {
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val prev = lastBattery
                lastBattery = level
                if (prev >= 0 && prev != level) FlowEngine.emit("t_battery", mapOf("prev" to "$prev", "level" to "$level"))
                val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                if (temp != Int.MIN_VALUE) {
                    val pt = lastTemp
                    lastTemp = temp
                    if (pt != Int.MIN_VALUE && pt != temp)
                        FlowEngine.emit("t_temp", mapOf("prev" to "$pt", "now" to "$temp", "temp" to "%.1f".format(temp / 10.0)))
                }
            }
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> emit("t_saver",
                mapOf("state" to if (ctx.getSystemService(PowerManager::class.java).isPowerSaveMode) "on" else "off"))
            Intent.ACTION_AIRPLANE_MODE_CHANGED -> emit("t_airplane", mapOf("state" to if (i.getBooleanExtra("state", false)) "on" else "off"))
            AudioManager.RINGER_MODE_CHANGED_ACTION -> emit("t_ringer", mapOf("state" to when (i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                AudioManager.RINGER_MODE_SILENT -> "silent"; AudioManager.RINGER_MODE_VIBRATE -> "vibrate"; else -> "normal"
            }))
            NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> emit("t_dnd", mapOf("state" to
                if (ctx.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL) "on" else "off"))
            BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                val dev = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                val name = runCatching { dev?.name }.getOrNull() ?: dev?.address ?: ""
                emit("t_bt_device", mapOf("state" to if (i.action == BluetoothDevice.ACTION_ACL_CONNECTED) "connected" else "disconnected", "device" to name))
            }
        }
    }

    // ---------- Wi-Fi, mobile data, internet ----------

    private fun mobile(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { main.post { emit("t_mobile", mapOf("state" to "connected")) } }
            override fun onLost(network: Network) { main.post { emit("t_mobile", mapOf("state" to "disconnected")) } }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cb)
        undo += { cm.unregisterNetworkCallback(cb) }
    }

    private fun internet(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        var online: Boolean? = null
        fun report(now: Boolean) {
            if (online == now) return
            val first = online == null
            online = now
            if (!first) emit("t_internet", mapOf("state" to if (now) "online" else "offline"))
        }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                main.post { report(ok) }
            }
            override fun onLost(network: Network) { main.post { report(false) } }
        }
        cm.registerDefaultNetworkCallback(cb)
        undo += { cm.unregisterNetworkCallback(cb) }
    }

    private fun wifi(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        // Reports the settled state, not raw events: a roam between access points (new network before the old
        // one is lost) or a quick drop and reconnect no longer fires a stray "disconnected" after "connected".
        val nets = mutableSetOf<Network>()
        var reported: Boolean? = null
        var pending: kotlinx.coroutines.Job? = null
        fun settle() {
            pending?.cancel()
            pending = FlowEngine.scope.launch {
                delay(1200)
                val up = synchronized(nets) { nets.isNotEmpty() }
                if (up == reported) return@launch
                reported = up
                if (up) {
                    // Look up the network name through Shizuku, then report it as {ssid}.
                    val ssid = runCatching { NetInfo.wifi()?.ssid }.getOrNull().orEmpty()
                    emit("t_wifi", mapOf("state" to "connected", "ssid" to ssid))
                } else main.post { emit("t_wifi", mapOf("state" to "disconnected")) }
            }
        }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { synchronized(nets) { nets += network }; settle() }
            override fun onLost(network: Network) { synchronized(nets) { nets -= network }; settle() }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
        undo += { cm.unregisterNetworkCallback(cb) }
    }

    // ---------- audio ----------

    private val headphoneTypes = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
    )

    fun headphonesConnected(ctx: Context) =
        ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in headphoneTypes }

    private fun headphones(ctx: Context) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                added.firstOrNull { it.type in headphoneTypes && it.isSink }?.let {
                    emit("t_headphones", mapOf("state" to "connected", "device" to it.productName.toString()))
                }
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                removed.firstOrNull { it.type in headphoneTypes && it.isSink }?.let {
                    emit("t_headphones", mapOf("state" to "disconnected", "device" to it.productName.toString()))
                }
            }
        }
        am.registerAudioDeviceCallback(cb, main)
        undo += { am.unregisterAudioDeviceCallback(cb) }
    }

    private fun media(ctx: Context) {
        val am = ctx.getSystemService(AudioManager::class.java)
        lastMedia = am.isMusicActive
        var pendingStop: Runnable? = null
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                val playing = configs.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA } && am.isMusicActive
                if (playing) {
                    pendingStop?.let(main::removeCallbacks); pendingStop = null
                    if (!lastMedia) { lastMedia = true; FlowEngine.emit("t_media", mapOf("state" to "playing")) }
                } else if (lastMedia && pendingStop == null) {
                    // Track changes stop playback for a moment: only count it after 2 s of silence.
                    pendingStop = Runnable {
                        pendingStop = null
                        if (!am.isMusicActive) { lastMedia = false; FlowEngine.emit("t_media", mapOf("state" to "stopped")) }
                    }.also { main.postDelayed(it, 2000) }
                }
            }
        }
        am.registerAudioPlaybackCallback(cb, main)
        undo += { am.unregisterAudioPlaybackCallback(cb); pendingStop?.let(main::removeCallbacks) }
    }

    // ---------- settings ----------

    fun settingsUri(ns: String, key: String) = when (ns) {
        "secure" -> Settings.Secure.getUriFor(key)
        "global" -> Settings.Global.getUriFor(key)
        else -> Settings.System.getUriFor(key)
    }

    fun readSetting(ctx: Context, ns: String, key: String): String? = runCatching {
        when (ns) {
            "secure" -> Settings.Secure.getString(ctx.contentResolver, key)
            "global" -> Settings.Global.getString(ctx.contentResolver, key)
            else -> Settings.System.getString(ctx.contentResolver, key)
        }
    }.getOrNull()

    private fun setting(ctx: Context, t: Block) {
        val ns = t.p["ns"] ?: "system"
        val key = t.p["key"]?.trim().orEmpty()
        if (key.isEmpty()) return
        var last = readSetting(ctx, ns, key)
        val obs = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                val now = readSetting(ctx, ns, key)
                if (now == last) return
                last = now
                FlowEngine.emit("t_setting", mapOf("ns" to ns, "key" to key, "value" to (now ?: "")))
            }
        }
        ctx.contentResolver.registerContentObserver(settingsUri(ns, key), false, obs)
        undo += { ctx.contentResolver.unregisterContentObserver(obs) }
    }

    // ---------- sensors ----------

    private fun sensors(ctx: Context, used: List<Block>) {
        if (used.isEmpty()) return
        val sm = ctx.getSystemService(SensorManager::class.java)
        val types = used.map { it.type }.toSet()

        if ("t_shake" in types || "t_flip" in types) {
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            var lastPeak = 0L; var peaks = 0; var lastShake = 0L
            var faceState = ""; var faceSince = 0L; var faceSent = ""
            val shakeLimits = used.filter { it.type == "t_shake" }.map {
                when (it.p["sensitivity"]) { "low" -> 2.6f; "high" -> 1.7f; else -> 2.1f }
            }
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
                    val now = System.currentTimeMillis()
                    if (shakeLimits.isNotEmpty()) {
                        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                        if (g > shakeLimits.min()) {
                            if (now - lastPeak > 120) { peaks = if (now - lastPeak < 600) peaks + 1 else 1; lastPeak = now }
                            if (peaks >= 3 && now - lastShake > 1500) {
                                lastShake = now; peaks = 0
                                FlowEngine.emit("t_shake", mapOf("force" to "%.1f".format(g)))
                            }
                        }
                    }
                    if ("t_flip" in types) {
                        val s = when { z < -8.5f -> "down"; z > 8.5f -> "up"; else -> "" }
                        if (s != faceState) { faceState = s; faceSince = now }
                        if (s.isNotEmpty() && s != faceSent && now - faceSince > 700) {
                            val first = faceSent.isEmpty()
                            faceSent = s
                            if (!first || s == "down") FlowEngine.emit("t_flip", mapOf("state" to s))
                        }
                    }
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            if (accel != null) {
                sm.registerListener(l, accel, if (shakeLimits.isNotEmpty()) SensorManager.SENSOR_DELAY_UI else SensorManager.SENSOR_DELAY_NORMAL)
                undo += { sm.unregisterListener(l) }
            }
        }
        if ("t_proximity" in types) sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { s ->
            var last = ""
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val now = if (e.values[0] < s.maximumRange) "near" else "far"
                    if (now != last) { val first = last.isEmpty(); last = now; if (!first) FlowEngine.emit("t_proximity", mapOf("state" to now)) }
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
            undo += { sm.unregisterListener(l) }
        }
        if ("t_light" in types) sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { s ->
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    val prev = lastLux
                    lastLux = e.values[0]
                    if (prev >= 0) FlowEngine.emit("t_light", mapOf("prev" to "$prev", "lux" to "${lastLux}"))
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
            undo += { sm.unregisterListener(l); lastLux = -1f }
        }
    }

    /** One reading from a sensor (for conditions and the Read sensor block); null if none in time. */
    suspend fun readSensor(ctx: Context, type: Int): FloatArray? {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val s = sm.getDefaultSensor(type) ?: return null
        return withTimeoutOrNull(2000) {
            suspendCancellableCoroutine { c ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        sm.unregisterListener(this)
                        if (c.isActive) c.resume(e.values.clone())
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                sm.registerListener(l, s, SensorManager.SENSOR_DELAY_FASTEST)
                c.invokeOnCancellation { sm.unregisterListener(l) }
            }
        }
    }

    fun proximityMax(ctx: Context) = ctx.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_PROXIMITY)?.maximumRange ?: 5f
}

/** Exact alarms for "Time of day" and "Every … minutes" triggers. */
object Alarms {
    private const val ACTION = "com.pluskey.FLOW_ALARM"
    private val scheduled = mutableSetOf<Int>()

    fun sync(ctx: Context, triggers: List<Pair<Flow, Block>>) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        scheduled.forEach { am.cancel(pending(ctx, it, null, null)) }
        scheduled.clear()
        triggers.filter { it.second.type == "t_time" || it.second.type == "t_interval" }.forEach { (f, t) -> schedule(ctx, f, t) }
    }

    private fun pending(ctx: Context, code: Int, flowId: String?, blockId: String?): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION)
        if (flowId != null) i.putExtra("flow", flowId).putExtra("block", blockId)
        return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun schedule(ctx: Context, f: Flow, t: Block) {
        val at = next(t) ?: return
        val am = ctx.getSystemService(AlarmManager::class.java)
        val code = t.id.hashCode()
        val pi = pending(ctx, code, f.id, t.id)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        scheduled += code
    }

    /** Next time this trigger should fire (ms since epoch). */
    fun next(t: Block, from: Long = System.currentTimeMillis()): Long? {
        if (t.type == "t_interval") {
            val min = (t.p["minutes"] ?: "15").toDoubleOrNull()?.coerceAtLeast(1.0) ?: return null
            return from + (min * 60_000).toLong()
        }
        val (h, m) = (t.p["time"] ?: "07:00").split(':').let { (it.getOrNull(0)?.trim()?.toIntOrNull() ?: return null) to (it.getOrNull(1)?.trim()?.toIntOrNull() ?: 0) }
        val days = (t.p["days"] ?: "1234567").ifEmpty { "1234567" }
        val c = Calendar.getInstance().apply {
            timeInMillis = from
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        repeat(8) {
            // Calendar: Sunday = 1 … Saturday = 7; ours: Monday = 1 … Sunday = 7
            val ours = ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1).toString()
            if (c.timeInMillis > from && days.contains(ours)) return c.timeInMillis
            c.add(Calendar.DAY_OF_MONTH, 1)
        }
        return null
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val f = Store.current.flows.firstOrNull { it.id == i.getStringExtra("flow") } ?: return
        val t = f.triggers.firstOrNull { it.id == i.getStringExtra("block") } ?: return
        if (!f.enabled || !t.on) return
        Alarms.schedule(ctx, f, t)
        FlowEngine.start(f, mapOf("trigger" to (Blocks[t.type]?.label ?: "Time")))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED) FlowEngine.emit("t_boot", emptyMap())
    }
}
