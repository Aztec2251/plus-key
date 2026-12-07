package com.pluskey.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pluskey.service.KeyService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A small popup over whatever is on screen (works on the lock screen too) that asks the user to
 * pick one option. Used by the Plus Key quick menu and the flow "Ask me" block.
 */
class ChoiceActivity : ComponentActivity() {
    companion object {
        private val pending = ConcurrentHashMap<Int, CompletableDeferred<Int?>>()
        private val ids = AtomicInteger()

        /** Shows the popup and waits for a choice: its index, or null if dismissed or timed out. */
        suspend fun ask(ctx: Context, title: String, options: List<String>, timeoutMs: Long = 60_000): Int? {
            val id = ids.incrementAndGet()
            val d = CompletableDeferred<Int?>()
            pending[id] = d
            val i = Intent(ctx, ChoiceActivity::class.java)
                .putExtra("id", id).putExtra("title", title).putExtra("options", options.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            val svc = KeyService.instance
            if (svc != null) svc.startIntent(i) else ctx.startActivity(i)
            return try { withTimeoutOrNull(timeoutMs) { d.await() } } finally { pending.remove(id) }
        }
    }

    private var id = 0
    private var answered = false

    private fun answer(v: Int?) {
        if (!answered) { answered = true; pending[id]?.complete(v) }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        id = intent.getIntExtra("id", 0)
        val title = intent.getStringExtra("title").orEmpty()
        val options = intent.getStringArrayExtra("options")?.toList().orEmpty()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF5A3C), surfaceContainerHigh = Color(0xFF1C1C20))) {
                AlertDialog(
                    onDismissRequest = { answer(null) },
                    title = { Text(title) },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            options.forEachIndexed { i, o ->
                                FilledTonalButton({ answer(i) }, Modifier.fillMaxWidth()) { Text(o, Modifier.padding(vertical = 4.dp)) }
                            }
                        }
                    },
                    confirmButton = { TextButton({ answer(null) }) { Text("Cancel") } },
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) answer(null) // left without choosing
    }
}
