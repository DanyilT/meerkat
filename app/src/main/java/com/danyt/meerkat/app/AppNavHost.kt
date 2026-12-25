package com.danyt.meerkat.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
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
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.net.Protocol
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
import com.danyt.meerkat.feature.settings.NoticesScreen
import com.danyt.meerkat.feature.settings.ScopeScreen
import com.danyt.meerkat.feature.settings.ScopeViewModel
import com.danyt.meerkat.feature.settings.SettingsScreen
import com.danyt.meerkat.feature.settings.SettingsViewModel
import com.danyt.meerkat.feature.settings.TabbedTool
import com.danyt.meerkat.feature.settings.ToolSettingsScreen
import com.danyt.meerkat.feature.settings.ToolSettingsViewModel
import com.danyt.meerkat.feature.settings.ToolTab
import com.danyt.meerkat.feature.ssh.SshHostScreen
import com.danyt.meerkat.feature.ssh.SshHostViewModel
import com.danyt.meerkat.feature.ssh.SshKeysScreen
import com.danyt.meerkat.feature.ssh.SshKeysViewModel
import com.danyt.meerkat.feature.ssh.SshScreen
import com.danyt.meerkat.feature.ssh.SshSessionScreen
import com.danyt.meerkat.feature.ssh.SshSessionViewModel
import com.danyt.meerkat.feature.ssh.SshViewModel
import com.danyt.meerkat.feature.tools.DeviceInfoScreen
import com.danyt.meerkat.feature.tools.DeviceInfoViewModel
import com.danyt.meerkat.feature.tools.DnsScreen
import com.danyt.meerkat.feature.tools.DnsViewModel
import com.danyt.meerkat.feature.tools.NetcatScreen
import com.danyt.meerkat.feature.tools.NetcatViewModel
import com.danyt.meerkat.feature.tools.PingScreen
import com.danyt.meerkat.feature.tools.PingViewModel
import com.danyt.meerkat.feature.tools.SpeedTestScreen
import com.danyt.meerkat.feature.tools.SpeedTestViewModel
import com.danyt.meerkat.feature.tools.TelnetScreen
import com.danyt.meerkat.feature.tools.TelnetViewModel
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

/** Opening and closing a screen by a tap. Up to about a tenth of a second feels immediate. */
private const val TAP_MILLIS = 100

/** A tapped screen fades and moves by this part of its width: enough to show the direction. */
private const val TAP_TRAVEL = 16

private const val GESTURE_FINISH_MILLIS = 120

/** Tools with tabs, for the Settings choice of which tab each opens on. */
private val tabbedTools = Features.filter { it.built && it.tabs.isNotEmpty() && !it.hub }.map { feature ->
    TabbedTool(feature.route, feature.title, feature.tabs.map { ToolTab(it.key, it.title, it.icon) })
}

private val homeItems = Features.map { feature ->
    val tabs = feature.tabs.map { HomeTab(feature.routeOf(it), it.title, it.icon, it.description) }
    HomeItem(feature.route, feature.title, feature.description, feature.icon, feature.built, tabs = tabs)
}

/**
 * The app's single navigation graph.
 *
 * @param requestedSession the SSH session to show, asked for by tapping its notification, or null.
 * @param onSessionShown called once that has been done.
 */
