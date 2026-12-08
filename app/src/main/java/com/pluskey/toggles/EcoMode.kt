package com.pluskey.toggles

import android.content.Context
import com.pluskey.battery.Sample
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Eco mode: battery savings that don't go through Android's battery saver, so nothing is throttled, delayed or
 * blocked. What it does is up to you (Battery → Eco mode): a refresh-rate cap, deep sleep sooner, scanning
 * off, faster animations, dark mode, clearing background apps with the screen off. Everything it changes is
 * saved first and put back when it turns off.
 * Switched by "@app eco on|off|status" (the Eco mode toggle), the Battery page, or by itself below a level.
 */
object EcoMode {
    const val FLAG = "eco"
    private const val AUTO = "eco_auto"
    private const val SAVE = "/data/local/tmp/pluskey_eco"

    val state = MutableStateFlow(Toggles.flag(FLAG))
    val on get() = Toggles.flag(FLAG)

    suspend fun set(enable: Boolean, auto: Boolean = false): Toggles.Result {
        val e = Store.current.eco
        val cmd = if (enable) buildList {
            add("[ -f $SAVE ] || echo \"\$(settings get global wifi_scan_always_enabled) \$(settings get global ble_scan_always_enabled) " +
                "\$(settings get global window_animation_scale) \$(settings get global transition_animation_scale) " +
                "\$(settings get global animator_duration_scale) \$(cmd uimode night | grep -oE 'yes|no|auto|custom' | head -1)\" > $SAVE")
            if (e.scanOff) add("settings put global wifi_scan_always_enabled 0; settings put global ble_scan_always_enabled 0")
            if (e.fastAnim) add("settings put global window_animation_scale 0.5; settings put global transition_animation_scale 0.5; settings put global animator_duration_scale 0.5")
            if (e.darkMode) add("cmd uimode night yes")
        }.joinToString("\n") else
            "if [ -f $SAVE ]; then read w b a1 a2 a3 n < $SAVE; " +
                "${Sh.restore("global", "wifi_scan_always_enabled", "\$w")}; ${Sh.restore("global", "ble_scan_always_enabled", "\$b")}; " +
                "${Sh.restore("global", "window_animation_scale", "\$a1")}; ${Sh.restore("global", "transition_animation_scale", "\$a2")}; " +
                "${Sh.restore("global", "animator_duration_scale", "\$a3")}; " +
                "case \"\$n\" in yes|no|auto) cmd uimode night \"\$n\";; esac; rm $SAVE; fi; dumpsys deviceidle unforce >/dev/null 2>&1; true"
        val r = Toggles.exec(cmd)
        if (r.ok) {
            Toggles.setFlag(FLAG, enable)
            Toggles.setFlag(AUTO, enable && auto)
            state.value = enable
            RefreshRate.reset()
        }
        return Toggles.Result(r.ok, if (r.ok) (if (enable) "on" else "off") else r.output)
    }

    /** Refresh-rate cap while Eco is on; 0 = none. */
    fun cap() = if (on) Store.current.eco.refreshCap else 0

    /* ---------- screen off ---------- */

    private var job: Job? = null

    fun onScreen(@Suppress("UNUSED_PARAMETER") ctx: Context, screenOn: Boolean) {
        job?.cancel()
        if (!on) return
        val e = Store.current.eco
        job = FlowEngine.scope.launch {
            if (screenOn) {
                if (e.deepSleep) Toggles.exec("dumpsys deviceidle unforce")
                return@launch
            }
            // A minute's grace, so a quick look at the lock screen doesn't trigger anything.
            delay(60_000)
            val cmds = buildList {
                if (e.clearBackground) add("am kill-all")
                if (e.deepSleep) add("dumpsys deviceidle force-idle deep")
            }
            if (cmds.isNotEmpty()) Toggles.exec(cmds.joinToString("; "))
        }
    }

    /* ---------- automatic ---------- */

    private var lastPlugged: Boolean? = null

    fun onBattery(s: Sample) {
        val e = Store.current.eco
        val was = lastPlugged
        lastPlugged = s.plugged
        when {
            e.autoBelow > 0 && !s.plugged && s.level <= e.autoBelow && !on && was == false && !declined ->
                FlowEngine.scope.launch { set(true, auto = true) }
            e.offWhenCharging && s.plugged && was == false && on && Toggles.flag(AUTO) ->
                FlowEngine.scope.launch { set(false) }
        }
        if (s.plugged) declined = false
    }

    /** Turned off by hand while below the level: don't turn straight back on until the next charge. */
    private var declined = false
    fun userOff() { declined = true }
}
