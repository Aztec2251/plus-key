package com.pluskey.watchlink

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.view.KeyEvent
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.pluskey.R
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Action
import com.pluskey.model.ActionType
import com.pluskey.model.Store
import com.pluskey.service.KeyService
import com.pluskey.toggles.Toggles
import com.pluskey.watch.PhoneInfo
import com.pluskey.watch.PhoneRequest
import com.pluskey.watch.WatchActionType
import com.pluskey.watch.WatchApp
import com.pluskey.watch.WatchConfig
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import com.pluskey.watch.WatchStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** The phone's side of the watch companion: synced watch config, the watch's apps, and running watch requests. */
object PhoneWatch {
    lateinit var store: WatchStore
    private lateinit var app: Context
    val apps = MutableStateFlow<List<WatchApp>>(emptyList())
    val connected = MutableStateFlow<List<String>>(emptyList())
    val watchVersion = MutableStateFlow<com.pluskey.watch.WatchVersion?>(null)
    /** Latest word on a watch update, for the Watch page. */
    val updateNote = MutableStateFlow<String?>(null)
    /** 0..1 while sending an update, else null. */
    val sending = MutableStateFlow<Float?>(null)

    @OptIn(FlowPreview::class)
    fun init(ctx: Context) {
        app = ctx.applicationContext
        store = WatchStore(app)
        // Listen while PlusKey is running too, not only through the manifest service: OnePlus phones can
        // refuse to start an app in the background for the watch, and then requests got lost.
        runCatching {
            com.google.android.gms.wearable.Wearable.getMessageClient(app).addListener { e -> onMessage(app, e.path, e.data, "message") }
            com.google.android.gms.wearable.Wearable.getDataClient(app).addListener { b ->
                b.forEach { ev ->
                    if (ev.type == DataEvent.TYPE_CHANGED && ev.dataItem.uri.path == WatchPaths.REQUEST)
                        WatchLink.jsonOf(ev.dataItem)?.let { onMessage(app, WatchPaths.RUN, it.toByteArray(), "data") }
                    if (ev.type == DataEvent.TYPE_CHANGED && ev.dataItem.uri.path == WatchPaths.WATCH_LOG)
                        WatchLink.jsonOf(ev.dataItem)?.let(::takeWatchLog)
                }
                b.release()
            }
        }
        // Third route, which nothing can block: read the watch's synced request straight from Play services' store.
        FlowEngine.scope.launch(Dispatchers.IO) {
            val power = app.getSystemService(android.os.PowerManager::class.java)
            while (true) {
                kotlinx.coroutines.delay(if (power.isInteractive) 1500 else 3000)
                if (connected.value.isEmpty()) continue
                WatchLink.getAll(app, WatchPaths.REQUEST).forEach { onMessage(app, WatchPaths.RUN, it.toByteArray(), "check") }
            }
        }
        FlowEngine.scope.launch {
            refresh()
            // Keep the watch's list of phone toggles and flows current.
            Store.config.map { c -> c.toggles.map { it.id to it.title } to c.flows.map { it.name } }
                .distinctUntilChanged().debounce(1500).collect { (t, f) ->
                    WatchLink.put(app, WatchPaths.PHONE_INFO, WatchJson.encodeToString(PhoneInfo.serializer(), PhoneInfo(t, f)))
                }
        }
    }

    /** Re-reads everything from the watch. */
    suspend fun refresh() {
        connected.value = WatchLink.connected(app)
        store.pull()
        WatchLink.getAll(app, WatchPaths.WATCH_APPS).firstOrNull()?.let(::takeApps)
        WatchLink.getAll(app, WatchPaths.VERSION).firstOrNull()?.let(::takeVersion)
        WatchLink.getAll(app, WatchPaths.WATCH_LOG).firstOrNull()?.let(::takeWatchLog)
        WatchLink.send(app, WatchPaths.HELLO)
    }

    fun takeVersion(json: String) {
        runCatching { watchVersion.value = WatchJson.decodeFromString(com.pluskey.watch.WatchVersion.serializer(), json) }
    }

    /** The watch app this phone app carries. */
    val bundledVersion get() = com.pluskey.BuildConfig.WATCH_VERSION
    val bundledName get() = com.pluskey.BuildConfig.VERSION_NAME