@Composable
fun AppNavHost(
    container: AppContainer,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    requestedSession: String? = null,
    onSessionShown: () -> Unit = {},
) {
    val animate = AppTheme.animationsEnabled
    val open: (String) -> Unit = { route -> navController.navigate(route) { launchSingleTop = true } }
    // Opening a tool takes away its "New" badge, whichever tab it opens on: a tab or a hub's tool loses its own badge,
    // and that of the tool it belongs to.
    val scope = rememberCoroutineScope()
    val markOpened: (String) -> Unit = { route ->
        val tool = route.substringBefore('?')
        scope.launch {
            setOf(route, tool, tool.substringBefore('/')).forEach { container.settingsRepository.markToolOpened(it) }
        }
    }
    // A tool with tabs opened without a tab opens on the one chosen in Settings.
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val openTool: (String) -> Unit = { route ->
        markOpened(route)
        val tab = settings?.startTabOf(route)?.takeIf { '?' !in route }
        open(if (tab != null) Routes.tab(route, tab) else route)
    }
    val uriHandler = LocalUriHandler.current
    // A link always opens a new screen, also when it leads to the tool it is in: back returns to the result.
    fun linksFrom(entry: NavBackStackEntry): (ToolLink) -> Unit = { link ->
        val route = Routes.link(link)
        when {
            // A second tap, while the first one is opening the next screen.
            navController.currentBackStackEntry?.id != entry.id -> Unit
            route != null -> {
                markOpened(route)
                navController.navigate(route)
            }
            // Without a browser on the device nothing happens.
            link is ToolLink.Web -> runCatching { uriHandler.openUri(link.url) }
        }
    }
    val gesture = remember { BackGesture() }
    val back: () -> Unit = {
        gesture.forget()
        if (navController.previousBackStackEntry != null) navController.popBackStack()
    }
    val tapFade = tween<Float>(TAP_MILLIS)
    val gestureSlide = tween<IntOffset>(GESTURE_FINISH_MILLIS, easing = LinearEasing)

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        // By a tap, forward: the new screen fades in over the old one, nearly in place already. Back: the current
        // screen fades away to the right, and the previous one is there at once.
        // By the back gesture, from either screen edge: the current screen follows the finger to the right. Once a
        // gesture has started between two screens, every transition below answers with the gesture's slide for that
        // pair (see BackGesture), so it always finishes the way it started.
        enterTransition = {
            when {
                !animate -> EnterTransition.None
                gesture.isFor(this) -> slideInHorizontally(gestureSlide) { -it / 4 }
                else -> fadeIn(tapFade) +
                    slideInHorizontally(tween(TAP_MILLIS, easing = LinearOutSlowInEasing)) { it / TAP_TRAVEL }
            }
        },
        exitTransition = {
            when {
                !animate -> ExitTransition.None
                gesture.isFor(this) -> slideOutHorizontally(gestureSlide) { it }
                else -> ExitTransition.KeepUntilTransitionsFinished
            }
        },
        popEnterTransition = {
            if (animate && gesture.isFor(this)) slideInHorizontally(gestureSlide) { -it / 4 } else EnterTransition.None
        },
        popExitTransition = {
            when {
                !animate -> ExitTransition.None
                gesture.isFor(this) -> slideOutHorizontally(gestureSlide) { it }
                else -> fadeOut(tapFade) +
                    slideOutHorizontally(tween(TAP_MILLIS, easing = FastOutLinearInEasing)) { it / TAP_TRAVEL }
            }
        },
        // While the finger is down the screen follows it and previews the previous screen. These are linear
        // because the finger drives them. They are also short, because after release the rest plays at this pace.
        predictivePopEnterTransition = {
            gesture.start(this)
            if (animate) slideInHorizontally(gestureSlide) { -it / 4 } else EnterTransition.None
        },
        predictivePopExitTransition = {
            gesture.start(this)
            if (animate) slideOutHorizontally(gestureSlide) { it } else ExitTransition.None
        },
    ) {
        fun screen(route: String, content: @Composable (NavBackStackEntry) -> Unit) =
            revealedScreen(route, gesture, content)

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
        screen(Routes.fillable(Routes.LAN, Routes.ARG_TARGET)) { entry ->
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
                onOpenLink = linksFrom(entry),
            )
        }
        // The host is optional: the dashboard opens the scanner as it was, a link opens it with a host.
        screen(Routes.fillable(Routes.PORTS, Routes.ARG_HOST)) { entry ->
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
                onOpenLink = linksFrom(entry),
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
        screen(Routes.fillable(Routes.NEARBY, Routes.ARG_TAB)) { entry ->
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
        // From here on, what is optional in a route is what a link from another tool fills in.
        screen(Routes.fillable(Routes.tool(ToolsTab.Ping.key), Routes.ARG_HOST)) { entry ->
            val host = entry.arguments?.getString(Routes.ARG_HOST)
            val viewModel: PingViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        PingViewModel(container.pinger, container.localNetwork, container.reportStore, host)
                    }
                },
            )
            PingScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
            )
        }
        screen(Routes.fillable(Routes.tool(ToolsTab.Traceroute.key), Routes.ARG_HOST)) { entry ->
            val host = entry.arguments?.getString(Routes.ARG_HOST)
            val viewModel: TracerouteViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        TracerouteViewModel(container.tracer, container.localNetwork, container.reportStore, host)
                    }
                },
            )
            TracerouteScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
            )
        }
        screen(Routes.fillable(Routes.tool(ToolsTab.Dns.key), Routes.ARG_HOST, Routes.ARG_SERVER)) { entry ->
            val name = entry.arguments?.getString(Routes.ARG_HOST)
            val server = entry.arguments?.getString(Routes.ARG_SERVER)
            val viewModel: DnsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        DnsViewModel(container.dnsLookup, container.localNetwork, container.reportStore, name, server)
                    }
                },
            )
            DnsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
            )
        }
        screen(Routes.fillable(Routes.tool(ToolsTab.Whois.key), Routes.ARG_HOST)) { entry ->
            val input = entry.arguments?.getString(Routes.ARG_HOST)
            val viewModel: WhoisViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { WhoisViewModel(container.whois, container.reportStore, input) }
                },
            )
            WhoisScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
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
        screen(Routes.fillable(Routes.tool(ToolsTab.Telnet.key), Routes.ARG_HOST, Routes.ARG_PORT)) { entry ->
            val arguments = entry.arguments
            val viewModel: TelnetViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        TelnetViewModel(
                            localNetwork = container.localNetwork,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                            host = arguments?.getString(Routes.ARG_HOST),
                            port = arguments?.getString(Routes.ARG_PORT)?.toIntOrNull(),
                        )
                    }
                },
            )
            TelnetScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
        }
        screen(
            Routes.fillable(
                Routes.tool(ToolsTab.Netcat.key),
                Routes.ARG_HOST,
                Routes.ARG_PORT,
                Routes.ARG_PROTOCOL,
            ),
        ) { entry ->
            val arguments = entry.arguments
            val protocol = arguments?.getString(Routes.ARG_PROTOCOL)
            val viewModel: NetcatViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        NetcatViewModel(
                            localNetwork = container.localNetwork,
                            reportStore = container.reportStore,
                            host = arguments?.getString(Routes.ARG_HOST),
                            port = arguments?.getString(Routes.ARG_PORT)?.toIntOrNull(),
                            protocol = Protocol.entries.firstOrNull { it.name == protocol } ?: Protocol.Tcp,
                        )
                    }
                },
            )
            NetcatScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
            )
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

        screen(Routes.SSH) {
            val viewModel: SshViewModel = viewModel(
                factory = viewModelFactory { initializer { SshViewModel(container.sshStore, container.sshSessions) } },
            )
            SshScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenSession = { open(Routes.sshSession(it)) },
                onNewHost = { open(Routes.SSH_HOST) },
                onEditHost = { open(Routes.sshHost(it)) },
                onOpenKeys = { open(Routes.SSH_KEYS) },
            )
        }
        // A stored server by its id, or a new one with the address filled in.
        screen(Routes.fillable(Routes.SSH_HOST, Routes.ARG_ID, Routes.ARG_HOST, Routes.ARG_PORT)) { entry ->
            val arguments = entry.arguments
            val viewModel: SshHostViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        SshHostViewModel(
                            store = container.sshStore,
                            sessions = container.sshSessions,
                            id = arguments?.getString(Routes.ARG_ID),
                            address = arguments?.getString(Routes.ARG_HOST),
                            port = arguments?.getString(Routes.ARG_PORT)?.toIntOrNull(),
                        )
                    }
                },
            )
            SshHostScreen(
                viewModel = viewModel,
                onBack = back,
                onConnected = { id ->
                    // The form has done its work: from the terminal, back leads to where it was opened.
                    navController.navigate(Routes.sshSession(id)) {
                        entry.destination.route?.let { popUpTo(it) { inclusive = true } }
                    }
                },
                onOpenKeys = { open(Routes.SSH_KEYS) },
            )
        }
        screen(Routes.SSH_SESSION) { entry ->
            val id = entry.arguments?.getString(Routes.ARG_ID).orEmpty()
            // By its id, because a notification can replace one session on the screen with another.
            val viewModel: SshSessionViewModel = viewModel(
                key = id,
                factory = viewModelFactory {
                    initializer {
                        SshSessionViewModel(
                            sessions = container.sshSessions,
                            store = container.sshStore,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                            id = id,
                        )
                    }
                },
            )
            val context = LocalContext.current
            SshSessionScreen(
                viewModel = viewModel,
                onBack = back,
                onEditHost = { open(Routes.sshHost(it)) },
                onOpenReport = { open(Routes.report(it)) },
                onNotificationAllowed = { SshService.start(context) },
            )
        }
        screen(Routes.SSH_KEYS) {
            val viewModel: SshKeysViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { SshKeysViewModel(container.sshStore, container.sshLibrary) }
                },
            )
            SshKeysScreen(viewModel = viewModel, onBack = back)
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
        screen(Routes.CREDITS) { CreditsScreen(onBack = back, onOpenNotices = { open(Routes.NOTICES) }) }
        screen(Routes.NOTICES) { NoticesScreen(onBack = back) }
        screen(Routes.LICENSE) { LicenseScreen(onBack = back) }
    }

    // After the graph, which has to be there first.
    LaunchedEffect(requestedSession) {
        if (requestedSession != null) {
            open(Routes.sshSession(requestedSession))
            onSessionShown()
        }
    }
}

