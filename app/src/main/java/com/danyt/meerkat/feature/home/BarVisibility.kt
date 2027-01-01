package com.danyt.meerkat.feature.home

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.core.design.isExploredByTouch
import kotlinx.coroutines.flow.drop

/**
 * Whether the search bar over a list can be seen, going by how that is scrolled: down takes the bar away, which leaves
 * more room for the rest, and up brings it back. `Modifier.nestedScroll` around the list tells it.
 *
 * @param slack how far one has to scroll for that, in pixels. A finger is never quite still.
 */
@Stable
internal class BarVisibility(private val slack: Float, isShown: Boolean = true) : NestedScrollConnection {
    var isShown by mutableStateOf(isShown)
        private set

    /** How far the list has gone since it was last turned around. */
    private var way = 0f

    /** The list has gone by [distance] pixels, which are negative when somebody scrolls down. */
    fun moved(distance: Float) {
        way = if (way * distance < 0) distance else way + distance
        if (way < -slack) isShown = false
        if (way > slack) isShown = true
    }

    /** Brings it back, whatever was before. */
    fun show() {
        way = 0f
        isShown = true
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        moved(consumed.y)
        return Offset.Zero
    }
}

/** The [BarVisibility] of a screen. The bar is as it was when the user comes back to that. */
@Composable
internal fun rememberBarVisibility(query: SearchQuery): BarVisibility {
    val slack = with(LocalDensity.current) { ScrollSlack.toPx() }
    val saver = remember(slack) { Saver<BarVisibility, Boolean>({ it.isShown }, { BarVisibility(slack, it) }) }
    val visibility = rememberSaveable(slack, saver = saver) { BarVisibility(slack) }
    // Something else is in the list then.
    LaunchedEffect(query, visibility) { snapshotFlow { query.isActive }.drop(1).collect { visibility.show() } }
    return visibility
}

/**
 * Whether the bar over [list] is there. At the top of the list it always is, and while somebody types. With a screen
 * reader nothing may go away by itself, either.
 */
@Composable
internal fun BarVisibility.isVisible(list: LazyListState, query: SearchQuery): Boolean {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val stays = isExploredByTouch()
    val isVisible by remember(this, list, query, density, keyboard, stays) {
        derivedStateOf {
            val isTyping = query.isFocused && keyboard.getBottom(density) > 0
            isShown || stays || isTyping || !list.canScrollBackward
        }
    }
    return isVisible
}

private val ScrollSlack = 12.dp
