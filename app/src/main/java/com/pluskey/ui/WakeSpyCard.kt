package com.pluskey.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pluskey.R
import com.pluskey.shell.AppOps
import com.pluskey.shell.WakeSpy
import kotlinx.coroutines.launch

/** Battery page: apps that wake the phone most, with a one-tap background restriction. */
@Composable
fun WakeSpyCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Pair<List<WakeSpy.Entry>, Double>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    val modes by AppOps.modes.collectAsState()
    var working by remember { mutableStateOf<String?>(null) }

    fun scan() {
        busy = true; error = null
        scope.launch {
            val r = WakeSpy.scan()
            if (r == null) error = "Needs Shizuku connected." else result = r
            busy = false
        }
    }

    IconSection(R.drawable.ic_t_eye, "Wake-up spy") {
        Text("Which apps wake your phone up the most (alarms that wake it from sleep), counted since the last restart. " +
            "Restricting one stops its background work until you allow it again.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val r = result
        if (r == null) Button({ scan() }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Scan") }
        else {
            val (list, hours) = r
            Text("Phone on for %.1f h · %d apps woke it".format(hours, list.size), style = MaterialTheme.typography.labelLarge)
            if (list.isEmpty()) Text("No wake-ups recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            (if (showAll) list else list.take(8)).forEach { e ->
                val label = remember(e.pkg) { Apps.label(ctx, e.pkg) }
                val icon = remember(e.pkg) {
                    runCatching { ctx.packageManager.getApplicationIcon(e.pkg).toBitmap(80, 80).asImageBitmap() }.getOrNull()
                }
                val restricted = AppOps.blocked(modes[e.pkg]?.get(AppOps.Op.RUN_ANY_IN_BACKGROUND))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Image(icon, null, Modifier.size(30.dp)) else Spacer(Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        val per = if (hours > 0.05) " · %.1f / hour".format(e.wakeups / hours) else ""
                        Text("${e.wakeups} wake-ups$per", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (e.pkg !in AppOps.PROTECTED) TextButton({
                        working = e.pkg
                        scope.launch {
                            AppOps.setOne(e.pkg, AppOps.Op.RUN_ANY_IN_BACKGROUND, if (restricted) AppOps.Mode.DEFAULT else AppOps.Mode.BLOCK)
                            working = null
                        }
                    }, enabled = working == null) {
                        Text(if (working == e.pkg) "…" else if (restricted) "Allow" else "Restrict",
                            color = if (restricted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.size > 8) OutlinedButton({ showAll = !showAll }, Modifier.weight(1f)) { Text(if (showAll) "Show fewer" else "Show all ${list.size}") }
                OutlinedButton({ scan() }, Modifier.weight(1f), enabled = !busy) { Text("Scan again") }
            }
        }
    }
}
