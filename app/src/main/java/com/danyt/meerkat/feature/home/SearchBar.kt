package com.danyt.meerkat.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ChoiceChips
import com.danyt.meerkat.core.design.ComingRows
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.GlassSurface
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.OwnKeyboard
import com.danyt.meerkat.core.design.SearchField
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.comingItems
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.rememberRows
import com.danyt.meerkat.core.design.searchFieldHeight
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.settings.SearchBarPlace
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.drop

/**
 * What can be opened with the search bar.
 *
 * @property onOpen takes the route of a tool, a tab, or a page with settings.
 * @property onOpenLink opens a tool with its fields filled in.
 * @property onOpenServer opens the form for the stored SSH server with this id.
 * @property onScanNetwork opens the LAN scanner for a network.
 */
class SearchActions(
    val onOpen: (route: String) -> Unit = {},
    val onOpenLink: (ToolLink) -> Unit = {},
    val onOpenServer: (id: String) -> Unit = {},
    val onScanNetwork: (target: String) -> Unit = {},
)

/** What is typed into a search bar. */
@Stable
internal class SearchQuery(text: String = "") {
    /** What the field holds. */
    val input = TextFieldState(text)
    val text: String get() = input.text.toString()

    val keyboard = OwnKeyboard()

    /** Whether somebody is about to type. */
    val isFocused: Boolean get() = keyboard.hasFocus

    /** Whether there is something to look for, so that the findings take the place of what the screen shows. */
    val isActive: Boolean get() = input.text.isNotBlank()

    /** Puts [text] into the field. What is typed next goes behind it. */
    fun fill(text: String) = input.setTextAndPlaceCursorAtEnd(text)

    fun clear() = input.clearText()

    companion object {
        val Saver = Saver<SearchQuery, String>(save = { it.text }, restore = { SearchQuery(it) })
    }
}

/** The [SearchQuery] of a screen, which shows its findings in [list]. It outlasts the way to a tool and back. */
@OptIn(ExperimentalLayoutApi::class) // For isImeVisible.
@Composable
internal fun rememberSearchQuery(list: LazyListState): SearchQuery {
    val query = rememberSaveable(saver = SearchQuery.Saver) { SearchQuery() }
    val software = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // The best ones are at the top, wherever the list was before.
    LaunchedEffect(query, list) { snapshotFlow { query.text }.drop(1).collect { list.scrollToItem(0) } }
    // Who scrolls wants to see more of them, and the keyboard takes half of the screen.
    LaunchedEffect(query, list, software, focus) {
        list.interactionSource.interactions.collect {
            if (it !is DragInteraction.Start) return@collect
            // With nothing typed there are only the hosts used last, which are in the way as well.
            if (query.isActive) software?.hide() else focus.clearFocus()
        }
    }
    // Closing the keyboard is the way back for somebody who has typed nothing. It should not take a second step.
    val isOpen by rememberUpdatedState(WindowInsets.isImeVisible)
    LaunchedEffect(query, focus) {
        snapshotFlow { isOpen }.drop(1).collect { if (!it && !query.isActive) focus.clearFocus() }
    }
    query.keyboard.Watch()
    return query
}

@Composable
private fun QueryField(query: SearchQuery, sections: List<FindingSection>, modifier: Modifier = Modifier) {
    // One that goes away does not say that it has lost the focus.
    DisposableEffect(query) { onDispose { query.keyboard.hasFocus = false } }
    SearchField(
        state = query.input,
        modifier = modifier.onFocusChanged { query.keyboard.hasFocus = it.hasFocus },
        placeholder = stringResource(R.string.toolbox_search),
        // What stands at the top is what fits best.
        onSearch = { sections.firstNotNullOfOrNull { it.findings.firstOrNull()?.open }?.invoke() },
    )
}

/**
 * The search bar. It floats over a list: right below the title of the screen, or at the lower end, within the reach of
 * a thumb. The list keeps [searchBarRoom] for it there. As long as nothing is typed, it offers the hosts used last.
 *
 * @param isVisible false slides it out of the screen; see [BarVisibility].
 * @param hazeState what it blurs, on devices that can.
 */
@Composable
internal fun FloatingSearchBar(
    place: SearchBarPlace,
    isVisible: Boolean,
    query: SearchQuery,
    sections: List<FindingSection>,
    recents: List<String>,
    onClearRecents: () -> Unit,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val animate = AppTheme.animationsEnabled
    val isAtTop = place == SearchBarPlace.Top
    // What stands on a bar at the bottom goes down along with it.
    val comes = if (isAtTop) slideInVertically(BarMove) { -it } else {
        slideInVertically(BarMove) { it } + expandVertically(BarResize, expandFrom = Alignment.Top, clip = false)
    }
    val goes = if (isAtTop) slideOutVertically(BarMove) { -it } else {
        slideOutVertically(BarMove) { it } + shrinkVertically(BarResize, shrinkTowards = Alignment.Top, clip = false)
    }
    AnimatedVisibility(
        visible = isVisible,
        modifier = if (isAtTop) modifier else modifier.widthIn(max = BarMaxWidth),
        enter = if (animate) comes + fadeIn(tween(BAR_MILLIS)) else EnterTransition.None,
        exit = if (animate) goes + fadeOut(tween(BAR_MILLIS)) else ExitTransition.None,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // The field gets its room first. Above the keyboard of a phone held sideways there is little.
            val hosts = @Composable { gap: PaddingValues ->
                RecentHosts(query, recents, onClearRecents, hazeState, gap, Modifier.weight(1f, fill = false))
            }
            if (!isAtTop) hosts(PaddingValues(bottom = BarGap))
            GlassSurface(shape = CircleShape, hazeState = hazeState) { QueryField(query, sections) }
            if (isAtTop) hosts(PaddingValues(top = BarGap))
        }
    }
}

