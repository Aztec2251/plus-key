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
    const val RATE = 60

    val on get() = Toggles.flag(FLAG)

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
        val now = on && detect()
        if (now != playing) {
            playing = now
            RefreshRate.revoteCurrent()
        }
    }

    private fun detect(): Boolean {
        val c = app ?: return false
        val am = c.getSystemService(AudioManager::class.java)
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

    suspend fun set(enable: Boolean): Toggles.Result {
        Toggles.setFlag(FLAG, enable)
        recheck()
        if (!enable && playing) { playing = false; RefreshRate.revoteCurrent() }
        return Toggles.Result(true, if (enable) "on" else "off")
    }
}
