package com.danyt.meerkat.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FloatingButton
import com.danyt.meerkat.core.design.GlassSurface
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HoldMenu
import com.danyt.meerkat.core.design.HoldMenuOption
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.TileSize
import com.danyt.meerkat.core.design.TitleHint
import com.danyt.meerkat.core.design.TitleOpening
import com.danyt.meerkat.core.design.animated
import com.danyt.meerkat.core.design.holdMenuSource
import com.danyt.meerkat.core.design.rememberHoldMenuState
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.settings.SearchBarPlace
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The dashboard: square tiles for the tools the user keeps here, with an edit mode to arrange them.
 *
 * @param intros remembers whether the button for the edit mode, which is out of sight most of the time, was shown once.
 * @param onBack goes back, or null when the dashboard is what the app opens with. Then its title has the name of the
 *   app in it, and leads to the list of all tools.
 * @param opening what the title says first, or null.
 * @param isCovered whether a window lies over it. A hint would not be seen there.
 * @param search what the search bar knows, asked for only when the user wants to have one here.
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    search: @Composable () -> SearchViewModel,
    searchActions: SearchActions,
    intros: Intros,
    onBack: (() -> Unit)?,
    onOpenFeature: (String) -> Unit,
    onOpenAllFeatures: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenSettings: () -> Unit,
    opening: TitleOpening? = null,
    isCovered: Boolean = false,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    // The layout and tile sizes as they were when editing started, so Revert can put them back.
    var layoutBeforeEdit by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var sizesBeforeEdit by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // The tile that shows its sizes.
    var selectedTile by rememberSaveable { mutableStateOf<String?>(null) }
    fun sizeEntry(item: HomeItem) = "${item.size.name}=${item.route}"
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    val revert = {
        viewModel.setTileOrder(layoutBeforeEdit)
        viewModel.setTileSizes(
            sizesBeforeEdit.associate { entry ->
                entry.substringAfter('=') to TileSize.valueOf(entry.substringBefore('='))
            },
        )
        editing = false
    }

    // Back while editing asks what to do with the changes. With nothing changed it simply leaves edit mode.
    BackHandler(enabled = editing) {
        // Those that are not on it can have another size too, after they were added and removed again.
        val sameSizes = state.tiles.all { sizeEntry(it) in sizesBeforeEdit }
        val unchanged = state.tiles.map { it.route } == layoutBeforeEdit && sameSizes
        if (unchanged) editing = false else confirmExit = true
    }
    if (confirmExit) {
        ConfirmDialog(
            title = stringResource(R.string.edit_save_title),
            message = stringResource(R.string.edit_save_message),
            confirmLabel = stringResource(R.string.action_save),
            dismissLabel = stringResource(R.string.action_revert),
            onConfirm = {
                confirmExit = false
                editing = false
            },
            onSecondary = {
                confirmExit = false
                revert()
            },
            // Back or tapping outside closes only this message and stays in edit mode.
            onDismiss = { confirmExit = false },
        )
    }

    val editHint = rememberIntro(intros, IntroKeys.EDIT_DASHBOARD, after = IntroKeys.HOME)
    val searchModel = if (state.searchBar != null) search() else null
    val sources = searchModel?.sources?.collectAsStateWithLifecycle()?.value
    HomeContent(
        state = state,
        search = if (searchModel != null && sources != null) {
            HomeSearch(sources, searchModel.places, searchActions, searchModel::clearRecents)
        } else {
            null
        },
        editing = editing,
        isEditNew = editHint.visible && !isCovered,
        selectedTile = selectedTile?.takeIf { route -> state.tiles.any { it.route == route } },
        isMain = onBack == null,
        opening = opening.takeIf { !editing },
        actions = HomeActions(
            onEditNoticed = editHint.close,
            onStartEditing = {
                editHint.close()
                layoutBeforeEdit = state.tiles.map { it.route }
                sizesBeforeEdit = (state.tiles + state.hidden + state.hiddenTabs).map(::sizeEntry)
                selectedTile = null
                editing = true
            },
            onDoneEditing = { editing = false },
            onRevertEditing = revert,
            onOpenFeature = onOpenFeature,
            onTitleClick = onBack ?: onOpenAllFeatures,
            onOpenTerminal = onOpenTerminal,
            onOpenSettings = onOpenSettings,
            onReorder = viewModel::setTileOrder,
            onAdd = viewModel::addTile,
            onRemove = { route ->
                // Or it would be selected again as soon as it is added again.
                if (route == selectedTile) selectedTile = null
                viewModel.removeTile(route)
            },
            onSelect = { route -> selectedTile = route.takeIf { it != selectedTile } },
            onResize = { route, size -> viewModel.setTileSizes(mapOf(route to size)) },
        ),
    )
}

