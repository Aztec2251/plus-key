package com.pluskey.wear

import android.app.Application
import android.content.Intent
import com.pluskey.watch.PhoneInfo
import com.pluskey.watch.WatchApp
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import com.pluskey.watch.WatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer

/** App-wide state on the watch. */
object W {
    lateinit var app: WearApp
    val ready get() = ::app.isInitialized
    val store get() = app.store
    val phone = MutableStateFlow(PhoneInfo())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
}

class WearApp : Application() {
    lateinit var store: WatchStore

    override fun onCreate() {
        super.onCreate()
        W.app = this
        store = WatchStore(this)
        runCatching {
            com.google.android.gms.wearable.Wearable.getMessageClient(this).addListener { e ->
                if (e.path == WatchPaths.RESULT) PhoneCall.onReply(this, e.data)
            }
            com.google.android.gms.wearable.Wearable.getDataClient(this).addListener { b ->
                b.forEach { ev ->
                    if (ev.type == com.google.android.gms.wearable.DataEvent.TYPE_CHANGED && ev.dataItem.uri.path == WatchPaths.REPLY)
                        WatchLink.jsonOf(ev.dataItem)?.let { PhoneCall.onReply(this, it.toByteArray()) }
                }
                b.release()
            }
        }
        WatchShizuku.init(this)
        W.scope.launch {
            store.pull()
            WatchLink.getAll(this@WearApp, WatchPaths.PHONE_INFO).firstOrNull()?.let {
                runCatching { W.phone.value = WatchJson.decodeFromString(PhoneInfo.serializer(), it) }
            }
            publishApps()
            SelfUpdate.publishVersion(this@WearApp)
        }
    }

    /** Apps on the watch, so the phone app can offer them for "Open an app". */
    fun launchableApps(): List<WatchApp> {
        val pm = packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { WatchApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }.filter { it.pkg != packageName }.sortedBy { it.label.lowercase() }
    }

    suspend fun publishApps() {
        WatchLink.put(this, WatchPaths.WATCH_APPS, WatchJson.encodeToString(ListSerializer(WatchApp.serializer()), launchableApps()))
    }
}
