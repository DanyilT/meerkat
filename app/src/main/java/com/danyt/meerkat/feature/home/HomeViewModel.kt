package com.danyt.meerkat.feature.home

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.design.TileSize
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.settings.SearchBarPlace
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.ThemeMode
import com.danyt.meerkat.core.settings.defaultDashboard
import kotlinx.coroutines.flow.StateFlow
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

/** The tool that a tab or sub-tool belongs to. Its icon is in the corner of that one's. */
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
 * @property mainScreen what the app opens with, for the introduction as well.
 * @property searchBar where the dashboard has a search bar, or null when it has none.
 */
@Immutable
data class HomeUiState(
    val tiles: List<HomeItem> = emptyList(),
    val hidden: List<HomeItem> = emptyList(),
    val hiddenTabs: List<HomeItem> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.System,
    val accentColor: Int? = null,
    val mainScreen: MainScreen = MainScreen.Dashboard,
    val searchBar: SearchBarPlace? = null,
)

class HomeViewModel(
    private val items: List<HomeItem>,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = settingsRepository.state(viewModelScope, ::stateOf)

    private fun stateOf(settings: AppSettings): HomeUiState {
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
        return HomeUiState(
            tiles = tiles,
            hidden = tools.filter { it.route !in onDashboard },
            hiddenTabs = tabItems.filter { it.route !in onDashboard },
            themeMode = settings.themeMode,
            accentColor = settings.accentColor.takeIf { !settings.monochrome },
            mainScreen = settings.mainScreen,
            searchBar = settings.searchBar.takeIf { settings.searchOnDashboard },
        )
    }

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

    /** Sets what the app opens with. */
    fun setMainScreen(screen: MainScreen) {
        viewModelScope.launch { settingsRepository.setMainScreen(screen) }
    }

    /** Sets one of the preset accent colors, given as an ARGB integer. */
    fun setAccent(argb: Int) {
        viewModelScope.launch { settingsRepository.setAccent(argb, monochrome = false) }
    }

    /** Adds a tool or tab to the end of the dashboard, in the given [size], or else in the one it had. */
    fun addTile(route: String, size: TileSize? = null) {
        viewModelScope.launch {
            // First, so that it does not come in large and shrink.
            if (size != null) settingsRepository.setTileSizes(stored(mapOf(route to size)))
            settingsRepository.setDashboardTiles(uiState.value.tiles.map { it.route } - route + route)
        }
    }

    /** Removes a tool or tab from the dashboard. It stays available in the list of all tools. */
    fun removeTile(route: String) = setTileOrder(uiState.value.tiles.map { it.route } - route)

    /** Changes how much of the grid tiles take, by their routes. */
    fun setTileSizes(sizes: Map<String, TileSize>) {
        viewModelScope.launch { settingsRepository.setTileSizes(stored(sizes)) }
    }

    /** Large is what a tile is without a stored size. */
    private fun stored(sizes: Map<String, TileSize>) =
        sizes.mapValues { (_, size) -> size.name.takeIf { size != TileSize.Large } }
}
