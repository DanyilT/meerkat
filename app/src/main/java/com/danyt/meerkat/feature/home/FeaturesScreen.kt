package com.danyt.meerkat.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Badge
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HoldMenu
import com.danyt.meerkat.core.design.HoldMenuOption
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.TitleHint
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.holdMenuSource
import com.danyt.meerkat.core.design.rememberHoldMenuState
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SearchBarPlace
import dev.chrisbanes.haze.rememberHazeState

/**
 * Every tool in one list, whether or not it is on the dashboard, and a search bar that finds everything: a tool or a
 * setting by a word, and for an address or a name the tools that can do something with it.
 *
 * @param before the one of dashboard and terminal that [onBack] goes back to. The other one has a button here.
 */
@Composable
fun FeaturesScreen(
    viewModel: FeaturesViewModel,
    search: SearchViewModel,
    actions: SearchActions,
    onBack: () -> Unit,
    before: MainScreen,
    onOpenOther: (MainScreen) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sources by search.sources.collectAsStateWithLifecycle()
    FeaturesContent(
        state = state,
        sources = sources,
        places = search.places,
        actions = actions,
        onClearRecents = search::clearRecents,
        onBack = onBack,
        before = before,
        onOpenOther = onOpenOther,
        onOpenSettings = onOpenSettings,
    )
}

@Composable
private fun FeaturesContent(
    state: FeaturesUiState,
    sources: SearchSources,
    places: List<SearchPlace>,
    actions: SearchActions,
    onClearRecents: () -> Unit,
    onBack: () -> Unit,
    before: MainScreen,
    onOpenOther: (MainScreen) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val list = rememberLazyListState()
    val query = rememberSearchQuery(list)
    val scrolling = rememberBarVisibility(query)
    val isBarVisible = scrolling.isVisible(list, query)
    val sections = rememberFindings(query.text, sources, places, actions, onQuery = query::fill)
    val found = rememberFound(sections, query.isActive)
    val animate = AppTheme.animationsEnabled
    val behind = rememberHazeState()
    val focus = LocalFocusManager.current
    val bar = @Composable { modifier: Modifier ->
        FloatingSearchBar(
            place = state.searchBar,
            isVisible = isBarVisible,
            query = query,
            sections = sections,
            recents = sources.recents,
            onClearRecents = onClearRecents,
            hazeState = behind,
            modifier = modifier,
        )
    }
    // Closes what the empty field shows. With something typed, back leads to where the user came from.
    BackHandler(enabled = query.isFocused && !query.isActive) { focus.clearFocus() }
    Box(
        Modifier
            .fillMaxSize()
            .nestedScroll(scrolling)
            .pointerInput(focus) { detectTapGestures { focus.clearFocus() } },
    ) {
        AppScaffold(
            title = stringResource(R.string.all_tools),
            onTitleClick = onBack,
            titleHint = TitleHint(before.icon, stringResource(R.string.label_open, stringResource(before.title))),
            actions = {
                val other = MainScreen.entries.first { it != before }
                IconButton(other.icon, stringResource(other.title), onClick = { onOpenOther(other) })
                IconButton(AppIcons.Settings, stringResource(R.string.settings), onOpenSettings)
            },
            listState = list,
            hazeState = behind,
            givesWay = query.keyboard.isOpen,
            below = if (state.searchBar == SearchBarPlace.Top) ({ bar(Modifier.belowTitle(list)) }) else null,
        ) {
            if (state.searchBar == SearchBarPlace.Top) searchBarRoom(state.searchBar)
            if (query.isActive) {
                findingItems(found, animate)
            } else {
                item(key = "tools") {
                    GroupedSection(Modifier.fades(this, animate)) {
                        state.items.forEach { ToolRow(it, actions.onOpen) }
                    }
                }
            }
            if (state.searchBar == SearchBarPlace.Bottom) searchBarRoom(state.searchBar)
        }
        if (state.searchBar == SearchBarPlace.Bottom) {
            bar(Modifier.align(Alignment.BottomCenter).floatingOver(list, onKeyboard = query.keyboard.isOpen))
        }
    }
}

/** A tool of the list. One with tabs offers them on a long press: slide to one and lift, or tap it. */
@Composable
private fun ToolRow(item: HomeItem, onOpen: (String) -> Unit) {
    val tabs = item.tabs.takeIf { item.built }.orEmpty()
    val tabMenu = rememberHoldMenuState()
    val openTab = { index: Int -> onOpen(tabs[index].route) }
    Box {
        GroupedRow(
            title = stringResource(item.title),
            modifier = if (tabs.isNotEmpty()) Modifier.holdMenuSource(tabMenu, openTab) else Modifier,
            subtitle = stringResource(item.subtitle),
            icon = item.icon,
            chevron = true,
            onClick = { onOpen(item.route) },
            trailing = when {
                !item.built -> ({ Badge(stringResource(R.string.soon)) })
                item.isNew -> ({ Badge(stringResource(R.string.badge_new), emphasized = true) })
                else -> null
            },
            onLongClick = if (tabs.isNotEmpty()) tabMenu::open else null,
            longClickLabel = stringResource(R.string.tool_tabs_open),
        )
        if (tabs.isNotEmpty()) {
            HoldMenu(tabMenu, tabs.map { HoldMenuOption(stringResource(it.title), it.icon) }, openTab)
        }
    }
}

private val MainScreen.icon: ImageVector
    get() = when (this) {
        MainScreen.Dashboard -> AppIcons.Grid
        MainScreen.Terminal -> AppIcons.Prompt
    }

private val MainScreen.title: Int
    get() = when (this) {
        MainScreen.Dashboard -> R.string.dashboard
        MainScreen.Terminal -> R.string.feature_terminal_title
    }

@Preview
@Composable
private fun FeaturesScreenPreview() {
    AppTheme {
        FeaturesContent(
            sources = SearchSources(),
            places = emptyList(),
            actions = SearchActions(),
            onClearRecents = {},
            state = FeaturesUiState(
                listOf(
                    HomeItem("lan", R.string.feature_lan_title, R.string.feature_lan_description, AppIcons.Lan, true),
                    HomeItem(
                        route = "ssh",
                        title = R.string.feature_ssh_title,
                        subtitle = R.string.feature_ssh_description,
                        icon = AppIcons.Terminal,
                        built = false,
                    ),
                ),
            ),
            onBack = {},
            before = MainScreen.Dashboard,
            onOpenOther = {},
            onOpenSettings = {},
        )
    }
}
