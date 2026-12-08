package com.pluskey.toggles

import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Switches the screen between 60 Hz and the high rate as you move between apps, using OnePlus's
 * own setting (oplus_customize_screen_refresh_rate) plus peak_refresh_rate. The app in front comes
 * from the accessibility service; system UI and home screens can have their own rate.
 */
object RefreshRate {
    const val SYSTEMUI = "com.android.systemui"
    private var applied = -1
    private var job: Job? = null

    fun command(rate: Int, high: Int = Store.current.refresh.high) =
        if (rate == 60) "settings put secure oplus_customize_screen_refresh_rate 2; settings put system peak_refresh_rate 60.000004"
        else "settings put secure oplus_customize_screen_refresh_rate 0; settings put system peak_refresh_rate $high.0"

    /** What the screen should be at for this window. 0 = leave it alone. */
    fun target(pkg: String, system: Boolean): Int {
        val r = Store.current.refresh
        if (!r.enabled) return 0
        return when {
            system && r.systemOn -> r.systemRate
            else -> r.apps[pkg] ?: r.others
        }
    }

    /** Called when the window in front changes. [system]: notification shade, lock screen or home screen. */
    fun onWindow(pkg: String, system: Boolean) {
        val want = target(pkg, system)
        if (want == 0 || want == applied) return
        job?.cancel()
        // A short wait so quick hops (app → shade → app) don't flip the screen back and forth.
        job = FlowEngine.scope.launch {
            delay(120)
            if (Toggles.exec(command(want)).ok) applied = want
        }
    }

    /** Settings changed: forget what was applied so the next window re-applies. */
    fun reset() { applied = -1 }
}
