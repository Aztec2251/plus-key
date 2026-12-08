package com.pluskey.toggles

import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shell snippets shared by per-app display rules and gaming mode. */
internal object Sh {
    /** Highest refresh rate the panel supports, e.g. 120 or 165. */
    const val MAX = "max=\$(dumpsys display | grep -oE 'fps=[0-9.]+' | cut -d= -f2 | sort -n | tail -1); [ -z \"\$max\" ] && max=120"

    fun refresh(hz: String) = "settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz"

    /** Puts a saved setting back, or removes it if it wasn't set before. */
    fun restore(ns: String, key: String, v: String) =
        "if [ \"$v\" = null ] || [ -z \"$v\" ]; then settings delete $ns $key; else settings put $ns $key \"$v\"; fi"
}

/**
 * Per-app display: a refresh rate and/or brightness while a chosen app is open, put back as it
 * was when you leave it. The original values are saved on the phone so a restart can't lose them.
 */
object AppDisplay {
    private const val SAVE = "/data/local/tmp/pluskey_appdisp"
    private var applied: String? = null
    private var job: Job? = null

    fun onApp(pkg: String) {
        val rule = Store.current.appDisplay[pkg]?.takeIf { it.refresh != 0 || it.brightness >= 0 }
        if (rule == null && applied == null) return
        if (rule != null && applied == pkg) return
        job?.cancel()
        job = FlowEngine.scope.launch {
            if (applied != null && rule == null) { restore(); return@launch }
            if (rule == null) return@launch
            val cmds = buildList {
                // Save what's there now, once (switching between two rule apps keeps the first save).
                add("[ -f $SAVE ] || echo \"\$(settings get system peak_refresh_rate) \$(settings get system min_refresh_rate) " +
                    "\$(settings get system screen_brightness_mode) \$(settings get system screen_brightness)\" > $SAVE")
                when {
                    rule.refresh == -1 -> { add(Sh.MAX); add(Sh.refresh("\$max")) }
                    rule.refresh > 0 -> add(Sh.refresh("${rule.refresh}.0"))
                    else -> add("read p m bm b < $SAVE; ${Sh.restore("system", "peak_refresh_rate", "\$p")}; " +
                        Sh.restore("system", "min_refresh_rate", "\$m"))
                }
                if (rule.brightness >= 0) {
                    add("settings put system screen_brightness_mode 0")
                    add("cmd display set-brightness ${"%.3f".format(java.util.Locale.US, rule.brightness / 100f)}")
                } else add("read p m bm b < $SAVE; ${Sh.restore("system", "screen_brightness_mode", "\$bm")}; " +
                    Sh.restore("system", "screen_brightness", "\$b"))
            }
            if (Toggles.exec(cmds.joinToString("\n")).ok) applied = pkg
        }
    }

    private suspend fun restore() {
        val r = Toggles.exec("if [ -f $SAVE ]; then read p m bm b < $SAVE; " +
            "${Sh.restore("system", "peak_refresh_rate", "\$p")}; ${Sh.restore("system", "min_refresh_rate", "\$m")}; " +
            "${Sh.restore("system", "screen_brightness_mode", "\$bm")}; ${Sh.restore("system", "screen_brightness", "\$b")}; rm $SAVE; fi")
        if (r.ok) applied = null
    }
}

/**
 * Gaming mode: Do Not Disturb, the screen's top refresh rate, background apps cleared and an
 * optional different Plus Key single press, all at once. Off puts everything back.
 * Switched by "@app gaming on|off|status" (the Gaming mode toggle) or the Settings card.
 */
object GamingMode {
    const val FLAG = "gaming"
    private const val SAVE = "/data/local/tmp/pluskey_gaming"

    val on get() = Toggles.flag(FLAG)

    suspend fun set(enable: Boolean): Toggles.Result {
        val g = Store.current.gaming
        val cmd = if (enable) buildList {
            add("[ -f $SAVE ] || echo \"\$(settings get global zen_mode) \$(settings get system peak_refresh_rate) " +
                "\$(settings get system min_refresh_rate)\" > $SAVE")
            if (g.dnd) add("cmd notification set_dnd priority")
            if (g.maxRefresh) { add(Sh.MAX); add(Sh.refresh("\$max")) }
            if (g.clearBackground) add("am kill-all")
        }.joinToString("\n") else
            "if [ -f $SAVE ]; then read z p m < $SAVE; " +
                (if (g.dnd) "[ \"\$z\" = 0 ] && cmd notification set_dnd off; " else "") +
                "${Sh.restore("system", "peak_refresh_rate", "\$p")}; ${Sh.restore("system", "min_refresh_rate", "\$m")}; rm $SAVE; fi"
        val r = Toggles.exec(cmd)
        if (r.ok) Toggles.setFlag(FLAG, enable)
        return Toggles.Result(r.ok, if (r.ok) (if (enable) "on" else "off") else r.output)
    }
}
