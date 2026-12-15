package com.pluskey.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pluskey.Announcements
import com.pluskey.Updater
import android.content.Context

/**
 * A short tour of the main pages. It opens once for everyone (the first time this version runs, even for people who
 * already had the app), and again from the menu. Every step can be skipped with Next; "Show later" brings it back the
 * next time the app opens; "Skip all" never shows it again unless [VERSION] goes up.
 */
object Tour {
    /** Raise this to show the tour to everyone again. */
    const val VERSION = 1

    /** Whether the tour is on screen right now. Set on launch when it's wanted, or from the menu. */
    var open by mutableStateOf(false)
    var index by mutableIntStateOf(0)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tour", Context.MODE_PRIVATE)

    fun wanted(ctx: Context) = prefs(ctx).getInt("done", 0) < VERSION

    /** Called on launch: opens the tour if it hasn't been finished or skipped for this version. */
    fun maybeOpen(ctx: Context) { if (wanted(ctx)) { index = 0; open = true } }

    /** From the menu: always opens it, from the first step. */
    fun replay() { index = 0; open = true }

    fun finish(ctx: Context) {
        prefs(ctx).edit().putInt("done", VERSION).apply()
        open = false
    }

    /** Hides it for this time only; it opens again on the next launch. */
    fun later() { open = false }

    class Step(val title: String, val body: String)

    val steps = listOf(
        Step("Welcome to Remapt",
            "A quick tour of the main parts. Tap Next to go on, or skip whenever you like. " +
                "You can open the tour again from the menu (☰) → Tour."),
        Step("Your buttons",
            "The Plus Key page has a card for each button. Tap a press to choose what it does, and turn on press patterns " +
                "for Morse-style presses. Every card's Light row sets the glow at the screen edge when that button is pressed."),
        Step("The quick menu",
            "Map a press to Quick menu and a menu pops out with your toggles and apps. Each app can have its own menu."),
        Step("Toggles",
            "Make switches from shell commands, or pick \"Create from a phone setting\" and change a setting in your phone's " +
                "Settings app. Any toggle can get its own Quick Settings tile."),
        Step("Flows",
            "Automations: when something happens (a time, an app opening, the battery, Wi-Fi), run steps. " +
                "Each block has its own Test button, so you can try it before you rely on it."),
        Step("Battery",
            "Charge sessions, screen-on and screen-off drain and battery health. Eco mode and bypass charging help the battery last."),
        Step("Settings and feedback",
            "Colors and the button light are under Settings → Look. Backups are there too. Found a bug or have an idea? " +
                "Tap the menu (☰) → Feedback. Thanks for trying Remapt!"),
    )
}

/** The tour pop-up. Waits while an update or an announcement is showing, so they never stack. */
@Composable
fun TourDialog() {
    val ctx = LocalContext.current
    val open = Tour.open
    val updatePrompt by Updater.prompt.collectAsState()
    val announcement by Announcements.current.collectAsState()
    if (!open || updatePrompt || announcement != null) return

    val i = Tour.index.coerceIn(0, Tour.steps.lastIndex)
    val step = Tour.steps[i]
    val last = i == Tour.steps.lastIndex
    AlertDialog(
        onDismissRequest = { Tour.later() },
        title = { Text(step.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${i + 1} of ${Tour.steps.size}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(step.body, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            FilledTonalButton({
                if (last) Tour.finish(ctx) else Tour.index = i + 1
            }) { Text(if (last) "Done" else "Next") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ Tour.later() }) { Text("Show later") }
                TextButton({ Tour.finish(ctx) }) { Text("Skip all") }
            }
        },
    )
}
