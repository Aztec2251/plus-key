package com.pluskey.watch

import android.content.Context
import android.net.Uri
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

/** The Data Layer calls both apps use. Everything here swallows errors: no watch / no phone is a normal state. */
object WatchLink {
    /** Publishes [json] at [path] as this device's copy. */
    suspend fun put(ctx: Context, path: String, json: String) = runCatching {
        val req = PutDataMapRequest.create(path).apply {
            dataMap.putString("json", json)
            dataMap.putLong("at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(ctx).putDataItem(req).await()
    }.isSuccess

    /** Every copy of [path] on any device, as JSON strings. */
    suspend fun getAll(ctx: Context, path: String): List<String> = runCatching {
        val items = Wearable.getDataClient(ctx).getDataItems(Uri.parse("wear://*$path")).await()
        try {
            items.mapNotNull { DataMap.fromByteArray(it.data ?: return@mapNotNull null).getString("json") }
        } finally { items.release() }
    }.getOrDefault(emptyList())

    /** Sends a message to every connected device. Returns how many got it. */
    suspend fun send(ctx: Context, path: String, data: String = ""): Int = runCatching {
        val nodes = Wearable.getNodeClient(ctx).connectedNodes.await()
        nodes.count { n ->
            runCatching { Wearable.getMessageClient(ctx).sendMessage(n.id, path, data.toByteArray()).await() }.isSuccess
        }
    }.getOrDefault(0)

    /** Names of the connected devices. */
    suspend fun connected(ctx: Context): List<String> = runCatching {
        Wearable.getNodeClient(ctx).connectedNodes.await().map { it.displayName }
    }.getOrDefault(emptyList())

    /** The newest config among all copies. */
    suspend fun newestConfig(ctx: Context): WatchConfig? =
        getAll(ctx, WatchPaths.CONFIG).mapNotNull { runCatching { WatchJson.decodeFromString<WatchConfig>(it) }.getOrNull() }
            .maxByOrNull { it.updated }

    fun jsonOf(item: com.google.android.gms.wearable.DataItem): String? =
        runCatching { DataMap.fromByteArray(item.data ?: return null).getString("json") }.getOrNull()
}

/** Keeps one device's copy of the watch config in a file, and publishes it when it changes here. */
class WatchStore(private val ctx: Context) {
    private val file = java.io.File(ctx.filesDir, "watch_config.json")
    val state = kotlinx.coroutines.flow.MutableStateFlow(
        runCatching { WatchJson.decodeFromString<WatchConfig>(file.readText()) }.getOrDefault(WatchConfig()),
    )
    val current get() = state.value

    /** A change made on this device: saved, stamped and sent to the other. */
    suspend fun edit(f: (WatchConfig) -> WatchConfig) {
        val next = f(state.value).copy(updated = System.currentTimeMillis())
        write(next)
        WatchLink.put(ctx, WatchPaths.CONFIG, WatchJson.encodeToString(WatchConfig.serializer(), next))
    }

    /** A copy from the other device: taken if it's newer. */
    fun adopt(other: WatchConfig) {
        if (other.updated > state.value.updated) write(other)
    }

    /** Pulls the newest copy from the Data Layer (e.g. at start). */
    suspend fun pull() { WatchLink.newestConfig(ctx)?.let(::adopt) }

    private fun write(c: WatchConfig) {
        state.value = c
        runCatching { file.writeText(WatchJson.encodeToString(WatchConfig.serializer(), c)) }
    }
}
