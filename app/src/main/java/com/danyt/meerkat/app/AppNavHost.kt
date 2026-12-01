package com.danyt.meerkat.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ComingSoonScreen
import com.danyt.meerkat.feature.home.FeaturesScreen
import com.danyt.meerkat.feature.home.FeaturesViewModel
import com.danyt.meerkat.feature.home.HomeItem
import com.danyt.meerkat.feature.home.HomeScreen
import com.danyt.meerkat.feature.home.HomeTab
import com.danyt.meerkat.feature.home.HomeViewModel
import com.danyt.meerkat.feature.hotspot.HotspotScreen
import com.danyt.meerkat.feature.hotspot.HotspotViewModel
import com.danyt.meerkat.feature.lan.DeviceScreen
import com.danyt.meerkat.feature.lan.DeviceViewModel
import com.danyt.meerkat.feature.lan.LanScreen
import com.danyt.meerkat.feature.lan.LanViewModel
import com.danyt.meerkat.feature.nearby.NearbyScreen
import com.danyt.meerkat.feature.nearby.NearbyViewModel
import com.danyt.meerkat.feature.ports.PortsScreen
import com.danyt.meerkat.feature.ports.PortsViewModel
import com.danyt.meerkat.feature.reports.ReportScreen
import com.danyt.meerkat.feature.reports.ReportViewModel
import com.danyt.meerkat.feature.reports.ReportsScreen
import com.danyt.meerkat.feature.reports.ReportsViewModel
import com.danyt.meerkat.feature.settings.CreditsScreen
import com.danyt.meerkat.feature.settings.LicenseScreen
import com.danyt.meerkat.feature.settings.ScopeScreen
import com.danyt.meerkat.feature.settings.ScopeViewModel
import com.danyt.meerkat.feature.settings.SettingsScreen
import com.danyt.meerkat.feature.settings.SettingsViewModel
import com.danyt.meerkat.feature.settings.TabbedTool
import com.danyt.meerkat.feature.settings.ToolSettingsScreen
import com.danyt.meerkat.feature.settings.ToolSettingsViewModel
import com.danyt.meerkat.feature.settings.ToolTab
import com.danyt.meerkat.feature.tools.DeviceInfoScreen
import com.danyt.meerkat.feature.tools.DeviceInfoViewModel
import com.danyt.meerkat.feature.tools.DnsScreen
import com.danyt.meerkat.feature.tools.DnsViewModel
import com.danyt.meerkat.feature.tools.PingScreen
import com.danyt.meerkat.feature.tools.PingViewModel
import com.danyt.meerkat.feature.tools.SpeedTestScreen
import com.danyt.meerkat.feature.tools.SpeedTestViewModel
import com.danyt.meerkat.feature.tools.ToolsScreen
import com.danyt.meerkat.feature.tools.ToolsTab
import com.danyt.meerkat.feature.tools.ToolsViewModel
import com.danyt.meerkat.feature.tools.TracerouteScreen
import com.danyt.meerkat.feature.tools.TracerouteViewModel
import com.danyt.meerkat.feature.tools.WakeScreen
import com.danyt.meerkat.feature.tools.WakeViewModel
import com.danyt.meerkat.feature.tools.WhoisScreen
import com.danyt.meerkat.feature.tools.WhoisViewModel
import kotlinx.coroutines.launch

private const val SLIDE_MILLIS = 320
private const val GESTURE_FINISH_MILLIS = 140

/** Tools with tabs, for the Settings choice of which tab each opens on. */
private val tabbedTools = Features.filter { it.built && it.tabs.isNotEmpty() && !it.hub }.map { feature ->
    TabbedTool(feature.route, feature.title, feature.tabs.map { ToolTab(it.key, it.title, it.icon) })
}

private val homeItems = Features.map { feature ->
    val tabs = feature.tabs.map { HomeTab(feature.routeOf(it), it.title, it.icon, it.description) }
    HomeItem(feature.route, feature.title, feature.description, feature.icon, feature.built, tabs = tabs)
}

