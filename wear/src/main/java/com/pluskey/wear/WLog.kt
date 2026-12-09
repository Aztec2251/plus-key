package com.pluskey.wear

import android.util.Log
import com.pluskey.watch.WatchJson
import com.pluskey.watch.WatchLink
import com.pluskey.watch.WatchPaths
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** What the watch side did with each press, shown on the watch and on the phone's Watch page. */
object WLog {
    val lines = MutableStateFlow<List<String>>(emptyList())
    private var pushJob: Job? = null
    private val fmt = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

    fun add(text: String) {
        Log.i("PlusKeyW", text)
        val line = fmt.format(java.util.Date()) + "  " + text
        synchronized(this) { lines.value = (listOf(line) + lines.value).take(40) }
        if (!W.ready) return
        pushJob?.cancel()
        pushJob = W.scope.launch {
            delay(800)
            WatchLink.put(W.app, WatchPaths.WATCH_LOG, WatchJson.encodeToString(ListSerializer(String.serializer()), lines.value))
        }
    }
}
