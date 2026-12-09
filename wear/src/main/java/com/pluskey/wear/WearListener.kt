package com.pluskey.wear

import android.content.Intent
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.pluskey.watch.PhoneInfo
import com.pluskey.watch.WatchConfig
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** Messages and synced data from the phone. */
class WearListener : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        when (e.path) {
            WatchPaths.LEARN -> startActivity(Intent(this, LearnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            WatchPaths.RESULT -> PhoneCall.onReply(this, e.data)
            WatchPaths.RELEASE -> android.os.Handler(mainLooper).post { WatchShizuku.setHold(false) }
            WatchPaths.PING -> PhoneCall.run(applicationContext, com.pluskey.watch.WatchActionType.NONE)
            WatchPaths.HELLO -> W.scope.launch { SelfUpdate.publishVersion(applicationContext); W.app.publishApps() }
        }
    }

    override fun onChannelOpened(channel: com.google.android.gms.wearable.ChannelClient.Channel) {
        if (channel.path != WatchPaths.APK) return
        val ctx = applicationContext
        W.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val input = com.google.android.gms.wearable.Wearable.getChannelClient(ctx).getInputStream(channel).await()
                SelfUpdate.install(ctx, input)
            }.onFailure { SelfUpdate.status(ctx, "Couldn't receive the update: ${it.message}") }
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { ev ->
            if (ev.type != DataEvent.TYPE_CHANGED) return@forEach
            val json = WatchLink.jsonOf(ev.dataItem) ?: return@forEach
            when (ev.dataItem.uri.path) {
                WatchPaths.CONFIG -> runCatching { W.store.adopt(WatchJson.decodeFromString(WatchConfig.serializer(), json)) }
                WatchPaths.REPLY -> PhoneCall.onReply(applicationContext, json.toByteArray())
                WatchPaths.PHONE_INFO -> runCatching { W.phone.value = WatchJson.decodeFromString(PhoneInfo.serializer(), json) }
            }
        }
    }
}