/** Everything the dashboard can ask its owner to do, grouped so the content takes one parameter for them. */
private class HomeActions(
    val onEditNoticed: () -> Unit = {},
    val onStartEditing: () -> Unit = {},
    val onDoneEditing: () -> Unit = {},
    val onRevertEditing: () -> Unit = {},
    val onOpenFeature: (String) -> Unit = {},
    val onTitleClick: () -> Unit = {},
    val onOpenTerminal: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onReorder: (List<String>) -> Unit = {},
    val onAdd: (String, TileSize?) -> Unit = { _, _ -> },
    val onRemove: (String) -> Unit = {},
    val onSelect: (String?) -> Unit = {},
    val onResize: (String, TileSize) -> Unit = { _, _ -> },
)

/** What the search bar on the dashboard finds, and where that leads. */
private class HomeSearch(
    val sources: SearchSources,
    val places: List<SearchPlace>,
    val actions: SearchActions,
    val onClearRecents: () -> Unit,
)

/**
 * @param search for the search bar, or null for a dashboard without one.
 * @param isEditNew whether the user has yet to notice that there is a button for the edit mode, and where.
 */
@Composable
private fun HomeContent(
    state: HomeUiState,
    editing: Boolean,
    actions: HomeActions,
    search: HomeSearch? = null,
    selectedTile: String? = null,
    isMain: Boolean = true,
    opening: TitleOpening? = null,
    isEditNew: Boolean = false,
) {
    val tilesBehind = rememberHazeState()
    val animate = AppTheme.animationsEnabled
    val haptics = LocalHapticFeedback.current
    val list = rememberLazyListState()
    // Kept, so that the button is there at once when the user comes back, and does not come up again.
    var isAtEnd by rememberSaveable { mutableStateOf(false) }
    // The user has held an empty place, or a tile that has nothing else to offer.
    var isAskedFor by remember { mutableStateOf(false) }
    // The first time the button shows itself for a while, with a word on when it is there.
    var showsHint by remember { mutableStateOf(false) }
    val onNoticed by rememberUpdatedState(actions.onEditNoticed)
    val hide = {
        isAskedFor = false
        if (showsHint) onNoticed()
        showsHint = false
    }

    val slack = with(LocalDensity.current) { EndSlack.toPx() }
    LaunchedEffect(list) { snapshotFlow { list.isAtEnd(slack) }.collect { if (it != null) isAtEnd = it } }
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { if (it) hide() } }
    LaunchedEffect(editing) { if (editing) hide() }
    if (isEditNew && !editing && state.tiles.isNotEmpty()) {
        LaunchedEffect(Unit) {
            showsHint = true
            // Who opens a tool before that gets to see it again.
            delay(NOTICED_MILLIS)
            onNoticed()
        }
    }
    if (showsHint) {
        LaunchedEffect(Unit) {
            delay(HINT_MILLIS)
            showsHint = false
        }
    }

    val place = state.searchBar.takeIf { search != null }
    val query = rememberSearchQuery(list)
    val scrolling = rememberBarVisibility(query)
    // Not in the edit mode, which is about the tiles alone.
    val isBarVisible = scrolling.isVisible(list, query) && !editing
    val focus = LocalFocusManager.current
    val sections = if (search != null) {
        rememberFindings(query.text, search.sources, search.places, search.actions, onQuery = query::fill)
    } else {
        emptyList()
    }
    val bar = @Composable { place: SearchBarPlace, modifier: Modifier ->
        FloatingSearchBar(
            place = place,
            isVisible = isBarVisible,
            query = query,
            sections = sections,
            recents = search?.sources?.recents.orEmpty(),
            onClearRecents = search?.onClearRecents ?: {},
            hazeState = tilesBehind,
            modifier = modifier,
        )
    }
    val isSearching = place != null && !editing && (query.isActive || query.isFocused)
    // Back leads to the tiles again, and not out of the app.
    BackHandler(enabled = isSearching) {
        query.clear()
        focus.clearFocus()
    }
    LaunchedEffect(editing) { if (editing) query.clear() }

    val slideIn = if (animate) slideInVertically { it } + fadeIn() else EnterTransition.None
    val slideOut = if (animate) slideOutVertically { it } + fadeOut() else ExitTransition.None
    val onSelect by rememberUpdatedState(actions.onSelect)
    Box(
        Modifier.fillMaxSize().nestedScroll(scrolling).pointerInput(editing) {
            // Tiles and buttons take the touches meant for them, so this only hears of empty places.
            if (editing) {
                detectTapGestures { onSelect(null) }
                return@pointerInput
            }
            detectTapGestures(
                onTap = {
                    hide()
                    focus.clearFocus()
                },
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    isAskedFor = true
                },
            )
        },
    ) {
        HomeList(
            state = state,
            editing = editing,
            actions = actions,
            selectedTile = selectedTile,
            isMain = isMain,
            opening = opening,
            list = list,
            onHold = { isAskedFor = true },
            hazeState = tilesBehind,
            findings = sections.takeIf { isSearching && query.isActive },
            barPlace = place,
            isTyping = query.keyboard.isOpen,
            barAbove = if (place == SearchBarPlace.Top) ({ bar(place, Modifier.belowTitle(list)) }) else null,
        )
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).floatingOver(list, onKeyboard = query.keyboard.isOpen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val isEditOffered = isAtEnd || isAskedFor || showsHint
            val gap by animateDpAsState(
                targetValue = if (place == SearchBarPlace.Bottom && isBarVisible) BarGap else 0.dp,
                animationSpec = if (animate) spring() else snap(),
                label = "gap",
            )
            AnimatedVisibility(
                visible = !editing && !isSearching && state.tiles.isNotEmpty() && isEditOffered,
                enter = slideIn,
                exit = slideOut,
            ) {
                EditButton(actions.onStartEditing, showsHint, tilesBehind, Modifier.padding(bottom = gap))
            }
            if (place == SearchBarPlace.Bottom) bar(place, Modifier)
        }
    }
}

