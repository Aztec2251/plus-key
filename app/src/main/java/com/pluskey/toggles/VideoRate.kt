package com.pluskey.toggles

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

/**
 * "60 Hz for videos": while a video plays in the app in front, that app is voted 60 Hz (videos are 24-60 fps,
 * so a faster screen only spends battery); the moment it stops or you leave, its usual rate comes back.
 *
 * What counts as a video playing:
 *  - any player whose sound is marked as a film or video (YouTube, Netflix and most video players mark it), or
 *  - the app in front playing media through its media session, unless it's a music or podcast app.
 * A muted video (a silent feed autoplay) doesn't count: nothing tells the phone it's a video.
 *
 * Switched by "@app video60 on|off|status" (the "60 Hz for videos" toggle) or the Refresh rate page.
 */
object VideoRate {
    const val FLAG = "video60"
    const val FEED_FLAG = "feed60"
    const val RATE = 60

    val on get() = Toggles.flag(FLAG)
    /** Second switch: short-video feeds (Reels, TikTok, Shorts…) in the apps below. */
    val feedOn get() = Toggles.flag(FEED_FLAG)
    val any get() = on || feedOn

    /** Scrolling apps with video feeds. In these, any sound that isn't music counts as a video playing. */
    val FEED_APPS = setOf(
        "com.instagram.android", "com.instagram.barcelona", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.google.android.youtube", "com.facebook.katana", "com.facebook.lite", "com.snapchat.android",
        "com.twitter.android", "com.reddit.frontpage", "com.pinterest", "com.linkedin.android",
    )

    /** 60 Hz right now: a video is playing and you aren't scrolling. */
    val low get() = playing && !boosted
    @Volatile private var boosted = false

    /**
     * Something scrolled in the app in front: back to its full rate at once so the swipe is smooth, and down
     * to 60 again a moment after it stops.
     */
    fun onScroll() {
        if (!playing) return
        main.removeCallbacks(unboost)
        main.postDelayed(unboost, 1200)
        if (!boosted) { boosted = true; RefreshRate.revoteCurrent() }
    }
    private val unboost = Runnable { if (boosted) { boosted = false; RefreshRate.revoteCurrent() } }

    @Volatile var playing = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var foreground: String? = null

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        if (app != null) return
        app = c
        val am = c.getSystemService(AudioManager::class.java)
        am.registerAudioPlaybackCallback(object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) { recheck() }
        }, main)
        runCatching {
            c.getSystemService(MediaSessionManager::class.java).addOnActiveSessionsChangedListener(
                { recheck() }, ComponentName(c, com.pluskey.service.MediaListener::class.java), main)
        }
        recheck()
    }

    /** The app in front changed (from the accessibility service). */
    fun onForeground(pkg: String) { foreground = pkg; recheck() }

    /** Settled a little after each change, since players report pausing and resuming in quick bursts. */
    fun recheck() {
        main.removeCallbacks(check)
        main.postDelayed(check, 400)
    }

    private val check = Runnable {
        val now = any && detect()
        if (now != playing) {
            playing = now
            RefreshRate.revoteCurrent()
        }
    }

    private fun detect(): Boolean {
        val c = app ?: return false
        val am = c.getSystemService(AudioManager::class.java)
        val fg0 = foreground
        // Feeds: Reels and the like rarely say "video", but they're never music: any sound that isn't music or
        // speech (so Spotify or a podcast in the background doesn't count), while one of these apps is in front.
        if (feedOn && fg0 in FEED_APPS && runCatching {
                am.activePlaybackConfigurations.any {
                    val ct = it.audioAttributes.contentType
                    ct != AudioAttributes.CONTENT_TYPE_MUSIC && ct != AudioAttributes.CONTENT_TYPE_SPEECH &&
                        it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA && started(it)
                }
            }.getOrDefault(false)) return true
        if (!on) return false
        val film = runCatching {
            am.activePlaybackConfigurations.any {
                it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MOVIE && started(it)
            }
        }.getOrDefault(false)
        if (film) return true
        val fg = foreground ?: return false
        val sessions = runCatching {
            c.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(c, com.pluskey.service.MediaListener::class.java))
        }.getOrDefault(emptyList())
        val fgPlaying = sessions.any { it.packageName == fg && it.isPlaying() }
        return fgPlaying && !isAudioApp(c, fg)
    }

    /** Whether a player is actually playing (not paused). Hidden in the SDK; if it can't be read, a listed player counts. */
    private val stateMethod by lazy { runCatching { AudioPlaybackConfiguration::class.java.getMethod("getPlayerState") }.getOrNull() }
    private fun started(c: AudioPlaybackConfiguration) =
        stateMethod?.let { m -> runCatching { (m.invoke(c) as Int) == 2 /* PLAYER_STATE_STARTED */ }.getOrNull() } ?: true

    private fun MediaController.isPlaying() = playbackState?.state.let {
        it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING
    }

    private fun isAudioApp(c: Context, pkg: String) = runCatching {
        c.packageManager.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_AUDIO
    }.getOrDefault(false)

    suspend fun set(enable: Boolean, feed: Boolean = false): Toggles.Result {
        Toggles.setFlag(if (feed) FEED_FLAG else FLAG, enable)
        com.pluskey.service.KeyService.instance?.let { s -> main.post { s.updateEvents() } }
        if (!any && playing) { playing = false; boosted = false; RefreshRate.revoteCurrent() }
        recheck()
        return Toggles.Result(true, if (enable) "on" else "off")
    }
}