/** For what floats below the title of a screen, in line with the cards of the [list], which it scrolls like they do. */
@Composable
internal fun Modifier.belowTitle(list: LazyListState): Modifier =
    padding(horizontal = 16.dp).scrollable(list, Orientation.Vertical, reverseDirection = true)

/**
 * For what floats over the end of a [list]. It stays away from the edges, the navigation bar, and the camera, and with
 * [onKeyboard] it stands on the keyboard. A finger on it scrolls the list like one beside it, and a tap on it does not
 * reach what is below.
 *
 * @param onKeyboard only for what the keyboard is open for: it can still be on its way out when the user comes back
 *   from another screen.
 */
@Composable
internal fun Modifier.floatingOver(list: LazyListState, onKeyboard: Boolean = false): Modifier {
    val edges = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    return this
        .windowInsetsPadding(
            (if (onKeyboard) edges.union(WindowInsets.ime) else edges)
                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
        )
        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        .scrollable(list, Orientation.Vertical, reverseDirection = true)
}

/** Keeps the end of a list that a [FloatingSearchBar] lies over clear of it. At its lower one a list has some room. */
internal fun LazyListScope.searchBarRoom(place: SearchBarPlace) = item(key = "search-room") {
    Spacer(Modifier.height(searchFieldHeight() + if (place == SearchBarPlace.Top) 14.dp else 2.dp))
}

private val BarMaxWidth = 560.dp

/** Between the bar and what stands next to it. */
internal val BarGap = 10.dp
private const val BAR_MILLIS = 220
private val BarMove = tween<IntOffset>(BAR_MILLIS)
private val BarResize = tween<IntSize>(BAR_MILLIS)

/**
 * The hosts used last, to pick one of them again. They only unfold for somebody who is about to type. For everybody
 * else the screen stays as it is.
 *
 * @param gap to the field. It is only there together with the hosts, as nothing below can be tapped there.
 */
@Composable
private fun RecentHosts(
    query: SearchQuery,
    hosts: List<String>,
    onClear: () -> Unit,
    hazeState: HazeState,
    gap: PaddingValues,
    modifier: Modifier,
) {
    val isOpen = query.isFocused && !query.isActive && hosts.isNotEmpty()
    UnfoldsWith(hosts.takeIf { isOpen }, modifier) { shown ->
        val shape = RoundedCornerShape(Corners.Card)
        GlassSurface(
            modifier = Modifier.fillMaxWidth().padding(gap).border(1.dp, AppTheme.colors.outline, shape),
            shape = shape,
            hazeState = hazeState,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.toolbox_recent),
                        style = AppTheme.typography.subhead.copy(fontWeight = FontWeight.SemiBold),
                        color = AppTheme.colors.secondaryLabel,
                        modifier = Modifier.weight(1f),
                    )
                    HeaderButton(stringResource(R.string.toolbox_recent_clear), onClear)
                }
                // On one line, the last ones first, so that the panel never takes more room than there is.
                ChoiceChips(
                    options = shown,
                    selectedIndex = -1,
                    onSelected = { query.fill(shown[it]) },
                    singleLine = true,
                )
            }
        }
    }
}

/**
 * What a search has found, the way it is to be seen while more is typed.
 *
 * @property isEmpty whether there is nothing.
 */
internal class Found(val sections: ComingRows<FindingSection>, val isEmpty: Boolean)

/** The [Found] for [sections]. What the first letter finds is there as a whole, as it replaces something else. */
@Composable
internal fun rememberFound(sections: List<FindingSection>, isSearching: Boolean): Found =
    key(isSearching) { Found(rememberRows(sections, key = { it.title }), sections.isEmpty()) }

/** What was found, in place of what the list has otherwise. */
internal fun LazyListScope.findingItems(found: Found, animate: Boolean) {
    // The rows of a section unfold by themselves, and its height goes along with them.
    comingItems("found", found.sections, modifier = { Modifier.fades(this, animate) }, settles = false) { section ->
        GroupedSection(header = stringResource(section.title)) {
            MovingRows(section.findings, rowKey = { it.key }) { finding ->
                GroupedRow(
                    title = finding.title,
                    subtitle = finding.about,
                    icon = finding.icon,
                    chevron = finding.open != null && !finding.fillsIn,
                    onClick = finding.open,
                )
            }
        }
    }
    if (found.isEmpty) {
        item(key = "found-nothing") {
            EmptyState(
                title = stringResource(R.string.toolbox_nothing),
                modifier = Modifier.fades(this, animate),
                icon = AppIcons.Search,
                message = stringResource(R.string.toolbox_nothing_hint),
            )
        }
    }
}

@Preview(widthDp = 380)
@Composable
private fun FloatingSearchBarPreview() {
    AppTheme {
        Box(Modifier.background(AppTheme.colors.background).padding(16.dp)) {
            val query = remember { SearchQuery().apply { keyboard.hasFocus = true } }
            val recents = listOf("example.com", "192.168.1.1", "nas.lan", "AS64500")
            val behind = remember { HazeState() }
            FloatingSearchBar(SearchBarPlace.Bottom, isVisible = true, query, emptyList(), recents, {}, behind)
        }
    }
}
