package com.pluskey.service

import android.app.KeyguardManager
import android.graphics.Rect
import android.media.AudioManager
import android.view.accessibility.AccessibilityNodeInfo
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Lock screen music full screen": when the screen turns on while locked and music is playing,
 * open ColorOS's full-screen (immersive) lock-screen player.
 *
 * Learned from a lock-screen capture on the OnePlus 15:
 *  - full screen  = media_card_immersive_container is on screen
 *  - card         = music_viewpager_container in the notification list; tapping header_container
 *                   (title area, clear of the buttons) opens full screen
 *  - neither      = notifications pushed up into the pill, so swipe the list back down first
 */
class LockMedia(private val svc: KeyService, private val scope: CoroutineScope) {

    companion object {
        const val FLAG = "lockmedia"
        private const val P = "com.oplus.systemui.plugins:id/"
        private const val IMMERSIVE = P + "media_card_immersive_container"
        private const val CARD = P + "music_viewpager_container"
        private const val HEADER = P + "header_container"
    }

    private var job: Job? = null
    private val keyguard = svc.getSystemService(KeyguardManager::class.java)
    private val audio = svc.getSystemService(AudioManager::class.java)

    fun onScreenOn() {
        if (!Toggles.flag(FLAG)) return
        job?.cancel()
        job = scope.launch { run() }
    }

    private fun stillWanted() = keyguard.isKeyguardLocked && audio.isMusicActive

    private suspend fun run() {
        delay(500) // let the lock screen lay itself out
        repeat(3) {
            if (!stillWanted()) return
            if (find(IMMERSIVE) != null) return // already full screen: leave it
            val target = find(HEADER) ?: find(CARD)
            if (target != null) {
                val r = Rect().also(target::getBoundsInScreen)
                svc.tap(r.exactCenterX(), r.exactCenterY())
                delay(600)
                if (find(IMMERSIVE) != null) return
            } else {
                // Pill state: pull the notification list back down (from mid/lower screen, not
                // the top edge, so the shade doesn't open).
                val dm = svc.resources.displayMetrics
                svc.swipe(dm.widthPixels / 2f, dm.heightPixels * 0.45f, dm.widthPixels / 2f, dm.heightPixels * 0.8f, 250)
                delay(550)
            }
        }
    }

    private fun find(id: String): AccessibilityNodeInfo? {
        for (w in runCatching { svc.windows }.getOrDefault(emptyList())) {
            val root = w.root ?: continue
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { n ->
                val r = Rect().also(n::getBoundsInScreen)
                n.isVisibleToUser && r.width() > 0 && r.height() > 0
            }?.let { return it }
        }
        return null
    }
}
