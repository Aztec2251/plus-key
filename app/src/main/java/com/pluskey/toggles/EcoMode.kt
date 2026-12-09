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

    /* ---------- saving and putting back ---------- */

    private const val DIR = "/data/local/tmp/pkeco"
    private const val FLAG_OFF_APPLIED = "eco_screenoff_applied"

    /** A setting changed, with its old value kept on the phone (so even a restart can't lose it). */
    private fun put(ns: String, key: String, v: String) =
        "f=$DIR/s_${ns}_$key; [ -f \$f ] || settings get $ns $key > \$f; settings put $ns $key $v"
    private fun back(ns: String, key: String) =
        "f=$DIR/s_${ns}_$key; if [ -f \$f ]; then v=\$(cat \$f); ${Sh.restore(ns, key, "\$v")}; rm \$f; fi"

    /** The same for Doze's timers, which live in device_config. */
    private fun doze(key: String, v: Long) =
        "f=$DIR/d_$key; [ -f \$f ] || device_config get device_idle $key > \$f; device_config put device_idle $key $v"
    private fun dozeBack(key: String) =
        "f=$DIR/d_$key; if [ -f \$f ]; then v=\$(cat \$f); if [ \"\$v\" = null ] || [ -z \"\$v\" ]; then " +
            "device_config delete device_idle $key; else device_config put device_idle $key \"\$v\"; fi; rm \$f; fi"

    private val QUICK = listOf("light_after_inactive_to", "inactive_to", "sensing_to", "locating_to", "motion_inactive_to",
        "idle_after_inactive_to", "quick_doze_delay_to")
    private val LONG = listOf("light_idle_to", "light_max_idle_to", "idle_to", "max_idle_to")
    private val SETTINGS = listOf("global" to "window_animation_scale", "global" to "transition_animation_scale",
        "global" to "animator_duration_scale", "system" to "haptic_feedback_enabled", "system" to "screen_off_timeout")

    suspend fun set(enable: Boolean, auto: Boolean = false): Toggles.Result {
        val e = Store.current.eco
        val cmd = if (enable) buildList {
            add("mkdir -p $DIR")
            // Older saves (scanning, animations, dark mode) keep their own file.
            add("[ -f $SAVE ] || echo \"\$(settings get global wifi_scan_always_enabled) \$(settings get global ble_scan_always_enabled) " +
                "\$(settings get global window_animation_scale) \$(settings get global transition_animation_scale) " +
                "\$(settings get global animator_duration_scale) \$(cmd uimode night | grep -oE 'yes|no|auto|custom' | head -1)\" > $SAVE")
            if (e.scanOff) add("settings put global wifi_scan_always_enabled 0; settings put global ble_scan_always_enabled 0")
            val anim = when { e.noAnim -> "0"; e.fastAnim -> "0.5"; else -> null }
            if (anim != null) add("settings put global window_animation_scale $anim; settings put global transition_animation_scale $anim; settings put global animator_duration_scale $anim")
            if (e.darkMode) add("cmd uimode night yes")
            if (e.hapticsOff) add(put("system", "haptic_feedback_enabled", "0"))
            if (e.shortTimeout) add(put("system", "screen_off_timeout", "30000"))
            // Android's own Doze, made quick: it starts sleeping straight after the screen goes off and skips the
            // motion and location checks, so after each check-in it's back in deep sleep at once.
            if (e.quickDoze) {
                val d = e.sleepDelaySec.coerceIn(15, 600) * 1000L
                add(doze("light_after_inactive_to", d)); add(doze("inactive_to", d)); add(doze("sensing_to", 0))
                add(doze("locating_to", 0)); add(doze("motion_inactive_to", 0)); add(doze("idle_after_inactive_to", 0))
                add(doze("quick_doze_delay_to", d))
            }
            // Longer sleeps between check-ins: 15 min → 1 h light, 1 h → 2 h first deep, up to 12 h.
            if (e.longerSleep) {
                add(doze("light_idle_to", 15 * 60_000L)); add(doze("light_max_idle_to", 60 * 60_000L))
                add(doze("idle_to", 2 * 3_600_000L)); add(doze("max_idle_to", 12 * 3_600_000L))
            }
            if (e.dataSaver) add("cmd netpolicy get restrict-background | grep -q enabled || { touch $DIR/datasaver; cmd netpolicy set restrict-background true; }")
        }.joinToString("\n") else buildList {
            add("if [ -f $SAVE ]; then read w b a1 a2 a3 n < $SAVE; " +
                "${Sh.restore("global", "wifi_scan_always_enabled", "\$w")}; ${Sh.restore("global", "ble_scan_always_enabled", "\$b")}; " +
                "${Sh.restore("global", "window_animation_scale", "\$a1")}; ${Sh.restore("global", "transition_animation_scale", "\$a2")}; " +
                "${Sh.restore("global", "animator_duration_scale", "\$a3")}; " +
                "case \"\$n\" in yes|no|auto) cmd uimode night \"\$n\";; esac; rm $SAVE; fi")
            // Everything else is put back from its own file, whatever the settings say now.
            SETTINGS.forEach { (ns, k) -> add(back(ns, k)) }
            (QUICK + LONG).forEach { add(dozeBack(it)) }
            add("[ -f $DIR/datasaver ] && { cmd netpolicy set restrict-background false; rm $DIR/datasaver; }")
            add(SCREEN_ON)
        }.joinToString("\n")
        val r = Toggles.exec(cmd + "\ntrue")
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

    /** Apps never held back in the background: messengers, calls, maps, music players and these system pieces. */
    private val KEEP = listOf(
        "com.pluskey", "moe.shizuku.privileged.api", "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
        "org.thoughtcrime.securesms", "com.facebook.orca", "com.discord", "com.google.android.gm", "com.google.android.apps.messaging",
        "com.google.android.dialer", "com.google.android.apps.maps", "com.waze", "com.spotify.music", "com.google.android.apps.youtube.music",
        "com.snapchat.android", "com.instagram.android", "com.microsoft.teams", "com.Slack", "com.google.android.calendar",
        "com.google.android.deskclock", "com.oneplus.deskclock", "com.google.android.inputmethod.latin", "com.samsung.android.app.watchmanager",
        "com.google.android.wearable.app", "com.oneplus.health", "com.heytap.health",
    )

    /** Undoes everything done at screen off. Safe to run when nothing was done. */
    private const val SCREEN_ON = "dumpsys deviceidle unforce >/dev/null 2>&1; " +
        "if [ -f $DIR/bg ]; then while read p m; do cmd appops set \$p RUN_ANY_IN_BACKGROUND \${m:-default}; done < $DIR/bg; rm $DIR/bg; fi; " +
        "[ -f $DIR/loc ] && { cmd location set-location-enabled true; rm $DIR/loc; }; true"

    fun onScreen(@Suppress("UNUSED_PARAMETER") ctx: Context, screenOn: Boolean) {
        job?.cancel()
        if (screenOn) {
            // Put back whatever screen-off did, even if Eco was switched off in between.
            if (on || Toggles.flag(FLAG_OFF_APPLIED)) job = FlowEngine.scope.launch {
                if (Toggles.exec(SCREEN_ON).ok) Toggles.setFlag(FLAG_OFF_APPLIED, false)
            }
            return
        }
        if (!on) return
        val e = Store.current.eco
        job = FlowEngine.scope.launch {
            // A short grace, so a quick look at the lock screen doesn't trigger anything.
            delay(e.sleepDelaySec.coerceIn(15, 600) * 1000L)
            val cmds = buildList {
                add("mkdir -p $DIR")
                if (e.clearBackground) add("am kill-all")
                if (e.restrictBackground) {
                    // Exactly what battery saver does to each app, for the apps not kept: no running in the background.
                    // Apps playing music right now, the keyboard and the launcher are kept too.
                    val keep = (KEEP + playingApps() + systemKeep()).joinToString(" ")
                    add("[ -f $DIR/bg ] || { : > $DIR/bg; for p in \$(pm list packages -3 | cut -d: -f2); do " +
                        "case \" $keep \" in *\" \$p \"*) continue;; esac; " +
                        "m=\$(cmd appops get \$p RUN_ANY_IN_BACKGROUND | grep -oE 'allow|ignore|default' | head -1); " +
                        "[ \"\$m\" = ignore ] && continue; cmd appops set \$p RUN_ANY_IN_BACKGROUND ignore && echo \"\$p \$m\" >> $DIR/bg; done; }")
                }
                if (e.locationOff) add("[ \"\$(cmd location is-location-enabled)\" = true ] && { touch $DIR/loc; cmd location set-location-enabled false; }")
                // Forced, not just allowed: straight into deep Doze, whatever the motion sensor says.
                if (e.deepSleep) add("dumpsys deviceidle force-idle deep")
            }
            Toggles.setFlag(FLAG_OFF_APPLIED, true)
            Toggles.exec(cmds.joinToString("; ") + "; true")
        }
    }

    /** Apps with music or a video playing, so holding apps back never stops what you're listening to. */
    private fun playingApps(): List<String> = runCatching {
        val c = FlowEngine.app
        c.getSystemService(android.media.session.MediaSessionManager::class.java)
            .getActiveSessions(android.content.ComponentName(c, com.pluskey.service.MediaListener::class.java))
            .filter { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING }.map { it.packageName }
    }.getOrDefault(emptyList())

    /** The current keyboard, launcher, SMS and phone apps. */
    private fun systemKeep(): List<String> = runCatching {
        val c = FlowEngine.app
        val pm = c.packageManager
        listOfNotNull(
            android.provider.Settings.Secure.getString(c.contentResolver, "default_input_method")?.substringBefore('/'),
            pm.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName,
            android.provider.Telephony.Sms.getDefaultSmsPackage(c),
            c.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage,
        )
    }.getOrDefault(emptyList())

    /* ---------- automatic ---------- */

    private var lastPlugged: Boolean? = null

    fun onBattery(s: Sample) {
        val e = Store.current.eco
        val was = lastPlugged
        lastPlugged = s.plugged
        when {
            e.autoBelow > 0 && !s.plugged && s.level <= e.autoBelow && !on && was == false && !declined ->
                FlowEngine.scope.launch { if (set(true, auto = true).ok) tellAutoOn(e.autoBelow, e.refreshCap) }
            e.offWhenCharging && s.plugged && was == false && on && Toggles.flag(AUTO) ->
                FlowEngine.scope.launch { set(false) }
        }
        if (s.plugged) declined = false
    }

    /** A notification when Eco turns itself on, so its refresh cap and other changes never come as a surprise. */
    private fun tellAutoOn(level: Int, cap: Int) {
        val app = com.pluskey.flow.FlowEngine.app
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(android.app.NotificationChannel("battery_info", "Battery reports", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val text = "Battery reached $level%." + (if (cap > 0) " Refresh rate is capped at $cap Hz until it's off." else "") +
            " It turns off when you charge, or tap to change it."
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
        val n = android.app.Notification.Builder(app, "battery_info").setSmallIcon(com.pluskey.R.drawable.ic_launcher_mono)
            .setContentTitle("Eco mode turned on").setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .apply { open?.let { setContentIntent(android.app.PendingIntent.getActivity(app, 7410, it, android.app.PendingIntent.FLAG_IMMUTABLE)) } }
            .build()
        runCatching { nm.notify(7410, n) }
    }

    /** Turned off by hand while below the level: don't turn straight back on until the next charge. */
    private var declined = false
    fun userOff() { declined = true }
}
