package com.pluskey.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.pluskey.shell.Logcat
import kotlinx.coroutines.launch

/** Live system log, opened from the small "Logcat" button on the Terminal page. */
@Composable
fun LogcatView(mono: TextStyle) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines by Logcat.lines.collectAsState()
    val error by Logcat.error.collectAsState()
    val level by Logcat.level.collectAsState()
    val app by Logcat.app.collectAsState()
    val search by Logcat.search.collectAsState()
    val paused by Logcat.paused.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val list = rememberLazyListState()

    DisposableEffect(Unit) { Logcat.start(); onDispose { Logcat.stop() } }
    // Follow the newest line unless paused.
    LaunchedEffect(lines.size, paused) { if (!paused && lines.isNotEmpty()) list.scrollToItem(lines.size - 1) }
    fun refresh() = scope.launch { Logcat.poll() }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf('V' to "All", 'D' to "Debug", 'I' to "Info", 'W' to "Warn", 'E' to "Error").forEach { (c, l) ->
            FilterChip(level == c, { Logcat.level.value = c; refresh() }, { Text(l, maxLines = 1) }, Modifier.weight(1f))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ picking = true }, Modifier.weight(1f)) { Text(app?.let { Apps.label(ctx, it) } ?: "All apps", maxLines = 1) }
        if (app != null) TextButton({ Logcat.app.value = null; refresh() }) { Text("All") }
    }
    OutlinedTextField(search, { Logcat.search.value = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("Filter text") }, textStyle = mono)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxWidth().height(440.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xCC0B0B10))
            .padding(8.dp), state = list) {
            items(lines) { l ->
                Text(l.text, style = mono, softWrap = true, color = when (l.level) {
                    'E', 'F' -> Color(0xFFFF6B6B); 'W' -> Color(0xFFFFC24B); 'I' -> Color(0xFFE6E6EA)
                    'D' -> Color(0xFF8FB7FF); else -> Color(0xFF9A9AA6)
                }, modifier = Modifier.padding(vertical = 1.dp))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ Logcat.paused.value = !paused }, Modifier.weight(1f)) { Text(if (paused) "Resume" else "Pause") }
        OutlinedButton({ copyText(ctx, lines.joinToString("\n") { it.text }, "Log copied") }, Modifier.weight(1f),
            enabled = lines.isNotEmpty()) { Text("Copy") }
        OutlinedButton({ Logcat.clear() }, Modifier.weight(1f)) { Text("Clear") }
    }
    Text("${lines.size} lines · updates every 2 s while open", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (picking) AppPickerDialog("Only this app", everywhereOption = true, onPick = { p ->
        picking = false; Logcat.app.value = p; refresh()
    }, onDismiss = { picking = false })
}