    /**
     * Sends the bundled watch app to the watch over the Wearable link; the watch installs it itself.
     * Returns a message for the user.
     */
    suspend fun pushUpdate(): String = withContext(Dispatchers.IO) {
        val nodes = runCatching {
            com.google.android.gms.wearable.Wearable.getNodeClient(app).connectedNodes.await()
        }.getOrDefault(emptyList())
        val node = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull() ?: return@withContext "No watch connected"
        val cc = com.google.android.gms.wearable.Wearable.getChannelClient(app)
        try {
            sending.value = 0f
            val total = (runCatching { app.assets.openFd("watch.apk").use { it.length } }.getOrNull()
                ?: app.assets.open("watch.apk").use { it.available().toLong() }).coerceAtLeast(1)
            val channel = cc.openChannel(node.id, WatchPaths.APK).await()
            cc.getOutputStream(channel).await().use { out ->
                app.assets.open("watch.apk").use { input ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        sending.value = sent.toFloat() / total
                    }
                }
            }
            "Sent to ${node.displayName}. It installs by itself; confirm on the watch if it asks."
        } catch (t: Throwable) {
            "Couldn't send it: ${t.message}"
        } finally {
            sending.value = null
        }
    }

    fun takeApps(json: String) {
        runCatching { apps.value = WatchJson.decodeFromString(ListSerializer(WatchApp.serializer()), json) }
    }

    private val seen = ArrayDeque<String>()

    /** True the first time a request id is seen (the live listener and the service both get each message). */
    @Synchronized private fun firstTime(id: String): Boolean {
        if (id in seen) return false
        seen.addLast(id); if (seen.size > 40) seen.removeFirst()
        return true
    }

    /** Last few requests from the watch, newest first, for the Watch page. */
    val log = MutableStateFlow<List<String>>(emptyList())
    /** The watch's own log of presses and requests. */
    val watchLog = MutableStateFlow<List<String>>(emptyList())

    fun takeWatchLog(json: String) {
        runCatching { watchLog.value = WatchJson.decodeFromString(ListSerializer(kotlinx.serialization.serializer<String>()), json) }
    }

    fun onMessage(ctx: Context, path: String, data: ByteArray, via: String) {
        if (path == WatchPaths.INSTALL_STATUS) { updateNote.value = String(data); return }
        if (path != WatchPaths.RUN) return
        val req = runCatching { WatchJson.decodeFromString(PhoneRequest.serializer(), String(data)) }.getOrNull() ?: return
        if (!firstTime(req.id)) return
        if (System.currentTimeMillis() - req.at > 60_000) return // stale (a synced copy that arrived late)
        if (req.type == WatchActionType.NONE) {
            // "Test the link" from the watch.
            note(ctx, req, "Link test", "got it by $via", false)
            return
        }
        addLog("got ${req.type.label} by $via, running it…")
        FlowEngine.scope.launch(Dispatchers.Main) {
            val res = runCatching { handle(ctx, req) }
            val text = res.getOrElse { "Failed: ${it.message}" }
            val failed = res.isFailure || text?.startsWith("Turn on") == true || text?.contains("failed") == true ||
                text?.startsWith("No ") == true || text?.contains("gone") == true
            note(ctx, req, req.type.label + " (by $via)", text, failed)
        }
    }

    private fun addLog(t: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        synchronized(this) { log.value = (listOf("$time  $t") + log.value).take(10) }
    }

    private fun note(ctx: Context, req: PhoneRequest, what: String, text: String?, failed: Boolean) {
        addLog("$what" + (text?.let { " → $it" } ?: " → done"))
        val reply = WatchJson.encodeToString(com.pluskey.watch.PhoneReply.serializer(),
            com.pluskey.watch.PhoneReply(req.id, if (req.type == WatchActionType.NONE) "Phone $text" else text ?: "", failed))
        FlowEngine.scope.launch(Dispatchers.IO) {
            launch { WatchLink.put(ctx, WatchPaths.REPLY, reply) }
            WatchLink.send(ctx, WatchPaths.RESULT, reply)
        }
    }

    /** Phone → watch test: the watch answers with a link test of its own, so both directions show here. */
    suspend fun testLink(): String {
        val nodes = WatchLink.connected(app)
        if (nodes.isEmpty()) return "No watch connected. Check that the watch is paired and nearby."
        val n = WatchLink.send(app, WatchPaths.PING)
        return if (n == 0) "Couldn't reach the watch (${nodes.joinToString()})."
        else "Asked the watch to answer. Its answer shows under \"Requests from the watch\" in a few seconds."
    }

    /** Asks the watch to open its "press a button" screen. */
    suspend fun learn(): Boolean = WatchLink.send(app, WatchPaths.LEARN) > 0

    /** Something the watch asked the phone to do. Returns a short reply for the watch. */
    suspend fun handle(ctx: Context, r: PhoneRequest): String? {
        val svc = KeyService.instance
        suspend fun action(a: Action): String? = withContext(Dispatchers.Main) {
            if (svc == null) "Turn on PlusKey's button access on the phone" else { svc.run(a); null }
        }
        return when (r.type) {
            WatchActionType.PHONE_TOGGLE -> {
                val t = Store.current.toggles.firstOrNull { it.id == r.arg } ?: return "That toggle is gone"
                val res = Toggles.flip(ctx, t)
                if (res.ok) "${t.title}: " + (if (t.isCycle) Toggles.valueLabel(t) else if (Toggles.isOn(t)) "on" else "off")
                else "${t.title} failed"
            }
            WatchActionType.PHONE_FLOW -> if (withContext(Dispatchers.Main) { FlowEngine.startByName(r.arg) }) "Running ${r.arg}" else "No flow called ${r.arg}"
            WatchActionType.PHONE_PLAY_PAUSE -> media(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            WatchActionType.PHONE_NEXT -> media(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
            WatchActionType.PHONE_PREVIOUS -> media(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            WatchActionType.PHONE_FLASHLIGHT -> withContext(Dispatchers.IO) { PhoneTorch.toggle(ctx) }
            WatchActionType.PHONE_ACTION -> runCatching { WatchJson.decodeFromString(Action.serializer(), r.arg) }.getOrNull()
                ?.let { if (it.type == ActionType.FLASHLIGHT) withContext(Dispatchers.IO) { PhoneTorch.toggle(ctx) } else action(it) }
                ?: "That action couldn't be read"
            WatchActionType.FIND_PHONE -> Finder.toggle(ctx)
            else -> null
        }
    }

    private fun media(ctx: Context, code: Int): String? {
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return null
    }
}

/** "Find my phone": rings at full alarm volume until stopped (from the watch again, or the notification). */
object Finder {
    private var ring: Ringtone? = null
    private var oldVolume = -1
    const val STOP = "com.pluskey.FIND_STOP"

    fun toggle(ctx: Context): String = if (ring?.isPlaying == true) { stop(ctx); "Stopped" } else { start(ctx); "Ringing your phone" }

    private fun start(ctx: Context) {
        val am = ctx.getSystemService(AudioManager::class.java)
        oldVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ring = RingtoneManager.getRingtone(ctx, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            isLooping = true
            play()
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("find", "Find my phone", NotificationManager.IMPORTANCE_HIGH))
        val stop = PendingIntent.getBroadcast(ctx, 9201, Intent(STOP).setPackage(ctx.packageName), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify(9201, android.app.Notification.Builder(ctx, "find").setSmallIcon(R.drawable.ic_launcher_mono)
                .setContentTitle("Found it?").setContentText("Tap to stop the ringing").setContentIntent(stop)
                .setDeleteIntent(stop).setOngoing(true).build())
        }
    }

    fun stop(ctx: Context) {
        ring?.stop(); ring = null
        if (oldVolume >= 0) ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0)
        oldVolume = -1
        ctx.getSystemService(NotificationManager::class.java).cancel(9201)
    }
}

class FinderStopReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) { if (i.action == Finder.STOP) Finder.stop(ctx) }
}

