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
 * get to ColorOS's full-screen (immersive) lock-screen player.
 *
 * Lock-screen states, learned from captures on the OnePlus 15:
 *  FULL  media_card_immersive_container on screen          -> leave it alone
 *  PILL  capsule_item_context_container at the bottom       -> tap the pill's title text
 *  CARD  music_viewpager_container in the notification list -> swipe it down (turns into the pill),
 *                                                              then tap the pill
 * Never acts on a screen it can't recognise, and only after seeing the same state twice in a row,
 * so a lock screen that's still drawing (or about to show full screen) isn't touched.
 */
class LockMedia(private val svc: KeyService, private val scope: CoroutineScope) {

    companion object {
        const val FLAG = "lockmedia"
        private const val P = "com.oplus.systemui.plugins:id/"
        private const val S = "com.android.systemui:id/"
        private const val IMMERSIVE = P + "media_card_immersive_container"
        private const val CARD = P + "music_viewpager_container"
        private const val PILL = S + "capsule_item_context_container"
        private const val PILL_TEXT = P + "sub_text"
        private const val PILL_ICON = P + "img_header"
    }

    private enum class State { FULL, PILL, CARD, UNKNOWN }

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
        delay(300)
        var actions = 0
        var last = State.UNKNOWN
        var deadline = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < deadline && actions < 3) {
            if (!stillWanted()) return
            val now = state()
            if (now == State.FULL) return
            // Act only once the same recognisable state shows on two checks in a row.
            if (now != State.UNKNOWN && now == last) {
                when (now) {
                    State.PILL -> tapPill()
                    State.CARD -> swipeCardDown()
                    else -> Unit
                }
                actions++
                last = State.UNKNOWN
                deadline = System.currentTimeMillis() + 1500 // give the result time to appear
                delay(450)
                continue
            }
            last = now
            delay(150)
        }
    }

    private fun state(): State = when {
        find(IMMERSIVE) != null -> State.FULL
        find(PILL) != null -> State.PILL
        find(CARD) != null -> State.CARD
        else -> State.UNKNOWN
    }

    /** Taps the pill's song title (or art), staying clear of its pause button. */
    private fun tapPill() {
        val pill = find(PILL) ?: return
        val target = visible(pill.findAccessibilityNodeInfosByViewId(PILL_TEXT))
            ?: visible(pill.findAccessibilityNodeInfosByViewId(PILL_ICON))
        val r = Rect().also((target ?: pill)::getBoundsInScreen)
        val x = if (target != null) r.exactCenterX() else r.left + r.width() * 0.35f
        svc.tap(x, r.exactCenterY())
    }

    /** Swipes down on the music card's top area, which tucks the notification into the pill. */
    private fun swipeCardDown() {
        val card = find(CARD) ?: return
        val r = Rect().also(card::getBoundsInScreen)
        val dm = svc.resources.displayMetrics
        val startY = r.top + r.height() * 0.2f
        val endY = (startY + dm.heightPixels * 0.3f).coerceAtMost(dm.heightPixels * 0.92f)
        svc.swipe(r.exactCenterX(), startY, r.exactCenterX(), endY, 250)
    }

    private fun find(id: String): AccessibilityNodeInfo? {
        for (w in runCatching { svc.windows }.getOrDefault(emptyList())) {
            val root = w.root ?: continue
            visible(root.findAccessibilityNodeInfosByViewId(id))?.let { return it }
        }
        return null
    }

    private fun visible(nodes: List<AccessibilityNodeInfo>) = nodes.firstOrNull { n ->
        val r = Rect().also(n::getBoundsInScreen)
        n.isVisibleToUser && r.width() > 0 && r.height() > 0
    }
}
