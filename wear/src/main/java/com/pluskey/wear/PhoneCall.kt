package com.pluskey.wear

import android.content.Context
import com.pluskey.watch.PhoneReply
import com.pluskey.watch.PhoneRequest
import com.pluskey.watch.WatchActionType
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Asks the phone to do something and tells you if it didn't happen. */
object PhoneCall {
    private val waiting = java.util.concurrent.ConcurrentHashMap<String, WatchActionType>()

    fun run(ctx: Context, type: WatchActionType, arg: String = "") {
        val req = PhoneRequest(type, arg)
        waiting[req.id] = type
        W.scope.launch {
            val json = WatchJson.encodeToString(PhoneRequest.serializer(), req)
            launch { WLog.add("phone request ${type.label}: data copy " + (if (WatchLink.put(ctx, WatchPaths.REQUEST, json)) "saved" else "FAILED")) }
            val n = WatchLink.send(ctx, WatchPaths.RUN, json)
            WLog.add("phone request ${type.label}: message reached $n device(s)")
            if (n == 0 && WatchLink.connected(ctx).isEmpty()) {
                waiting.remove(req.id)
                WatchActions.toast(ctx, "Phone isn't connected")
                return@launch
            }
            delay(6000)
            if (waiting.remove(req.id) != null) WLog.add("phone request ${type.label}: no answer in 6 s")
            else return@launch
            WatchActions.toast(ctx, "Your phone didn't answer. Open PlusKey on the phone and let it run in the background.")
        }
    }

    /** A reply from the phone (old phone versions send plain text). */
    fun onReply(ctx: Context, data: ByteArray) {
        val s = String(data)
        val r = runCatching { WatchJson.decodeFromString(PhoneReply.serializer(), s) }.getOrNull()
        if (r == null) { if (s.isNotBlank()) WatchActions.toast(ctx, s); return }
        if (waiting.remove(r.id) == null && r.id.isNotEmpty()) return // already answered (two listeners)
        WLog.add("phone answered: " + r.text.ifEmpty { "done" })
        if (r.text.isNotEmpty()) WatchActions.toast(ctx, r.text)
    }
}
