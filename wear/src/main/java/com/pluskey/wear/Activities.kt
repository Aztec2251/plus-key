package com.pluskey.wear

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import com.pluskey.watch.WatchKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The watch quick menu: tap one to run it. Opened by the "Quick menu" action. */
class QuickMenuActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WearTheme {
                val cfg by W.store.state.collectAsState()
                ScalingLazyColumn(Modifier.fillMaxSize()) {
                    item { ListHeader { Text("Quick menu") } }
                    if (cfg.quickMenu.isEmpty()) item { Text("Empty. Add items in PlusKey on the watch or phone.", textAlign = TextAlign.Center) }
                    items(cfg.quickMenu) { a ->
                        Chip(onClick = { finish(); WatchActions.run(applicationContext, a) }, label = { Text(a.title()) },
                            colors = ChipDefaults.primaryChipColors(), modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
        }
    }
}

/** Full white screen at full brightness, as a light. Tap to close. */
class LightActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        setContent { Box(Modifier.fillMaxSize().background(Color.White).clickable { finish() }) }
    }
}

/** "Press the button you want to use." Adds it to the watch's buttons. */
class LearnActivity : ComponentActivity() {
    private var got by mutableStateOf<String?>(null)

    private fun onKey(ev: KeyEvent) {
        if (got != null) return
        val label = WatchRecorder.label(ev.keyCode)
        got = label
        W.scope.launch {
            W.store.edit { c ->
                if (c.keys.any { it.keyCode == ev.keyCode && (it.scanCode == 0 || it.scanCode == ev.scanCode) }) c
                else c.copy(keys = c.keys + WatchKey(label = label, keyCode = ev.keyCode, scanCode = ev.scanCode))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchRecorder.learn(::onKey)
        setContent {
            WearTheme {
                LaunchedEffect(got) { if (got != null) { delay(1400); finish() } else { delay(15_000); finish() } }
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    val g = got
                    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (g == null) "Press the button you want to use" else "Added: $g",
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.title3)
                        if (g == null) androidx.wear.compose.material.CompactChip(onClick = { finish() },
                            label = { Text("Cancel") }, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            }
        }
    }

    // When the accessibility service is off, the screen itself still sees the press.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onKey(event)
        return true
    }

    override fun onDestroy() { WatchRecorder.stop(); super.onDestroy() }
}
