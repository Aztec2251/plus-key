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
 * showing (playing or paused), get to ColorOS's full-screen (immersive) lock-screen player.
 *
 * Lock-screen states, learned from captures on the OnePlus 15:
 *  FULL  media_card_immersive_container on screen          -> leave it alone
 *  PILL  capsule_item_context_container with a play button  -> tap the pill's title text
 *  CARD  music_viewpager_container in the notification list -> swipe it down (turns into the pill),
 *                                                              wait 8/32 s, tap the pill
 *
 * Speed: one tree walk per check finds everything, and branches that never hold the player
 * (clock, status bar, bottom buttons, PIN pad) are skipped. Checks run every 60 ms from the
 * moment the screen turns on; it acts once the same state shows on two checks in a row, so a
 * lock screen that's still drawing (or about to show full screen) isn't touched.
 *
 * Ids are compared by walking the tree: findAccessibilityNodeInfosByViewId can't see the
 * player's views because they come from the ColorOS plugin package.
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

        private val WANTED = setOf(IMMERSIVE, CARD, PILL, PILL_TEXT, PILL_ICON, PILL_PLAY)

        /** Branches that never contain the player: not walked at all. */
        private val SKIP = setOf(
            S + "keyguard_style_clock", S + "keyguard_bottom_area", S + "keyguard_header",
            S + "keyguard_bouncer_container", S + "keyguard_root_view", S + "lock_icon_view",
            S + "keyguard_message_area_container", S + "qs_frame", S + "oplus_kgd_capsule_mask",
            S + "keyguard_slider_layout",
        )

        private const val POLL_MS = 60L
    }

    private enum class State { FULL, PILL, CARD, UNKNOWN }

    /** Result of one walk: first visible node for each wanted id. */
    private class Snapshot(val nodes: Map<String, AccessibilityNodeInfo>) {
        val state = when {
            IMMERSIVE in nodes -> State.FULL
            PILL in nodes && PILL_PLAY in nodes -> State.PILL
            CARD in nodes -> State.CARD
            else -> State.UNKNOWN
        }
    }

    private var job: Job? = null
    private val keyguard = svc.getSystemService(KeyguardManager::class.java)

    fun onScreenOn() {
        if (!Toggles.flag(FLAG)) return
        if (!playerAllowed()) return
        job?.cancel()
        job = scope.launch { runCatching { run() } }
    }

    /** If only some apps are chosen in Settings, the most recent media player must be one of them. */
    private fun playerAllowed(): Boolean {
        val apps = com.pluskey.model.Store.current.lockMediaApps
        if (apps.isEmpty()) return true
        val top = runCatching {
            svc.getSystemService(android.media.session.MediaSessionManager::class.java)
                .getActiveSessions(android.content.ComponentName(svc, MediaListener::class.java)).firstOrNull()?.packageName
        }.getOrNull() ?: return false
        return top in apps
    }

    /** Only needs to be locked: a paused player showing on the lock screen counts too. */
    private fun stillWanted() = keyguard.isKeyguardLocked

    private suspend fun run() {
        var actions = 0
        var last = State.UNKNOWN
        var deadline = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < deadline && actions < 3) {
            if (!stillWanted()) return
            val snap = scan()
            val now = snap.state
            if (now == State.FULL) return
            if (now != State.UNKNOWN && now == last) {
                when (now) {
                    State.PILL -> tapPill(snap)
                    State.CARD -> {
                        // Flow timing: swipe, wait 8/32 s, tap the pill.
                        swipeCardDown(snap)
                        delay(250)
                        val after = scan()
                        if (after.state == State.PILL) tapPill(after)
                    }
                    else -> Unit
                }
                actions++
                last = State.UNKNOWN
                deadline = System.currentTimeMillis() + 1500 // give the result time to appear
                delay(350)
                continue
            }
            last = now
            delay(POLL_MS)
        }
    }

    /** Taps the pill's song title (or art), staying clear of its pause button. */
    private fun tapPill(snap: Snapshot) {
        val pill = snap.nodes[PILL] ?: return
        val target = snap.nodes[PILL_TEXT] ?: snap.nodes[PILL_ICON]
        val r = bounds(target ?: pill)
        val x = if (target != null) r.exactCenterX() else r.left + r.width() * 0.35f
        svc.tap(x, r.exactCenterY())
    }

    /**
     * Swipes down across the music card, which tucks the notification into the pill. Path taken
     * from a drawn guide: starts a little right of centre, ~42% down the card, and ends ~23% of
     * the screen height lower. Speed ~1000 dp/s.
     */
    private fun swipeCardDown(snap: Snapshot) {
        val r = bounds(snap.nodes[CARD] ?: return)
        val dm = svc.resources.displayMetrics
        val x1 = r.left + r.width() * 0.62f
        val y1 = r.top + r.height() * 0.42f
        val x2 = x1 + r.width() * 0.05f
        val y2 = (y1 + dm.heightPixels * 0.235f).coerceAtMost(dm.heightPixels * 0.95f)
        val distanceDp = kotlin.math.hypot(x2 - x1, y2 - y1) / dm.density
        val ms = distanceDp.toLong().coerceIn(60, 600) // 1000 dp/s => 1 ms per dp
        svc.swipe(x1, y1, x2, y2, ms)
    }

    // ---------- one-pass tree walk ----------

    private fun scan(): Snapshot {
        val found = HashMap<String, AccessibilityNodeInfo>()
        for (w in runCatching { svc.windows }.getOrDefault(emptyList())) {
            val root = w.root ?: continue
            if (root.packageName?.toString() != "com.android.systemui") continue
            walk(root, found, 0)
            if (IMMERSIVE in found) break
        }
        return Snapshot(found)
    }

    private fun walk(n: AccessibilityNodeInfo, found: HashMap<String, AccessibilityNodeInfo>, depth: Int) {
        if (depth > 40) return
        val id = n.viewIdResourceName
        if (id != null) {
            if (id in SKIP) return
            if (id in WANTED && id !in found && isShown(n)) found[id] = n
        }
        if (!n.isVisibleToUser) return // hidden branch: nothing inside can be on screen
        for (i in 0 until n.childCount) {
            val child = n.getChild(i) ?: continue
            walk(child, found, depth + 1)
            if (IMMERSIVE in found) return // full screen: nothing else matters
        }
    }

    private fun bounds(n: AccessibilityNodeInfo) = Rect().also(n::getBoundsInScreen)

    private fun isShown(n: AccessibilityNodeInfo): Boolean {
        val r = bounds(n)
        return n.isVisibleToUser && r.width() > 0 && r.height() > 0
    }
}