/** The app's single navigation graph. */
@Composable
fun AppNavHost(
    container: AppContainer,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val animate = AppTheme.animationsEnabled
    val open: (String) -> Unit = { route -> navController.navigate(route) { launchSingleTop = true } }
    // Opening a tool from the dashboard or the list takes away its "New" badge, whichever tab it opens on.
    val scope = rememberCoroutineScope()
    // A tool with tabs opened without a tab opens on the one chosen in Settings.
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val openTool: (String) -> Unit = { route ->
        // A tab or a hub's tool loses its own badge, and its tool's.
        scope.launch {
            container.settingsRepository.markToolOpened(route)
            container.settingsRepository.markToolOpened(route.substringBefore('?').substringBefore('/'))
        }
        val tab = settings?.startTabOf(route)?.takeIf { '?' !in route }
        open(if (tab != null) Routes.tab(route, tab) else route)
    }
    val back: () -> Unit = { if (navController.previousBackStackEntry != null) navController.popBackStack() }
    val slide = tween<IntOffset>(SLIDE_MILLIS)
    val gestureSlide = tween<IntOffset>(GESTURE_FINISH_MILLIS, easing = LinearEasing)
    val gesture = remember { BackGesture() }

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        // Forward: the new screen comes in from the right. Back, by any means and from either screen edge: the
        // current screen leaves to the right. Once a back gesture has started between two screens, every
        // transition below answers with the back direction for that pair (see BackGesture), so the slide always
        // finishes the way it started.
        enterTransition = {
            when {
                !animate -> EnterTransition.None
                gesture.isFor(this) -> slideInHorizontally(gestureSlide) { -it / 4 }
                else -> slideInHorizontally(slide) { it }
            }
        },
        exitTransition = {
            when {
                !animate -> ExitTransition.None
                gesture.isFor(this) -> slideOutHorizontally(gestureSlide) { it }
                else -> slideOutHorizontally(slide) { -it / 4 }
            }
        },
        popEnterTransition = {
            val spec = if (gesture.isFor(this)) gestureSlide else slide
            if (animate) slideInHorizontally(spec) { -it / 4 } else EnterTransition.None
        },
        popExitTransition = {
            val spec = if (gesture.isFor(this)) gestureSlide else slide
            if (animate) slideOutHorizontally(spec) { it } else ExitTransition.None
        },
        // While the finger is down the screen follows it and previews the previous screen. These are linear
        // because the finger drives them. They are also short, because after release the rest plays at this pace:
        // at the normal 320 ms a fast swipe would visibly slow down for the last stretch.
        predictivePopEnterTransition = {
            gesture.start(this)
            if (animate) slideInHorizontally(gestureSlide) { -it / 4 } else EnterTransition.None
        },
        predictivePopExitTransition = {
            gesture.start(this)
            if (animate) slideOutHorizontally(gestureSlide) { it } else ExitTransition.None
        },
    ) {
        screen(Routes.HOME) {
            val viewModel: HomeViewModel = viewModel(
                factory = viewModelFactory { initializer { HomeViewModel(homeItems, container.settingsRepository) } },
            )
            HomeScreen(
                viewModel = viewModel,
                intros = container.intros,
                onOpenFeature = openTool,
                onOpenAllFeatures = { open(Routes.FEATURES) },
                onOpenSettings = { open(Routes.SETTINGS) },
            )
        }
        screen(Routes.FEATURES) {
            val viewModel: FeaturesViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { FeaturesViewModel(homeItems, container.settingsRepository) }
                },
            )
            FeaturesScreen(
                viewModel = viewModel,
                onOpenFeature = openTool,
                onOpenDashboard = back,
                onOpenSettings = { open(Routes.SETTINGS) },
            )
        }

        // The target is optional: the dashboard opens the scanner as it was, the hotspot tool fills one in.
        screen("${Routes.LAN}?${Routes.ARG_TARGET}={${Routes.ARG_TARGET}}") { entry ->
            val target = entry.arguments?.getString(Routes.ARG_TARGET)
            val viewModel: LanViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        LanViewModel(
                            session = container.lanScanSession,
                            localNetwork = container.localNetwork,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                            initialTarget = target,
                        )
                    }
                },
            )
            LanScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenDevice = { open(Routes.device(it)) },
                onOpenScope = { open(Routes.SCOPE) },
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.DEVICE) { entry ->
            val address = entry.arguments?.getString(Routes.ARG_ADDRESS).orEmpty()
            val viewModel: DeviceViewModel = viewModel(
                factory = viewModelFactory { 
                    initializer {
                        DeviceViewModel(
                            session = container.lanScanSession,
                            localNetwork = container.localNetwork,
                            address = address,
                            makerList = container.makerList,
                            wakeOnLan = container.wakeOnLan,
                        )
                    }
                 },
            )
            DeviceScreen(
                viewModel = viewModel,
                onBack = back,
                onPortScan = { open(Routes.ports(it)) },
                onOpenSsh = { open(Routes.SSH) },
            )
        }
        // The host is optional: the dashboard opens the scanner empty, a device opens it with its address.
        screen("${Routes.PORTS}?${Routes.ARG_HOST}={${Routes.ARG_HOST}}") { entry ->
            val host = entry.arguments?.getString(Routes.ARG_HOST)
            val viewModel: PortsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        PortsViewModel(
                            session = container.portScanSession,
                            localNetwork = container.localNetwork,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                            initialHost = host,
                        )
                    }
                },
            )
            PortsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenScope = { open(Routes.SCOPE) },
                onOpenReport = { open(Routes.report(it)) },
            )
        }

        screen(Routes.HOTSPOT) {
            val viewModel: HotspotViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { HotspotViewModel(container.localHotspot, container.localNetwork) }
                },
            )
            HotspotScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onScan = { open(Routes.lan(it)) },
            )
        }
        // The tab is optional: the tile opens Wi-Fi, a long press on it can open another tab.
        screen("${Routes.NEARBY}?${Routes.ARG_TAB}={${Routes.ARG_TAB}}") { entry ->
            val context = LocalContext.current
            val viewModel: NearbyViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        NearbyViewModel(
                            context = context,
                            wifiScanner = container.wifiScanner,
                            bluetoothScanner = container.bluetoothScanner,
                            cellReader = container.cellReader,
                            nfcReader = container.nfcReader,
                            reportStore = container.reportStore,
                            settingsRepository = container.settingsRepository,
                            initial = settings,
                            makerList = container.makerList,
                        )
                    }
                },
            )
            NearbyScreen(
                viewModel = viewModel,
                onTabShown = { tab -> scope.launch { container.settingsRepository.setLastTab(Routes.NEARBY, tab) } },
                onOpenToolSettings = { open(Routes.TOOL_SETTINGS) },
                onScanNetwork = {
                    // The network as it is now; without one, the scanner fills in what it can find.
                    open(container.localNetwork.currentSubnet()?.cidr?.let(Routes::lan) ?: Routes.LAN)
                },
                intros = container.intros,
                initialTab = entry.arguments?.getString(Routes.ARG_TAB),
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.REPORTS) {
            val viewModel: ReportsViewModel = viewModel(
                factory = viewModelFactory { initializer { ReportsViewModel(container.reportStore) } },
            )
            ReportsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.REPORT) { entry ->
            val id = entry.arguments?.getString(Routes.ARG_ID).orEmpty()
            val viewModel: ReportViewModel = viewModel(
                factory = viewModelFactory { initializer { ReportViewModel(container.reportStore, id) } },
            )
            ReportScreen(viewModel = viewModel, onBack = back)
        }

        screen(Routes.TOOLS) {
            val viewModel: ToolsViewModel = viewModel(
                factory = viewModelFactory { initializer { ToolsViewModel(container.settingsRepository) } },
            )
            val tools = Features.first { it.route == Routes.TOOLS }
            ToolsScreen(
                viewModel = viewModel,
                intros = container.intros,
                routeOf = { tool -> tools.routeOf(tools.tabs.first { it.key == tool.key }) },
                onOpen = openTool,
                onBack = back,
            )
        }
        screen(Routes.tool(ToolsTab.Ping.key)) {
            val viewModel: PingViewModel = viewModel(
                factory = viewModelFactory { initializer { PingViewModel(container.pinger, container.reportStore) } },
            )
            PingScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.tool(ToolsTab.Traceroute.key)) {
            val viewModel: TracerouteViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { TracerouteViewModel(container.pinger, container.tracer, container.reportStore) }
                },
            )
            TracerouteScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.tool(ToolsTab.Dns.key)) {
            val viewModel: DnsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { DnsViewModel(container.dnsLookup, container.localNetwork, container.reportStore) }
                },
            )
            DnsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.tool(ToolsTab.Whois.key)) {
            val viewModel: WhoisViewModel = viewModel(
                factory = viewModelFactory { initializer { WhoisViewModel(container.whois, container.reportStore) } },
            )
            WhoisScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.tool(ToolsTab.WakeOnLan.key)) {
            val viewModel: WakeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        WakeViewModel(container.wakeOnLan, container.settingsRepository, container.localNetwork)
                    }
                },
            )
            WakeScreen(viewModel = viewModel, intros = container.intros, onBack = back)
        }
        screen(Routes.tool(ToolsTab.SpeedTest.key)) {
            val viewModel: SpeedTestViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        SpeedTestViewModel(
                            internet = container.internetSpeedTest,
                            lanClient = container.lanSpeedClient,
                            lanServer = container.lanSpeedServer,
                            localNetwork = container.localNetwork,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                        )
                    }
                },
            )
            SpeedTestScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(Routes.tool(ToolsTab.DeviceInfo.key)) {
            val viewModel: DeviceInfoViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        DeviceInfoViewModel(
                            reader = container.deviceInfoReader,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                        )
                    }
                },
            )
            DeviceInfoScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }

        Features.filterNot { it.built }.forEach { feature ->
            screen(feature.route) {
                ComingSoonScreen(
                    title = stringResource(feature.title),
                    description = stringResource(feature.description),
                    onBack = back,
                )
            }
        }

        screen(Routes.SETTINGS) {
            val viewModel: SettingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        SettingsViewModel(container.settingsRepository, container.cacheManager, container.reportStore)
                    }
                },
            )
            SettingsScreen(
                viewModel = viewModel,
                onBack = back,
                onOpenCredits = { open(Routes.CREDITS) },
                onOpenLicense = { open(Routes.LICENSE) },
                onOpenTools = { open(Routes.TOOL_SETTINGS) },
            )
        }
        screen(Routes.TOOL_SETTINGS) {
            val viewModel: ToolSettingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { ToolSettingsViewModel(container.settingsRepository, container.makerList) }
                },
            )
            ToolSettingsScreen(
                viewModel = viewModel,
                tabbedTools = tabbedTools,
                onBack = back,
                onOpenScope = { open(Routes.SCOPE) },
            )
        }
        screen(Routes.SCOPE) {
            val viewModel: ScopeViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { ScopeViewModel(container.settingsRepository, container.localNetwork) }
                },
            )
            ScopeScreen(viewModel = viewModel, onBack = back)
        }
        screen(Routes.CREDITS) { CreditsScreen(onBack = back) }
        screen(Routes.LICENSE) { LicenseScreen(onBack = back) }
    }
}

