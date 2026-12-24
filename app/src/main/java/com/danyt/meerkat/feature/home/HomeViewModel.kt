package com.danyt.meerkat.feature.home

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.design.TileSize
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.ThemeMode
import com.danyt.meerkat.core.settings.defaultDashboard
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One tool, or one tab or sub-tool of a tool, as shown on the dashboard and in the list of all tools. Text is
 * given as string resources.
 *
 * @property route opens it; also its id on the dashboard.
 * @property isNew shows a "New" badge: the tool is new, or for a tool, one of its tabs is.
 * @property tabs a tool's tabs or sub-tools, offered by a long press.
 * @property size how much of the dashboard grid its tile takes.
 * @property parent for a tab or sub-tool, the tool it belongs to.
 */
@Immutable
data class HomeItem(
    val route: String,
    @param:StringRes val title: Int,
    @param:StringRes val subtitle: Int,
    val icon: ImageVector,
    val built: Boolean,
    val isNew: Boolean = false,
    val tabs: List<HomeTab> = emptyList(),
    val size: TileSize = TileSize.Large,
    val parent: HomeParent? = null,
) {
    /** This tool with "New" badges on it and its tabs, for the routes in [fresh]. */
    fun withBadges(fresh: Set<String>): HomeItem {
        val tabs = tabs.map { it.copy(isNew = built && it.route in fresh) }
        return copy(isNew = built && (route in fresh || tabs.any { it.isNew }), tabs = tabs)
    }
}

/** The tool a tab tile belongs to, shown in its corner while editing. */
@Immutable
data class HomeParent(val route: String, @param:StringRes val title: Int, val icon: ImageVector)

/**
 * A tab or sub-tool of a tool, offered by a long press on the tool. [route] opens it. [description] is the one
 * line of a hub's tool, null for a plain tab.
 */
@Immutable
data class HomeTab(
    val route: String,
    @param:StringRes val title: Int,
    val icon: ImageVector,
    @param:StringRes val description: Int? = null,
    val isNew: Boolean = false,
)

/**
 * @property tiles tools and tabs on the dashboard, in the user's order.
 * @property hidden tools that are not on the dashboard, offered for adding while editing.
 * @property hiddenTabs tabs and sub-tools of working tools that are not on the dashboard, offered for adding.
 * @property themeMode the current theme choice, for the appearance part of the introduction.
 * @property accentColor the current accent as an ARGB integer, or null in monochrome.
 * @property loaded false until the saved layout has been read, so the empty state does not flash.
 */
@Immutable
data class HomeUiState(
    val tiles: List<HomeItem> = emptyList(),
    val hidden: List<HomeItem> = emptyList(),
    val hiddenTabs: List<HomeItem> = emptyList(),
    val loaded: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.System,
    val accentColor: Int? = null,
)

class HomeViewModel(
    private val items: List<HomeItem>,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = settingsRepository.settings
        .map { settings ->
            fun sizeOf(route: String) = TileSize.entries.firstOrNull { it.name == settings.tileSizes[route] }
                ?: TileSize.Large
            val tools = items.map { it.withBadges(settings.newTools).copy(size = sizeOf(it.route)) }
            val tabItems = tools.filter { it.built }.flatMap { tool ->
                tool.tabs.map { tab ->
                    HomeItem(
                        route = tab.route,
                        title = tab.title,
                        subtitle = tab.description ?: tool.title,
                        icon = tab.icon,
                        built = true,
                        isNew = tab.isNew,
                        size = sizeOf(tab.route),
                        parent = HomeParent(tool.route, tool.title, tool.icon),
                    )
                }
            }
            // Until the user customizes the dashboard, every tool is shown: the working ones first, then "Soon".
            val byRoute = (tools + tabItems).associateBy { it.route }
            val defaultTiles = defaultDashboard(
                built = tools.filter { it.built }.map { it.route },
                soon = tools.filterNot { it.built }.map { it.route },
            )
            val tiles = (settings.dashboardTiles ?: defaultTiles).mapNotNull(byRoute::get)
            val onDashboard = tiles.map { it.route }.toSet()
            HomeUiState(
                tiles = tiles,
                hidden = tools.filter { it.route !in onDashboard },
                hiddenTabs = tabItems.filter { it.route !in onDashboard },
                loaded = true,
                themeMode = settings.themeMode,
                accentColor = settings.accentColor.takeIf { !settings.monochrome },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** Saves a new tile order, given as routes. */
    fun setTileOrder(routes: List<String>) {
        viewModelScope.launch { settingsRepository.setDashboardTiles(routes) }
    }

    init {
        // Put tools that arrived with an update on the dashboard before the user sees it, and mark new tabs.
        viewModelScope.launch {
            val built = items.filter { it.built }
            settingsRepository.reconcileTools(
                built = built.map { it.route },
                tabs = built.associate { tool -> tool.route to tool.tabs.map { it.route } },
                soon = items.filterNot { it.built }.map { it.route },
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    /** Sets one of the preset accent colors, given as an ARGB integer. */
    fun setAccent(argb: Int) {
        viewModelScope.launch { settingsRepository.setAccent(argb, monochrome = false) }
    }

    /** Adds a tool or tab to the end of the dashboard. */
    fun addTile(route: String) = setTileOrder(uiState.value.tiles.map { it.route } - route + route)

    /** Removes a tool or tab from the dashboard. It stays available under All Tools. */
    fun removeTile(route: String) = setTileOrder(uiState.value.tiles.map { it.route } - route)

    /** Changes how much of the grid the tile [route] takes. */
    fun setTileSize(route: String, size: TileSize) {
        viewModelScope.launch { settingsRepository.setTileSize(route, size.takeIf { it != TileSize.Large }?.name) }
    }

    /** Puts tile sizes back as they were, given as route to size; tiles not listed become large. */
    fun restoreTileSizes(sizes: Map<String, TileSize>) {
        viewModelScope.launch {
            // Tiles removed while editing come back with the layout, so their sizes are put back too.
            (sizes.keys + uiState.value.tiles.map { it.route }).forEach { route ->
                val size = sizes[route] ?: TileSize.Large
                settingsRepository.setTileSize(route, size.takeIf { it != TileSize.Large }?.name)
            }
        }
    }
}
