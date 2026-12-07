package com.pluskey.service

import android.app.KeyguardManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.pluskey.toggles.Toggles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Lock screen music full screen": when the screen turns on while locked and a media player is
 * showing (playing or paused),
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
        private const val PILL_PLAY = P + "lottie_btn"
    }

    private enum class State { FULL, PILL, CARD, UNKNOWN }

    private var job: Job? = null
    private val keyguard = svc.getSystemService(KeyguardManager::class.java)

    fun onScreenOn() {
        if (!Toggles.flag(FLAG)) return
        job?.cancel()
        job = scope.launch { runCatching { run() } }
    }

    /** Only needs to be locked: a paused player showing on the lock screen counts too. */
    private fun stillWanted() = keyguard.isKeyguardLocked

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
                    State.CARD -> {
                        // Flow timing: swipe, wait 8/32 s, tap the pill.
                        swipeCardDown()
                        delay(250)
                        if (mediaPill() != null) tapPill()
                    }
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
        mediaPill() != null -> State.PILL
        find(CARD) != null -> State.CARD
        else -> State.UNKNOWN
    }

    /** Taps the pill's song title (or art), staying clear of its pause button. */
    private fun tapPill() {
        val pill = mediaPill() ?: return
        val target = findIn(pill, PILL_TEXT) ?: findIn(pill, PILL_ICON)
        val r = Rect().also((target ?: pill)::getBoundsInScreen)
        val x = if (target != null) r.exactCenterX() else r.left + r.width() * 0.35f
        svc.tap(x, r.exactCenterY())
    }

    /**
     * Swipes down across the music card, which tucks the notification into the pill. Path taken
     * from a drawn guide: starts a little right of centre, ~42% down the card, and ends ~23% of
     * the screen height lower. Speed ~1000 dp/s.
     */
    private fun swipeCardDown() {
        val card = find(CARD) ?: return
        val r = Rect().also(card::getBoundsInScreen)
        val dm = svc.resources.displayMetrics
        val x1 = r.left + r.width() * 0.62f
        val y1 = r.top + r.height() * 0.42f
        val x2 = x1 + r.width() * 0.05f
        val y2 = (y1 + dm.heightPixels * 0.235f).coerceAtMost(dm.heightPixels * 0.95f)
        val distanceDp = kotlin.math.hypot(x2 - x1, y2 - y1) / dm.density
        val ms = distanceDp.toLong().coerceIn(60, 600) // 1000 dp/s => 1 ms per dp
        svc.swipe(x1, y1, x2, y2, ms)
    }

    /** The bottom pill, but only when it's a media player (it has the play/pause button). */
    private fun mediaPill(): AccessibilityNodeInfo? {
        val pill = find(PILL) ?: return null
        return pill.takeIf { findIn(it, PILL_PLAY) != null }
    }

    /*
     * Lookups walk the tree and compare ids by hand. findAccessibilityNodeInfosByViewId can't see
     * the player's views: they come from the ColorOS plugin package, whose ids don't resolve in
     * SystemUI's own resources. (That's why the card and full-screen states were never found.)
     */
    private fun find(id: String): AccessibilityNodeInfo? {
        for (w in runCatching { svc.windows }.getOrDefault(emptyList())) {
            val root = w.root ?: continue
            findIn(root, id)?.let { return it }
        }
        return null
    }

    private fun findIn(node: AccessibilityNodeInfo, id: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 40) return null
        if (node.viewIdResourceName == id && isShown(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findIn(child, id, depth + 1)?.let { return it }
        }
        return null
    }

    private fun isShown(n: AccessibilityNodeInfo): Boolean {
        val r = Rect().also(n::getBoundsInScreen)
        return n.isVisibleToUser && r.width() > 0 && r.height() > 0
    }
}
