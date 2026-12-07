package com.pluskey.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Port of the "play pause" Automate flow, generalised:
 *
 *  Smart:   something playing  -> pause it
 *           otherwise          -> resume the most recently used player (whatever it was)
 *           nothing resumes    -> cold-start the music app (Spotify) and play
 *
 *  Spotify: Spotify playing    -> pause it
 *           otherwise          -> play Spotify, ignoring whatever else was last used
 *           (session alive -> play; else background media-button; else cold start)
 *
 *  Cold start = launch app, then press play every 0.5 s until it's playing (the flow's retry
 *  loop), then jump back to the app you were in. Same result as the flow's swipe-away, without
 *  a gesture, so no haptic buzz to suppress.
 */
class Media(private val ctx: Context, private val host: Host) {

    interface Host {
        fun foregroundPkg(): String?
        /** Opens the app with no transition animation. */
        fun launchQuiet(pkg: String): Boolean
        /** Back action: leaves the app and returns to whatever was open before. */
        fun goBack()
    }

    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val sessions = ctx.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(ctx, MediaListener::class.java)

    /** Active sessions, most recently active first. Empty without notification access. */
    private fun controllers(): List<MediaController> =
        runCatching { sessions.getActiveSessions(listener) }.getOrDefault(emptyList())

    private fun MediaController.isPlaying() = playbackState?.state.let {
        it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING || it == PlaybackState.STATE_CONNECTING
    }

    private fun anythingPlaying() = audio.isMusicActive || controllers().any { it.isPlaying() }
    private fun pkgPlaying(pkg: String) = controllers().any { it.packageName == pkg && it.isPlaying() }

    fun key(code: Int) {
        val t = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    suspend fun smartToggle(musicPkg: String, returnToApp: Boolean) {
        val all = controllers()
        val playing = all.filter { it.isPlaying() }
        if (playing.isNotEmpty()) {
            playing.forEach { it.transportControls.pause() }
            return
        }
        if (audio.isMusicActive) { // playing, but no visible session (e.g. no notification access)
            key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            return
        }
        // Resume most recent. With no live session, the system routes PLAY to the last app that
        // played media, even after it was closed.
        val recent = all.firstOrNull()
        if (recent != null) recent.transportControls.play() else key(KeyEvent.KEYCODE_MEDIA_PLAY)
        if (recent != null) { waitFor(1500) { anythingPlaying() }; return }
        if (waitFor(600) { anythingPlaying() }) return
        coldStart(musicPkg, returnToApp)
    }

    suspend fun musicAppToggle(pkg: String, returnToApp: Boolean) {
        controllers().firstOrNull { it.packageName == pkg }?.let { c ->
            if (c.isPlaying()) { c.transportControls.pause(); return }
            c.transportControls.play()
            if (waitFor(1000) { pkgPlaying(pkg) }) return
        }
        // No session: poke the app's media-button receiver directly. Spotify usually starts
        // playing in the background from this without opening.
        sendMediaButton(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
        if (waitFor(400) { pkgPlaying(pkg) }) return
        coldStart(pkg, returnToApp)
    }

    private fun sendMediaButton(pkg: String, code: Int) {
        val t = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val i = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(t, t, action, code, 0))
            runCatching { ctx.sendBroadcast(i) }
        }
    }

    /**
     * Opens the music app, backs out of it as soon as it's on screen (back, not home, so you
     * land in the app you were using), and meanwhile: wait (Settings, default 1/2 s), press play, check every 1/4 s,
     * press again until it's playing.
     */
    private suspend fun coldStart(pkg: String, closeAfter: Boolean) = coroutineScope {
        val previous = host.foregroundPkg()
        if (!host.launchQuiet(pkg)) return@coroutineScope

        if (closeAfter && previous != pkg) launch {
            if (waitFor(3000) { host.foregroundPkg() == pkg }) {
                delay(150)
                host.goBack()
                // Spotify sometimes swaps its splash screen for the main screen; back out once more.
                delay(700)
                if (host.foregroundPkg() == pkg) host.goBack()
            }
        }

        delay(com.pluskey.model.Store.current.resumeDelayMs.toLong())
        repeat(16) {
            val c = controllers().firstOrNull { it.packageName == pkg }
            if (c != null) {
                if (c.isPlaying()) return@coroutineScope
                c.transportControls.play()
            } else {
                // No session visible yet: same as the flow's generic play button, plus a direct poke.
                key(KeyEvent.KEYCODE_MEDIA_PLAY)
                sendMediaButton(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            delay(250)
            if (pkgPlaying(pkg) || (c == null && audio.isMusicActive)) return@coroutineScope
        }
    }

    private suspend fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            delay(100)
            if (cond()) return true
        }
        return false
    }
}
