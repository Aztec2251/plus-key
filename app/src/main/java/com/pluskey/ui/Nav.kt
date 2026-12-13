package com.pluskey.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Jumps from anywhere (search) to a page, and optionally to one card or row on it: the page opens,
 * scrolls the item into view and briefly outlines it.
 */
object Nav {
    /** A page to open; the main screen picks it up. */
    var page by mutableStateOf<Page?>(null)
    /** A sub-page to open along with it: a Battery detail ("eco", "charging"…) or a Terminal drawer ("scripts"). */
    var detail by mutableStateOf<String?>(null)
    /** The page [detail] is meant for, so another page never takes it. */
    var detailPage by mutableStateOf<Page?>(null)
    /** The anchor to scroll to and outline, see [anchor]. */
    var highlight by mutableStateOf<String?>(null)
        private set
    /** Bumped on every jump, so the same item can be found twice in a row. */
    var seq by mutableIntStateOf(0)
        private set
    /** The main page's scroll, set by the main screen. */
    var scroll: ScrollState? = null

    fun go(page: Page, anchor: String? = null, detail: String? = null) {
        this.detail = detail
        detailPage = if (detail != null) page else null
        highlight = anchor
        seq++
        this.page = page
    }

    internal fun done(id: String) { if (highlight == id) highlight = null }

    /** A detail meant for [p], taken once. */
    fun takeDetail(p: Page): String? = if (detailPage == p) detail.also { detail = null; detailPage = null } else null

    /** A jump whose item never showed up (say, a card that's hidden right now) shouldn't flash later. */
    suspend fun expire() {
        val s = seq
        kotlinx.coroutines.delay(5000)
        if (seq == s) highlight = null
    }
}

/** Marks a card or row as a place search can jump to. */
fun Modifier.anchor(id: String): Modifier = composed {
    val target = Nav.highlight == id
    val glow = remember { Animatable(0f) }
    val color = MaterialTheme.colorScheme.primary
    val top = with(LocalDensity.current) { 150.dp.toPx() }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LaunchedEffect(target, Nav.seq) {
        if (!target) return@LaunchedEffect
        // Let the page open and reset its scroll first, then bring this item up under the top bar.
        delay(250)
        coords[0]?.takeIf { it.isAttached }?.let { c -> Nav.scroll?.animateScrollBy(c.positionInRoot().y - top) }
        glow.animateTo(1f, tween(250))
        delay(1600)
        glow.animateTo(0f, tween(700))
        Nav.done(id)
    }
    this
        .onGloballyPositioned { coords[0] = it }
        .border(2.dp, color.copy(alpha = glow.value), RoundedCornerShape(24.dp))
}
