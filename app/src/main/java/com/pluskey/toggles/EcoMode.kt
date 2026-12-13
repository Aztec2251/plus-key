package com.pluskey.toggles

import android.content.Context
import com.pluskey.battery.Sample
import com.pluskey.flow.FlowEngine
import com.pluskey.model.Store
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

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

    val state by lazy { MutableStateFlow(Toggles.flag(FLAG)) }
    val on get() = Toggles.flag(FLAG)

    /* ---------- saving and putting back ---------- */

    private const val DIR = "/data/local/tmp/pkeco"
    private const val FLAG_OFF_APPLIED = "eco_screenoff_applied"

    /** The same for Doze's timers, which live in device_config. */
    private fun doze(key: String, v: Long) =
        "f=$DIR/d_$key; [ -f \$f ] || device_config get device_idle $key > \$f; device_config put device_idle $key $v"
    private fun dozeBack(key: String) =
        "f=$DIR/d_$key; if [ -f \$f ]; then v=\$(cat \$f); if [ \"\$v\" = null ] || [ -z \"\$v\" ]; then " +
            "device_config delete device_idle $key; else device_config put device_idle $key \"\$v\"; fi; rm \$f; fi"


    /**
     * Every setting Eco can touch: what it's set to while its option is on (null = option off), and what to put
     * back if the original was somehow lost (null = leave it). Each one is saved and restored on its own, so
     * switching one option off puts exactly that setting back, and turning Eco off puts every one back.
     */
    private class Tweak(val ns: String, val key: String, val on: String?, val fallback: String?, val broken: String? = null)

    private fun tweaks(e: com.pluskey.model.EcoCfg, enable: Boolean): List<Tweak> {
        val anim = if (!enable) null else when { e.noAnim -> "0"; e.fastAnim -> "0.5"; else -> null }
        fun o(b: Boolean, v: String) = if (enable && b) v else null
        return listOf(
            Tweak("global", "wifi_scan_always_enabled", o(e.scanOff, "0"), null),
            Tweak("global", "ble_scan_always_enabled", o(e.scanOff, "0"), null),
            // An original of 0 can only have come from an earlier save taken while Eco had them off.
            Tweak("global", "window_animation_scale", anim, "1", broken = "0"),
            Tweak("global", "transition_animation_scale", anim, "1", broken = "0"),
            Tweak("global", "animator_duration_scale", anim, "1", broken = "0"),
            Tweak("system", "haptic_feedback_enabled", o(e.hapticsOff, "0"), "1"),
            Tweak("system", "screen_off_timeout", o(e.shortTimeout, "30000"), null),
        )
    }

    private fun backTo(t: Tweak): String {
        val f = "$DIR/s_${t.ns}_${t.key}"
        val fix = t.broken?.let { "case \"\$v\" in $it|$it.0) v=${t.fallback};; esac; " } ?: ""
        // Nothing saved but still at what Eco sets (left over from before this fix): put the default back, once.
        val heal = t.broken?.let { "; elif [ ! -f $DIR/healed ]; then case \"\$(settings get ${t.ns} ${t.key})\" in $it|$it.0) settings put ${t.ns} ${t.key} ${t.fallback};; esac" } ?: ""
        // No ";" straight before [heal]: with no heal that left "rm …;; fi", which the phone's shell rejects.
        return "if [ -f $f ]; then v=\$(cat $f); $fix${Sh.restore(t.ns, t.key, "\$v")}; rm $f$heal; fi"
    }

    private val QUICK = listOf("light_after_inactive_to", "inactive_to", "sensing_to", "locating_to", "motion_inactive_to",
        "idle_after_inactive_to", "quick_doze_delay_to")
    private val LONG = listOf("light_idle_to", "light_max_idle_to", "idle_to", "max_idle_to")

    private val lock = kotlinx.coroutines.sync.Mutex()

    /** Applies the options as they are now: those on are set, those off are put back. Leaves Eco on. */
    suspend fun reapply() { if (on) run(true) }

    suspend fun set(enable: Boolean, auto: Boolean = false): Toggles.Result {
        val r = run(enable)
        if (r.ok) {
            Toggles.setFlag(FLAG, enable)
            Toggles.setFlag(AUTO, enable && auto)
            state.value = enable
            RefreshRate.reset()
        }
        return Toggles.Result(r.ok, if (r.ok) (if (enable) "on" else "off") else r.output)
    }

    private suspend fun run(enable: Boolean): Toggles.Result = lock.withLock {
        Toggles.exec(command(Store.current.eco, enable) + "\ntrue")
    }

    /** The shell script that applies (or undoes) Eco's settings. Pure, so tests can check it parses. */
    internal fun command(e: com.pluskey.model.EcoCfg, enable: Boolean): String {
        return buildList {
            add("mkdir -p $DIR")
            // Saves from before 2.93 (one file for scanning, animations and dark mode): put them back once.
            add("if [ -f $SAVE ]; then read w b a1 a2 a3 n < $SAVE; " +
                "${Sh.restore("global", "wifi_scan_always_enabled", "\$w")}; ${Sh.restore("global", "ble_scan_always_enabled", "\$b")}; " +
                "for x in a1 a2 a3; do eval y=\\\$\$x; case \"\$y\" in 0|0.0|0.5) eval \$x=1;; esac; done; " +
                "${Sh.restore("global", "window_animation_scale", "\$a1")}; ${Sh.restore("global", "transition_animation_scale", "\$a2")}; " +
                "${Sh.restore("global", "animator_duration_scale", "\$a3")}; " +
                "case \"\$n\" in yes|no|auto) cmd uimode night \"\$n\";; esac; rm $SAVE; fi")
            tweaks(e, enable).forEach { t ->
                add(if (t.on != null) "f=$DIR/s_${t.ns}_${t.key}; [ -f \$f ] || settings get ${t.ns} ${t.key} > \$f; " +
                    "settings put ${t.ns} ${t.key} ${t.on}" else backTo(t))
            }
            add("touch $DIR/healed")
            // Dark mode.
            add(if (enable && e.darkMode) "[ -f $DIR/night ] || cmd uimode night | grep -oE 'yes|no|auto' | head -1 > $DIR/night; cmd uimode night yes"
                else "if [ -f $DIR/night ]; then n=\$(cat $DIR/night); case \"\$n\" in yes|no|auto) cmd uimode night \"\$n\";; esac; rm $DIR/night; fi")
            // Android's own Doze, made quick: it starts sleeping straight after the screen goes off and skips the
            // motion and location checks, so after each check-in it's back in deep sleep at once.
            val d = e.sleepDelaySec.coerceIn(15, 600) * 1000L
            val quick = mapOf("light_after_inactive_to" to d, "inactive_to" to d, "sensing_to" to 0L, "locating_to" to 0L,
                "motion_inactive_to" to 0L, "idle_after_inactive_to" to 0L, "quick_doze_delay_to" to d)
            QUICK.forEach { k -> add(if (enable && e.quickDoze) doze(k, quick.getValue(k)) else dozeBack(k)) }
            // Longer sleeps between check-ins: 15 min → 1 h light, 1 h → 2 h first deep, up to 12 h.
            val long = mapOf("light_idle_to" to 15 * 60_000L, "light_max_idle_to" to 60 * 60_000L,
                "idle_to" to 2 * 3_600_000L, "max_idle_to" to 12 * 3_600_000L)
            LONG.forEach { k -> add(if (enable && e.longerSleep) doze(k, long.getValue(k)) else dozeBack(k)) }
            add(if (enable && e.dataSaver) "cmd netpolicy get restrict-background | grep -q enabled || { touch $DIR/datasaver; cmd netpolicy set restrict-background true; }"
                else "if [ -f $DIR/datasaver ]; then cmd netpolicy set restrict-background false; rm $DIR/datasaver; fi")
            // Screen-off measures are only undone here when Eco goes off; otherwise the screen turning on does it.
            if (!enable) add(SCREEN_ON)
        }.joinToString("\n")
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
            // Apps playing music right now, the keyboard and the launcher are kept too.
            Toggles.setFlag(FLAG_OFF_APPLIED, true)
            Toggles.exec(screenOffCommand(e, KEEP + playingApps() + systemKeep()))
        }
    }

    /** What runs once the screen has been off long enough. Pure, so tests can check it parses. */
    internal fun screenOffCommand(e: com.pluskey.model.EcoCfg, keepApps: List<String>): String {
            val cmds = buildList {
                add("mkdir -p $DIR")
                if (e.clearBackground) add("am kill-all")
                if (e.restrictBackground) {
                    // Exactly what battery saver does to each app, for the apps not kept: no running in the background.
                    val keep = keepApps.joinToString(" ")
                    add("[ -f $DIR/bg ] || { : > $DIR/bg; for p in \$(pm list packages -3 | cut -d: -f2); do " +
                        "case \" $keep \" in *\" \$p \"*) continue;; esac; " +
                        "m=\$(cmd appops get \$p RUN_ANY_IN_BACKGROUND | grep -oE 'allow|ignore|default' | head -1); " +
                        "[ \"\$m\" = ignore ] && continue; cmd appops set \$p RUN_ANY_IN_BACKGROUND ignore && echo \"\$p \$m\" >> $DIR/bg; done; }")
                }
                if (e.locationOff) add("[ \"\$(cmd location is-location-enabled)\" = true ] && { touch $DIR/loc; cmd location set-location-enabled false; }")
                // Forced, not just allowed: straight into deep Doze, whatever the motion sensor says.
                if (e.deepSleep) add("dumpsys deviceidle force-idle deep")
            }
            return cmds.joinToString("; ") + "; true"
    }

    internal const val SCREEN_ON_FOR_TEST = SCREEN_ON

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