/**
 * Adds a destination whose content is shown blurred while it is being revealed by going back.
 *
 * The blur follows the same transition as the slide, so during a back gesture the previous screen sharpens as
 * the finger moves, and it is fully sharp once the screen above has gone. Opening a screen does not blur it.
 * Blur needs Android 12 or newer; on older versions the previous screen is simply shown as it is.
 */
private fun NavGraphBuilder.screen(route: String, content: @Composable (NavBackStackEntry) -> Unit) {
    composable(route) { entry ->
        // False on the first visit, when the screen is being opened. True on every later appearance, which
        // can only be a return to it. Saved with the back stack entry, so it survives being covered.
        var visited by rememberSaveable { mutableStateOf(false) }
        val revealed = remember { visited }
        LaunchedEffect(Unit) { visited = true }

        val enabled = AppTheme.animationsEnabled && AppTheme.blurEnabled && revealed
        val blur by transition.animateDp(
            transitionSpec = { tween(GESTURE_FINISH_MILLIS, easing = LinearEasing) },
            label = "revealBlur",
        ) { state ->
            if (enabled && state == EnterExitState.PreEnter) RevealBlur else 0.dp
        }
        Box(Modifier.fillMaxSize().blur(blur)) { content(entry) }
    }
}

private val RevealBlur = 20.dp

/**
 * Remembers which pair of screens the current back gesture is moving between.
 *
 * When the finger lifts, the navigation library can briefly ask for the transition again before it has
 * registered the pop. Without this it would get the forward direction for that moment and the screen would
 * swing to the opposite side. Entry ids are unique per visit, so a stale pair never matches a later navigation.
 */
private class BackGesture {
    private var fromId: String? = null
    private var toId: String? = null

    fun start(scope: AnimatedContentTransitionScope<NavBackStackEntry>) {
        fromId = scope.initialState.id
        toId = scope.targetState.id
    }

    fun isFor(scope: AnimatedContentTransitionScope<NavBackStackEntry>): Boolean =
        scope.initialState.id == fromId && scope.targetState.id == toId
}
