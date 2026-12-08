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

/** Messages and synced data from the phone. */
class WearListener : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        when (e.path) {
            WatchPaths.LEARN -> startActivity(Intent(this, LearnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            WatchPaths.RESULT -> WatchActions.toast(this, String(e.data))
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { ev ->
            if (ev.type != DataEvent.TYPE_CHANGED) return@forEach
            val json = WatchLink.jsonOf(ev.dataItem) ?: return@forEach
            when (ev.dataItem.uri.path) {
                WatchPaths.CONFIG -> runCatching { W.store.adopt(WatchJson.decodeFromString(WatchConfig.serializer(), json)) }
                WatchPaths.PHONE_INFO -> runCatching { W.phone.value = WatchJson.decodeFromString(PhoneInfo.serializer(), json) }
            }
        }
    }
}