/**
 * Whether the list is scrolled to its end, but for [slack] pixels. Null before it was laid out. That its last item is
 * among the visible ones is not enough: so are those that are only in the room the list keeps free below.
 */
private fun LazyListState.isAtEnd(slack: Float): Boolean? {
    val layout = layoutInfo
    val last = layout.visibleItemsInfo.lastOrNull() ?: return null
    if (last.index < layout.totalItemsCount - 1) return false
    return last.offset + last.size <= layout.viewportEndOffset - layout.afterContentPadding + slack
}

/** How far before the end of the dashboard the button comes in. Less than there is between it and the last tile. */
private val EndSlack = 12.dp

/** How long the button for the edit mode shows itself the first time, unless the user scrolls or taps before that. */
private const val HINT_MILLIS = 9_000L

/** After this time the user has seen it, whatever they do next. */
private const val NOTICED_MILLIS = 3_000L

/** Starts the edit mode. While it [showsHint], it also says when this button can be seen. */
@Composable
private fun EditButton(onClick: () -> Unit, showsHint: Boolean, behind: HazeState, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(
            visible = showsHint,
            enter = EnterTransition.None,
            exit = if (AppTheme.animationsEnabled) fadeOut() else ExitTransition.None,
        ) {
            val shape = RoundedCornerShape(Corners.Menu)
            GlassSurface(
                modifier = Modifier
                    .padding(bottom = 10.dp)
                    .widthIn(max = 420.dp)
                    .clip(shape)
                    .border(1.dp, AppTheme.colors.outline, shape),
                shape = shape,
                hazeState = behind,
            ) {
                Text(
                    text = stringResource(R.string.edit_button_hint),
                    style = AppTheme.typography.subhead,
                    color = AppTheme.colors.label,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
        FloatingButton(stringResource(R.string.edit_dashboard), AppIcons.Edit, onClick, hazeState = behind)
    }
}

/**
 * @param findings what the search bar has found, in place of the tiles, or null while nobody looks for anything.
 * @param barPlace where the search bar floats over the list, or null without one. At the top it is [barAbove].
 * @param isTyping whether somebody is about to use it.
 */
@Composable
private fun HomeList(
    state: HomeUiState,
    editing: Boolean,
    actions: HomeActions,
    selectedTile: String?,
    isMain: Boolean,
    opening: TitleOpening?,
    list: LazyListState,
    onHold: () -> Unit,
    hazeState: HazeState,
    findings: List<FindingSection>?,
    barPlace: SearchBarPlace?,
    isTyping: Boolean,
    barAbove: (@Composable () -> Unit)?,
) {
    val animate = AppTheme.animationsEnabled
    val scope = rememberCoroutineScope()
    val window = remember(list) { TileWindow(list, TILES) }
    val title = when {
        editing -> R.string.edit_dashboard
        isMain -> R.string.dashboard_main
        else -> R.string.dashboard
    }
    AppScaffold(
        title = stringResource(title),
        onTitleClick = actions.onTitleClick.takeIf { !editing },
        titleHint = if (isMain) TitleHint(AppIcons.Bullets, stringResource(R.string.all_tools)) else null,
        opening = opening,
        actions = { HomeBarButtons(editing, actions) },
        listState = list,
        hazeState = hazeState,
        givesWay = isTyping,
        below = barAbove,
    ) {
        if (barPlace == SearchBarPlace.Top && !editing) searchBarRoom(barPlace)
        if (findings != null) {
            findingItems(findings)
            if (barPlace == SearchBarPlace.Bottom) searchBarRoom(barPlace)
            return@AppScaffold
        }
        if (state.tiles.isEmpty() && !editing) {
            item {
                EmptyState(
                    title = stringResource(R.string.dashboard_empty_title),
                    icon = AppIcons.Grid,
                    message = stringResource(R.string.dashboard_empty_message),
                    action = {
                        PrimaryButton(stringResource(R.string.edit_dashboard), onClick = actions.onStartEditing)
                    },
                    fills = true,
                )
            }
        } else {
            // Keys plus animateItem make the note fade in and out, and the tiles glide down and up to make room.
            if (state.tiles.isEmpty()) {
                item(key = "note") {
                    Note(
                        text = stringResource(R.string.edit_empty_hint),
                        modifier = Modifier
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                            .animated(this, animate),
                    )
                }
            }
            item(key = TILES) {
                // A tile that is moved lies over what comes after the tiles.
                Box(Modifier.zIndex(1f).animated(this, animate)) {
                    TileGrid(
                        tiles = state.tiles,
                        editing = editing,
                        onOpenFeature = actions.onOpenFeature,
                        onRemove = actions.onRemove,
                        onReorder = actions.onReorder,
                        selected = selectedTile,
                        onSelect = actions.onSelect,
                        onResize = actions.onResize,
                        window = window,
                        onHold = onHold,
                        onEdit = actions.onStartEditing,
                    )
                }
            }
            // The room for the button. With a keyboard the way there leads through here, as that brings it out.
            if (!editing) {
                item(key = "button") {
                    val toEnd = Modifier.onFocusChanged {
                        if (it.isFocused) scope.launch { list.scrollToItem(list.layoutInfo.totalItemsCount - 1) }
                    }
                    Spacer(Modifier.height(44.dp).clearAndSetSemantics {}.then(toEnd).focusable())
                }
                if (barPlace == SearchBarPlace.Bottom) searchBarRoom(barPlace)
            }
        }
        if (editing) {
            if (state.tiles.isNotEmpty()) {
                item(key = "hint") {
                    Text(
                        text = stringResource(R.string.edit_drag_hint),
                        style = AppTheme.typography.caption,
                        color = AppTheme.colors.secondaryLabel,
                        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 10.dp).animated(this, animate),
                    )
                }
            }
            item(key = "gap") { Spacer(Modifier.height(26.dp)) }
            if (state.hidden.isNotEmpty()) {
                item(key = "add") {
                    GroupedSection(
                        modifier = Modifier.animated(this, animate),
                        header = stringResource(R.string.edit_add_header),
                    ) {
                        // The card grows and shrinks smoothly, and a tool that was just taken off the
                        // dashboard fades and unfolds into the list.
                        Column(if (animate) Modifier.animateContentSize(tween(220)) else Modifier) {
                            state.hidden.forEach { item ->
                                key(item.route) {
                                    val shown = remember {
                                        MutableTransitionState(!animate).apply { targetState = true }
                                    }
                                    AnimatedVisibility(
                                        visibleState = shown,
                                        enter = fadeIn(tween(220)) + expandVertically(tween(220)),
                                    ) {
                                        // It comes back in the size it had.
                                        AddRow(item, onAdd = { size -> actions.onAdd(item.route, size) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (state.hiddenTabs.isNotEmpty()) {
                item(key = "add-tabs") {
                    GroupedSection(
                        modifier = Modifier.animated(this, animate),
                        header = stringResource(R.string.edit_add_tabs_header),
                    ) {
                        Column(if (animate) Modifier.animateContentSize(tween(220)) else Modifier) {
                            state.hiddenTabs.forEach { item ->
                                key(item.route) {
                                    AddRow(
                                        item = item,
                                        subtitle = item.parent?.let { stringResource(it.title) },
                                        onAdd = { size -> actions.onAdd(item.route, size ?: TileSize.Small) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The tiles among the items of the list. */
private const val TILES = "tiles"

/**
 * Something that can be put on the dashboard. A tap adds it. Holding it shows the sizes, and lifting the finger on one
 * of them adds it like that. [onAdd] gets that size, or null after a tap.
 */
@Composable
private fun AddRow(item: HomeItem, onAdd: (TileSize?) -> Unit, subtitle: String? = null) {
    val sizes = rememberHoldMenuState()
    val addIn = { index: Int -> onAdd(SizeChoices[index]) }
    Box {
        GroupedRow(
            title = stringResource(item.title),
            modifier = Modifier.holdMenuSource(sizes, addIn),
            subtitle = subtitle,
            icon = item.icon,
            onClick = { onAdd(null) },
            onLongClick = sizes::open,
            longClickLabel = stringResource(R.string.edit_add_size),
            trailing = {
                Icon(
                    imageVector = AppIcons.Plus,
                    contentDescription = stringResource(R.string.action_add),
                    tint = AppTheme.colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            },
        )
        HoldMenu(sizes, SizeChoices.map { HoldMenuOption(stringResource(it.label), it.icon) }, addIn)
    }
}

private val TileSize.icon: ImageVector
    get() = when (this) {
        TileSize.Large -> AppIcons.SizeLarge
        TileSize.Wide -> AppIcons.SizeWide
        TileSize.Small -> AppIcons.SizeSmall
    }

/** The top-right buttons. The normal set and the edit-mode set cross-fade when edit mode starts or ends. */
@Composable
private fun HomeBarButtons(editing: Boolean, actions: HomeActions) {
    val animate = AppTheme.animationsEnabled
    AnimatedContent(
        targetState = editing,
        transitionSpec = {
            if (animate) {
                fadeIn(tween(200)) togetherWith fadeOut(tween(120))
            } else {
                EnterTransition.None togetherWith ExitTransition.None
            }
        },
        contentAlignment = Alignment.CenterEnd,
        label = "actions",
    ) { inEditMode ->
        Row {
            if (inEditMode) {
                IconButton(AppIcons.Close, stringResource(R.string.edit_revert), actions.onRevertEditing)
                IconButton(AppIcons.Check, stringResource(R.string.edit_done), actions.onDoneEditing)
            } else {
                IconButton(AppIcons.Prompt, stringResource(R.string.feature_terminal_title), actions.onOpenTerminal)
                IconButton(AppIcons.Settings, stringResource(R.string.settings), actions.onOpenSettings)
            }
        }
    }
}

private val PreviewTiles = listOf(
    HomeItem("lan", R.string.feature_lan_title, R.string.feature_lan_description, AppIcons.Lan, built = true),
    HomeItem("ssh", R.string.feature_ssh_title, R.string.feature_ssh_description, AppIcons.Terminal, built = false),
    HomeItem("tools", R.string.feature_tools_title, R.string.feature_tools_description, AppIcons.Tools, built = false),
)

@Preview
@Composable
private fun HomeScreenPreview() {
    AppTheme {
        HomeContent(HomeUiState(PreviewTiles), editing = false, actions = HomeActions())
    }
}

@Preview
@Composable
private fun HomeScreenEditingPreview() {
    AppTheme {
        val state = HomeUiState(PreviewTiles.take(2), PreviewTiles.drop(2))
        HomeContent(state, editing = true, actions = HomeActions())
    }
}