/**
 * Adds a destination whose content is shown blurred while the back gesture reveals it.
 *
 * The blur follows the same transition as the slide, so the previous screen sharpens as the finger moves, and it
 * is fully sharp once the screen above has gone. Opening a screen, or going back by a tap, does not blur anything.
 * Blur needs Android 12 or newer; on older versions the previous screen is simply shown as it is.
 */
private fun NavGraphBuilder.revealedScreen(
    route: String,
    gesture: BackGesture,
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    composable(route) { entry ->
        // Decided when the screen appears. Once covered, it is composed anew for the next time.
        val revealed = remember { gesture.isTo(entry) }
        val enabled = AppTheme.animationsEnabled && AppTheme.blurEnabled && revealed
        val blur by transition.animateDp(
            transitionSpec = { tween(GESTURE_FINISH_MILLIS, easing = LinearEasing) },
            label = "revealBlur",
        ) { state ->
            if (enabled && state == EnterExitState.PreEnter) RevealBlur else 0.dp
        }
        // The radius is read while drawing, so a moving finger does not run the screen's code again.
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val radius = blur.toPx()
                renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Clamp) else null
                clip = true
            },
        ) { content(entry) }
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

    /** A tap follows. After a gesture the user gave up on, it would be between the same two screens. */
    fun forget() {
        fromId = null
        toId = null
    }

    fun isFor(scope: AnimatedContentTransitionScope<NavBackStackEntry>): Boolean =
        scope.initialState.id == fromId && scope.targetState.id == toId

    fun isTo(entry: NavBackStackEntry): Boolean = entry.id == toId
}
