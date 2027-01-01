package com.danyt.meerkat.app

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ComingSoonScreen
import com.danyt.meerkat.core.design.TitleOpening
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.WhatsNewSheet
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.permission.openAndroidPage
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.settings.MainScreen
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.feature.home.FeaturesScreen
import com.danyt.meerkat.feature.home.FeaturesViewModel
import com.danyt.meerkat.feature.home.HomeItem
import com.danyt.meerkat.feature.home.HomeScreen
import com.danyt.meerkat.feature.home.HomeTab
import com.danyt.meerkat.feature.home.HomeViewModel
import com.danyt.meerkat.feature.home.SearchActions
import com.danyt.meerkat.feature.home.SearchViewModel
import com.danyt.meerkat.feature.home.Welcome
import com.danyt.meerkat.feature.hotspot.HotspotScreen
import com.danyt.meerkat.feature.hotspot.HotspotViewModel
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
import com.danyt.meerkat.feature.settings.DnsServersScreen
import com.danyt.meerkat.feature.settings.DnsServersViewModel
import com.danyt.meerkat.feature.settings.LicenseScreen
import com.danyt.meerkat.feature.settings.NoticesScreen
import com.danyt.meerkat.feature.settings.RELEASES_URL
import com.danyt.meerkat.feature.settings.ScopeScreen
import com.danyt.meerkat.feature.settings.ScopeViewModel
import com.danyt.meerkat.feature.settings.SettingsScreen
import com.danyt.meerkat.feature.settings.SettingsViewModel
import com.danyt.meerkat.feature.settings.StorageScreen
import com.danyt.meerkat.feature.settings.StorageViewModel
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
import com.danyt.meerkat.feature.terminal.TerminalMainActions
import com.danyt.meerkat.feature.terminal.TerminalScreen
import com.danyt.meerkat.feature.terminal.TerminalViewModel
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

/** How long a screen that was opened or gone back to by a tap takes to be all there. This much feels immediate. */
private const val APPEAR_MILLIS = 90

/** How long it then glides on into its place, always slower. Nobody waits for that, but it makes the change smooth. */
private const val GLIDE_MILLIS = 260

/** The part of its width that it glides: enough to show the direction. */
private const val GLIDE_PART = 14