/** Messages and synced data from the watch. */
class PhoneWearService : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) = PhoneWatch.onMessage(applicationContext, e.path, e.data, "message")

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { ev ->
            if (ev.type != DataEvent.TYPE_CHANGED) return@forEach
            val json = WatchLink.jsonOf(ev.dataItem) ?: return@forEach
            when (ev.dataItem.uri.path) {
                WatchPaths.CONFIG -> runCatching { PhoneWatch.store.adopt(WatchJson.decodeFromString(WatchConfig.serializer(), json)) }
                WatchPaths.WATCH_APPS -> PhoneWatch.takeApps(json)
                WatchPaths.VERSION -> PhoneWatch.takeVersion(json)
                WatchPaths.WATCH_LOG -> PhoneWatch.takeWatchLog(json)
                WatchPaths.REQUEST -> PhoneWatch.onMessage(applicationContext, WatchPaths.RUN, json.toByteArray(), "data")
            }
        }
    }
}

/** The phone's flashlight for the watch. Works without the accessibility service; knows the real on/off state. */
object PhoneTorch {
    private var id: String? = null
    @Volatile private var on = false
    private var watching = false

    fun toggle(ctx: Context): String {
        val cm = ctx.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val cam = id ?: cm.cameraIdList.firstOrNull { c ->
            val ch = cm.getCameraCharacteristics(c)
            ch.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
        } ?: return "This phone has no flashlight"
        id = cam
        if (!watching) {
            watching = true
            cm.registerTorchCallback(object : android.hardware.camera2.CameraManager.TorchCallback() {
                override fun onTorchModeChanged(c: String, enabled: Boolean) { if (c == cam) on = enabled }
            }, android.os.Handler(android.os.HandlerThread("torch").apply { start() }.looper))
            Thread.sleep(60) // the callback reports the current state right away
        }
        val want = !on
        return runCatching { com.pluskey.service.Torch.set(ctx, cam, want); on = want; if (want) "Phone flashlight on" else "Phone flashlight off" }
            .getOrElse { "Flashlight failed: ${it.message}" }
    }
}