/** Fast at first, and then slower and slower. */
private val Glide = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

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
    // Read only where it is used, so that the graph below is not built anew with every setting that changes.
    val settings by container.settingsRepository.run { settings.collectAsStateWithLifecycle(latest) }
    // Of the dashboard and the terminal, one is the main screen. There is only one of that, so opening it means going
    // back to it.
    val openMain: (MainScreen) -> Unit = { wanted ->
        if (wanted == settings.mainScreen) {
            navController.popBackStack(Routes.HOME, inclusive = false)
        } else {
            open(wanted.route)
        }
    }
    val openTool: (String) -> Unit = { route ->
        markOpened(route)
        val main = MainScreen.entries.firstOrNull { it.route == route }
        // A tool with tabs opened without a tab opens on the one chosen in Settings.
        val tab = settings.startTabOf(route)?.takeIf { '?' !in route }
        when {
            main != null -> openMain(main)
            tab != null -> open(Routes.tab(route, tab))
            else -> open(route)
        }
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
            link is ToolLink.Web -> runCatching { uriHandler.openUri(link.url.toUri().normalizeScheme().toString()) }
        }
    }
    // The title of the main screen says the name of the app first. Only when the app opens with it, not when the user
    // comes back to it.
    var isOpening by rememberSaveable { mutableStateOf(true) }
    // The keyboard goes together with the screen it was open for. By itself it would stay until that is taken apart.
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(navController, focus, keyboard) {
        var current: String? = null
        val listener = NavController.OnDestinationChangedListener { controller, _, _ ->
            val entry = controller.currentBackStackEntry?.id
            if (current != null && entry != current) {
                focus.clearFocus()
                keyboard?.hide()
                isOpening = false
            }
            current = entry
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    val gesture = remember { BackGesture() }
    val back: () -> Unit = {
        gesture.forget()
        if (navController.previousBackStackEntry != null) navController.popBackStack()
    }
    // Half there from its first frame on, or a slow device would show nothing at all for a moment.
    val appear = fadeIn(tween(APPEAR_MILLIS, easing = LinearEasing), initialAlpha = 0.45f)
    val glide = tween<IntOffset>(GLIDE_MILLIS, easing = Glide)
    val gestureSlide = tween<IntOffset>(GESTURE_FINISH_MILLIS, easing = LinearEasing)

    /**
     * For the screen that another one opens on top of. It is out of sight at once: two screens that shine through each
     * other are a mess, and look like a stutter. It is only taken apart after the change, which is one thing less to do
     * in the frame that has to build the new one.
     */
    fun AnimatedContentTransitionScope<NavBackStackEntry>.vanish() =
        fadeOut(snap()) + ExitTransition.KeepUntilTransitionsFinished

    /**
     * The same for a screen that is left by going back. That one lies on top until the change is over, so it moves
     * beside the screen, or it would take the touches meant for the one that comes back.
     */
    fun AnimatedContentTransitionScope<NavBackStackEntry>.stepAside() =
        slideOutHorizontally(snap()) { it } + ExitTransition.KeepUntilTransitionsFinished

    /** Whether the main screen takes the place of the same one, which the user has just made the main one. */
    fun AnimatedContentTransitionScope<NavBackStackEntry>.becomesMain() =
        initialState.destination.route == settings.mainScreen.route

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        // By a tap, there is only ever one screen to see. Forward, the new one appears coming from the right, and back,
        // the previous one coming from the left.
        // By the back gesture, from either screen edge: the current screen follows the finger to the right. Once a
        // gesture has started between two screens, every transition below answers with the gesture's slide for that
        // pair (see BackGesture), so it always finishes the way it started.
        enterTransition = {
            when {
                !animate -> EnterTransition.None
                gesture.isFor(this) -> slideInHorizontally(gestureSlide) { -it / 4 }
                else -> appear + slideInHorizontally(glide) { it / GLIDE_PART }
            }
        },
        exitTransition = {
            when {
                !animate -> ExitTransition.None
                gesture.isFor(this) -> slideOutHorizontally(gestureSlide) { it }
                else -> vanish()
            }
        },
        popEnterTransition = {
            when {
                !animate || becomesMain() -> EnterTransition.None
                gesture.isFor(this) -> slideInHorizontally(gestureSlide) { -it / 4 }
                else -> appear + slideInHorizontally(glide) { -it / GLIDE_PART }
            }
        },
        popExitTransition = {
            when {
                !animate || becomesMain() -> ExitTransition.None
                gesture.isFor(this) -> slideOutHorizontally(gestureSlide) { it }
                else -> stepAside()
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

        // The search bar, in the toolbox and on the dashboard.
        val search: @Composable () -> SearchViewModel = {
            viewModel(
                factory = viewModelFactory {
                    initializer {
                        SearchViewModel(
                            places = SearchPlaces,
                            recentHosts = container.recentHosts,
                            sshStore = container.sshStore,
                            lanScan = container.lanScanSession,
                        )
                    }
                },
            )
        }
        fun searchFrom(entry: NavBackStackEntry) = SearchActions(
            onOpen = openTool,
            onOpenLink = linksFrom(entry),
            onOpenServer = { open(Routes.sshHost(it)) },
            onScanNetwork = { open(Routes.lan(it)) },
        )
        val dashboard: @Composable (NavBackStackEntry, HomeViewModel, MainOpening?, onBack: (() -> Unit)?) -> Unit =
            { entry, viewModel, opening, onBack ->
                HomeScreen(
                    viewModel = viewModel,
                    search = search,
                    searchActions = searchFrom(entry),
                    intros = container.intros,
                    onBack = onBack,
                    onOpenFeature = openTool,
                    onOpenAllFeatures = { open(Routes.FEATURES) },
                    onOpenTerminal = { openTool(Routes.TERMINAL) },
                    onOpenSettings = { open(Routes.SETTINGS) },
                    opening = opening?.title,
                    isCovered = opening?.isCovered == true,
                )
            }
        val terminal: @Composable (NavBackStackEntry, TerminalMainActions?, TitleOpening?, onBack: () -> Unit) -> Unit =
            { entry, main, opening, onBack ->
                val viewModel: TerminalViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            TerminalViewModel(
                                session = container.shellSession,
                                savedCommands = container.savedCommands,
                                nfcReader = container.nfcReader,
                                settingsRepository = container.settingsRepository,
                                reportStore = container.reportStore,
                            )
                        }
                    },
                )
                val openLink = linksFrom(entry)
                val context = LocalContext.current
                TerminalScreen(
                    viewModel = viewModel,
                    intros = container.intros,
                    onBack = onBack,
                    onOpen = { place ->
                        when (place) {
                            is AppPlace.Link -> openLink(place.link)
                            is AppPlace.Page -> openTool(place.route)
                            is AppPlace.LanScanner -> open(Routes.lan(place.target))
                            is AppPlace.Report -> open(Routes.report(place.id))
                            is AppPlace.SshSession -> open(Routes.sshSession(place.id))
                            is AppPlace.SshHost -> open(Routes.sshHost(place.id))
                            is AppPlace.Android -> openAndroidPage(context, place.page)
                        }
                    },
                    onOpenReport = { open(Routes.report(it)) },
                    main = main,
                    opening = opening,
                )
            }
        // The one the user wants the app to open with.
        screen(Routes.HOME) { entry ->
            val viewModel = homeViewModel(container)
            val welcome = rememberIntro(container.intros, IntroKeys.HOME, instead = IntroKeys.NEWS)
            val news = rememberIntro(container.intros, IntroKeys.NEWS, after = IntroKeys.HOME)
            val appName = stringResource(R.string.app_title)
            val opening = if (isOpening && animate) {
                TitleOpening(appName, isReady = !welcome.visible && !news.visible, onEnd = { isOpening = false })
            } else {
                null
            }
            when (settings.mainScreen) {
                MainScreen.Dashboard -> {
                    dashboard(entry, viewModel, MainOpening(opening, welcome.visible || news.visible), null)
                }
                MainScreen.Terminal -> {
                    // It is not new any more to someone who starts with it.
                    LaunchedEffect(Unit) { markOpened(Routes.TERMINAL) }
                    val activity = LocalActivity.current
                    val main = remember {
                        TerminalMainActions(
                            onOpenAllTools = { open(Routes.FEATURES) },
                            onOpenDashboard = { openTool(Routes.DASHBOARD) },
                            onOpenSettings = { open(Routes.SETTINGS) },
                        )
                    }
                    // Like the back gesture here: the app stays, with everything that goes on in it.
                    terminal(entry, main, opening) { activity?.moveTaskToBack(true) }
                }
            }
            // Over whichever of them it is, as the choice is made in there.
            Welcome(viewModel, welcome)
            if (news.visible) {
                WhatsNewSheet(
                    versions = Versions,
                    changesUrl = RELEASES_URL,
                    onOpen = { route ->
                        if (route == settings.mainScreen.route) {
                            // It is right below.
                            news.close()
                        } else {
                            // Whoever does not come back from there has seen it all the same.
                            news.notice()
                            openTool(route)
                        }
                    },
                    onDismiss = news.close,
                )
            }
        }
        // The other one. When the user has made it the main screen meanwhile, that one takes its place.
        screen(Routes.DASHBOARD) { entry ->
            GoWhenInFront(settings.mainScreen == MainScreen.Dashboard) { openMain(MainScreen.Dashboard) }
            dashboard(entry, homeViewModel(container), null, back)
        }
        screen(Routes.TERMINAL) { entry ->
            GoWhenInFront(settings.mainScreen == MainScreen.Terminal) { openMain(MainScreen.Terminal) }
            terminal(entry, null, null, back)
        }
        screen(Routes.FEATURES) { entry ->
            val viewModel: FeaturesViewModel = viewModel(
                factory = viewModelFactory {
                    initializer { FeaturesViewModel(homeItems, container.settingsRepository) }
                },
            )
            // Usually that is the main screen, but the terminal can open this one too when it is the other one.
            // It is kept, because during the back gesture from a tool the previous entry is this one itself.
            val cameFrom = rememberSaveable { navController.previousBackStackEntry?.destination?.route.orEmpty() }
            val before = MainScreen.entries.firstOrNull { it.route == cameFrom } ?: settings.mainScreen
            FeaturesScreen(
                viewModel = viewModel,
                search = search(),
                actions = searchFrom(entry),
                onBack = back,
                before = before,
                onOpenOther = { openTool(it.route) },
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
                            portSession = container.portScanSession,
                            localNetwork = container.localNetwork,
                            settingsRepository = container.settingsRepository,
                            reportStore = container.reportStore,
                            makerList = container.makerList,
                            wakeOnLan = container.wakeOnLan,
                            servers = container.dnsServers,
                            initialTarget = target,
                        )
                    }
                },
            )
            LanScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenScope = { open(Routes.SCOPE) },
                onOpenDnsServers = { open(Routes.DNS_SERVERS) },
                onOpenReport = { open(Routes.report(it)) },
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
                            memory = container.recentHosts,
                            servers = container.dnsServers,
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
                factory = viewModelFactory {
                    initializer { ReportsViewModel(container.reportStore, container.reportImport) }
                },
            )
            ReportsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onEditReport = { open(Routes.report(it, isEdited = true)) },
            )
        }
        screen(Routes.REPORT) { entry ->
            val id = entry.arguments?.getString(Routes.ARG_ID).orEmpty()
            val viewModel: ReportViewModel = viewModel(
                factory = viewModelFactory { initializer { ReportViewModel(container.reportStore, id) } },
            )
            val isEdited = entry.arguments?.getString(Routes.ARG_EDIT) != null
            ReportScreen(viewModel = viewModel, startsEditing = isEdited, onBack = back)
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
                        PingViewModel(
                            pinger = container.pinger,
                            localNetwork = container.localNetwork,
                            reportStore = container.reportStore,
                            memory = container.recentHosts,
                            host = host,
                        )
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
                        TracerouteViewModel(
                            tracer = container.tracer,
                            localNetwork = container.localNetwork,
                            reportStore = container.reportStore,
                            memory = container.recentHosts,
                            host = host,
                        )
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
                        DnsViewModel(
                            lookup = container.dnsLookup,
                            localNetwork = container.localNetwork,
                            reportStore = container.reportStore,
                            memory = container.recentHosts,
                            servers = container.dnsServers,
                            name = name,
                            server = server,
                        )
                    }
                },
            )
            DnsScreen(
                viewModel = viewModel,
                intros = container.intros,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
                onEditServers = { open(Routes.DNS_SERVERS) },
            )
        }
        screen(Routes.fillable(Routes.tool(ToolsTab.Whois.key), Routes.ARG_HOST)) { entry ->
            val input = entry.arguments?.getString(Routes.ARG_HOST)
            val viewModel: WhoisViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        WhoisViewModel(container.whois, container.reportStore, container.recentHosts, input)
                    }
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
                            memory = container.recentHosts,
                            host = arguments?.getString(Routes.ARG_HOST),
                            port = arguments?.getString(Routes.ARG_PORT)?.toIntOrNull(),
                        )
                    }
                },
            )
            TelnetScreen(
                viewModel = viewModel,
                intros = container.intros,
                savedCommands = container.savedCommands,
                onBack = back,
                onOpenReport = { open(Routes.report(it)) },
                onOpenLink = linksFrom(entry),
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
                            memory = container.recentHosts,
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
                            memory = container.recentHosts,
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
                onOpenLink = linksFrom(entry),
                savedCommands = container.savedCommands,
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
                factory = viewModelFactory { initializer { SettingsViewModel(container.settingsRepository) } },
            )
            SettingsScreen(
                viewModel = viewModel,
                onBack = back,
                onOpenTools = { open(Routes.TOOL_SETTINGS) },
                onOpenStorage = { open(Routes.STORAGE) },
                onOpenCredits = { open(Routes.CREDITS) },
                onOpenLicense = { open(Routes.LICENSE) },
            )
        }
        screen(Routes.STORAGE) {
            val viewModel: StorageViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        StorageViewModel(
                            settingsRepository = container.settingsRepository,
                            cacheManager = container.cacheManager,
                            reportStore = container.reportStore,
                            shellHistory = container.shellHistory,
                            recentHosts = container.recentHosts,
                        )
                    }
                },
            )
            StorageScreen(
                viewModel = viewModel,
                onBack = back,
                news = { onDismiss -> WhatsNewSheet(Versions, RELEASES_URL, openTool, onDismiss) },
            )
        }
        screen(Routes.TOOL_SETTINGS) {
            val viewModel: ToolSettingsViewModel = viewModel(
                factory = viewModelFactory {
                    initializer {
                        ToolSettingsViewModel(container.settingsRepository, container.makerList)
                    }
                },
            )
            ToolSettingsScreen(
                viewModel = viewModel,
                tabbedTools = tabbedTools,
                onBack = back,
                onOpenScope = { open(Routes.SCOPE) },
                onOpenDnsServers = { open(Routes.DNS_SERVERS) },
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
        screen(Routes.DNS_SERVERS) {
            val viewModel: DnsServersViewModel = viewModel(
                factory = viewModelFactory { initializer { DnsServersViewModel(container.dnsServers) } },
            )
            DnsServersScreen(viewModel = viewModel, onBack = back)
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
 * What there is on the main screen when the app opens.
 *
 * @property title what its title says first, or null.
 * @property isCovered whether a window lies over it that the user has yet to close.
 */
private class MainOpening(val title: TitleOpening?, val isCovered: Boolean)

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
            // The longest animation is how long the change takes, even one from nothing to nothing.
            transitionSpec = { if (enabled) tween(GESTURE_FINISH_MILLIS, easing = LinearEasing) else snap() },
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
 * Calls [onGo] when it is [wanted] and the screen this is in is in front. While a back gesture only shows it below the
 * one that is leaving, it is not: the user can still change their mind.
 */
@Composable
private fun GoWhenInFront(wanted: Boolean, onGo: () -> Unit) {
    val currentOnGo by rememberUpdatedState(onGo)
    LifecycleResumeEffect(wanted) {
        if (wanted) currentOnGo()
        onPauseOrDispose {}
    }
}

/** Where the dashboard and the terminal are while they are not the main screen. */
private val MainScreen.route: String
    get() = when (this) {
        MainScreen.Dashboard -> Routes.DASHBOARD
        MainScreen.Terminal -> Routes.TERMINAL
    }

/** What is on the dashboard, for the screen this is called in. */
@Composable
private fun homeViewModel(container: AppContainer): HomeViewModel = viewModel(
    factory = viewModelFactory { initializer { HomeViewModel(homeItems, container.settingsRepository) } },
)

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
