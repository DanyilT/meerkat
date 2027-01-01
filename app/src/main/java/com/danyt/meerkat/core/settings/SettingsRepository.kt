package com.danyt.meerkat.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.danyt.meerkat.core.settings.AppFont
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

/** Opens the settings kept in [file]. A damaged file is replaced by an empty one, so they are back at the defaults. */
fun openSettings(
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    file: () -> File,
): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    scope = scope,
    produceFile = file,
)

/**
 * Reads and writes [AppSettings] in a Preferences DataStore.
 *
 * DataStore does its own disk work on Dispatchers.IO, so these functions are safe to call from the main thread.
 */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    /** The settings as they were read last. The defaults before that, which is before there is a first screen. */
    @Volatile
    var latest: AppSettings = AppSettings()
        private set

    /** Current settings, re-emitted on every change. Falls back to defaults if the file cannot be read. */
    val settings: Flow<AppSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::toSettings)
        .distinctUntilChanged()
        .onEach { latest = it }

    /**
     * What [part] takes from the settings, while [scope] lives. It has the right value from the start, so nothing on a
     * new screen has to change, or moves by itself, once it is there.
     */
    fun <T> state(scope: CoroutineScope, part: (AppSettings) -> T): StateFlow<T> =
        settings.map(part).stateIn(scope, SharingStarted.Eagerly, part(latest))

    /**
     * Changes the settings. Where that is not possible, as on a full disk, the change is lost, and nothing else: no
     * setting is worth ending the app for, with all that runs in it.
     */
    private suspend fun write(change: (MutablePreferences) -> Unit) {
        try {
            dataStore.edit { change(it) }
        } catch (_: IOException) {
            // It stays as it was.
        }
    }

    /** Persists the light, dark, or system theme choice. */
    suspend fun setThemeMode(mode: ThemeMode) {
        write { it[Keys.themeMode] = mode.name }
    }

    /** Persists what the app opens with. */
    suspend fun setMainScreen(screen: MainScreen) {
        write { it[Keys.mainScreen] = screen.name }
    }

    /**
     * Persists the accent color and the monochrome choice together, in a single write. The alpha channel is
     * forced to opaque.
     */
    suspend fun setAccent(argb: Int, monochrome: Boolean) {
        write {
            it[Keys.accentColor] = argb or OPAQUE_ALPHA
            it[Keys.monochrome] = monochrome
        }
    }

    /** Persists whether animations are shown. */
    suspend fun setAnimationsEnabled(enabled: Boolean) {
        write { it[Keys.animationsEnabled] = enabled }
    }

    /** Persists whether blur effects are drawn. */
    suspend fun setBlurEnabled(enabled: Boolean) {
        write { it[Keys.blurEnabled] = enabled }
    }

    /** Persists which tools are on the dashboard and in what order, by route. An empty list means no tiles. */
    suspend fun setDashboardTiles(routes: List<String>) {
        write { it[Keys.dashboardTiles] = routes.distinct().joinToString(ROUTE_SEPARATOR) }
    }

    /** Persists the scope guard list. Blank entries and repeats are dropped; the order is kept. */
    suspend fun setAuthorizedRanges(ranges: List<String>) {
        val clean = ranges.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        write { it[Keys.authorizedRanges] = clean.joinToString(RANGE_SEPARATOR) }
    }

    /** Persists whether the MAC address privacy tip should stay hidden. */
    suspend fun setMacTipDismissed(dismissed: Boolean) {
        write { it[Keys.macTipDismissed] = dismissed }
    }

    /** Persists the network scanner's Custom profile, in a single write. */
    suspend fun setCustomScan(options: SavedScanOptions) {
        write {
            it[Keys.scanPing] = options.ping
            it[Keys.scanTcpPorts] = options.tcpPorts
            it[Keys.scanUdpPorts] = options.udpPorts
            it[Keys.scanTimeout] = options.timeout
            it[Keys.scanConcurrency] = options.concurrency
            it[Keys.scanResolveNames] = options.resolveNames
            it[Keys.scanDnsServer] = options.dnsServer
        }
    }

    /**
     * Adds tools that became available since the last start to the dashboard and marks them "New". Runs as one
     * write, so the layout and the badges never disagree. See [reconcileNewTools].
     *
     * @param built routes of the tools that work in this version, in catalog order.
     * @param tabs routes of each working tool's tabs and sub-tools, by the tool's route. New ones get a "New"
     *   badge but are not put on the dashboard; see [reconcileNewTabs].
     * @param soon routes of the tools not built yet, in catalog order, which stay after the working ones.
     */
    suspend fun reconcileTools(
        built: List<String>,
        tabs: Map<String, List<String>> = emptyMap(),
        soon: List<String> = emptyList(),
    ) {
        write { preferences ->
            val layoutBefore = preferences[Keys.dashboardTiles]?.split(ROUTE_SEPARATOR)?.filter { it.isNotEmpty() }
            val toolsBefore = preferences[Keys.knownTools] ?: layoutBefore?.filter { it in built }?.toSet()
            reconcileNewTabs(tabs, toolsBefore, preferences[Keys.knownTabs])?.let { update ->
                preferences[Keys.knownTabs] = update.known
                preferences[Keys.newTools] = preferences[Keys.newTools].orEmpty() + update.added
            }
            val update = reconcileNewTools(
                built = built,
                layout = layoutBefore,
                known = preferences[Keys.knownTools],
                fresh = preferences[Keys.newTools].orEmpty(),
                soon = soon,
            ) ?: return@write
            update.layout?.let { preferences[Keys.dashboardTiles] = it.joinToString(ROUTE_SEPARATOR) }
            preferences[Keys.knownTools] = update.known
            preferences[Keys.newTools] = update.fresh
        }
    }

    /** Sets the sizes of dashboard tiles in a single write: by tile id, the size's name, or null for large. */
    suspend fun setTileSizes(sizes: Map<String, String?>) {
        write { preferences ->
            // Stored as "size=id", because ids such as "nearby?tab=wifi" contain "=" themselves.
            val others = preferences[Keys.tileSizes].orEmpty().filterNot { it.substringAfter(ENTRY_SEPARATOR) in sizes }
            val changed = sizes.mapNotNull { (id, size) -> size?.let { "$it$ENTRY_SEPARATOR$id" } }
            preferences[Keys.tileSizes] = (others + changed).toSet()
        }
    }

    /** Saves the Wake-on-LAN devices, in order. */
    suspend fun setWakeDevices(devices: List<WakeDevice>) {
        write { preferences ->
            // One device per line, its fields split by tabs, which the fields themselves never hold.
            preferences[Keys.wakeDevices] = devices.joinToString(RANGE_SEPARATOR) { device ->
                listOf(device.name, device.mac, device.broadcast, device.port.toString())
                    .joinToString(FIELD_SEPARATOR) { field -> field.filterNot { it == '\t' || it == '\n' } }
            }
        }
    }

    /** Changes the list of saved DNS servers. [how] makes the new one out of the one that is there. */
    suspend fun changeDnsServers(how: (List<DnsServer>) -> List<DnsServer>) {
        write { preferences ->
            val servers = how(toDnsServers(preferences[Keys.dnsServers]))
            preferences[Keys.dnsServers] =
                servers.joinToString(RANGE_SEPARATOR) { it.address + FIELD_SEPARATOR + it.name }
        }
    }

    private fun toDnsServers(text: String?): List<DnsServer> =
        text.orEmpty().split(RANGE_SEPARATOR).filter { it.isNotEmpty() }.map { line ->
            DnsServer(line.substringBefore(FIELD_SEPARATOR), line.substringAfter(FIELD_SEPARATOR, ""))
        }

    /** Remembers the size of the text in terminals, in sp. */
    suspend fun setTerminalTextSize(size: Float) {
        write { it[Keys.terminalTextSize] = size }
    }

    /** Remembers that the user was told what the notification of an SSH connection is for. */
    suspend fun setSshNotificationExplained() {
        write { it[Keys.sshNotificationExplained] = true }
    }

    /** Whether the terminal remembers the lines entered from one start of the app to the next. */
    suspend fun setKeepsCommandHistory(keep: Boolean) {
        write { it[Keys.keepsCommandHistory] = keep }
    }

    /** Remembers the [profile] of the network scanner, by name. */
    suspend fun setScanProfile(profile: String) {
        write { it[Keys.scanProfile] = profile }
    }

    /** Remembers what the port scanner is used with. */
    suspend fun setPortScan(options: SavedPortScan) = write {
        fun put(key: Preferences.Key<String>, value: String?) {
            if (value == null) it.remove(key) else it[key] = value
        }
        put(Keys.portProtocol, options.protocol)
        put(Keys.portPreset, options.preset)
        put(Keys.portList, options.ports.ifEmpty { null })
    }

    /** Sets what the app's text is set in. */
    suspend fun setFont(font: AppFont) {
        write { it[Keys.font] = font.name }
    }

    /** Sets where the search bar is. */
    suspend fun setSearchBar(place: SearchBarPlace) {
        write { it[Keys.searchBar] = place.name }
    }

    /** Whether the dashboard has a search bar, too. */
    suspend fun setSearchOnDashboard(show: Boolean) {
        write { it[Keys.searchOnDashboard] = show }
    }

    /** Whether the app remembers the hosts that the tools were used with last. */
    suspend fun setKeepsRecentHosts(keep: Boolean) {
        write { it[Keys.keepsRecentHosts] = keep }
    }

    /** Remembers whether the user agreed to the internet speed test contacting Cloudflare. */
    suspend fun setSpeedTestConsent(agreed: Boolean) {
        write { it[Keys.speedTestConsent] = agreed }
    }

    /** Removes the "New" badge from a tool, once the user has opened it. */
    suspend fun markToolOpened(route: String) {
        write { preferences ->
            val fresh = preferences[Keys.newTools].orEmpty()
            if (route in fresh) preferences[Keys.newTools] = fresh - route
        }
    }

    /** Persists whether screens introduce themselves and show an info button. */
    suspend fun setIntrosEnabled(enabled: Boolean) {
        write { it[Keys.introsEnabled] = enabled }
    }

    /** Remembers that the introduction with [key] was acknowledged. */
    suspend fun markIntrosSeen(keys: Set<String>) {
        write { it[Keys.seenIntros] = it[Keys.seenIntros].orEmpty() + keys }
    }

    /** Forgets which introductions were acknowledged, so every screen introduces itself once more. */
    suspend fun resetIntros() {
        write { it.remove(Keys.seenIntros) }
    }

    /**
     * Sets the tab the tool at [route] opens on: a tab key, [AppSettings.LAST_TAB], or null for its first tab.
     */
    suspend fun setStartTab(route: String, tab: String?) {
        write { it[Keys.startTabs] = withEntry(it[Keys.startTabs], route, tab) }
    }

    /** Remembers [tab] as the one the user looked at last in the tool at [route]. */
    suspend fun setLastTab(route: String, tab: String) {
        write { it[Keys.lastTabs] = withEntry(it[Keys.lastTabs], route, tab) }
    }

    /** Whether the Nearby tool hides Bluetooth devices that announce no name. */
    suspend fun setHideUnnamedBluetooth(hide: Boolean) {
        write { it[Keys.hideUnnamedBluetooth] = hide }
    }

    /** Whether the NFC reader reads and shows a bank card's number and expiry date. */
    suspend fun setShowCardDetails(show: Boolean) {
        write { it[Keys.showCardDetails] = show }
    }

    /** Whether the Nearby tool's Bluetooth filter applies to its distance map too. */
    suspend fun setBluetoothFilterOnMap(apply: Boolean) {
        write { it[Keys.bluetoothFilterOnMap] = apply }
    }

    /** Remembers the Wi-Fi band the user picked on the channel chart. */
    suspend fun setChannelChartBand(band: String) {
        write { it[Keys.channelChartBand] = band }
    }

    /** Saves the Nearby tool's Wi-Fi filter, replacing the one saved before. Keys must not contain "=". */
    suspend fun setWifiFilter(entries: Map<String, String>) {
        write { preferences ->
            preferences[Keys.wifiFilter] = entries.map { (key, value) -> key + ENTRY_SEPARATOR + value }.toSet()
        }
    }

    /** Remembers whether the section with [key] is folded away. */
    suspend fun setSectionFolded(key: String, folded: Boolean) {
        write {
            val current = it[Keys.foldedSections].orEmpty()
            it[Keys.foldedSections] = if (folded) current + key else current - key
        }
    }

    private fun toSettings(preferences: Preferences): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            themeMode = ThemeMode.entries.firstOrNull { it.name == preferences[Keys.themeMode] } ?: defaults.themeMode,
            mainScreen = MainScreen.entries.firstOrNull { it.name == preferences[Keys.mainScreen] }
                ?: defaults.mainScreen,
            accentColor = preferences[Keys.accentColor]?.or(OPAQUE_ALPHA) ?: defaults.accentColor,
            monochrome = preferences[Keys.monochrome] ?: defaults.monochrome,
            animationsEnabled = preferences[Keys.animationsEnabled] ?: defaults.animationsEnabled,
            blurEnabled = preferences[Keys.blurEnabled] ?: defaults.blurEnabled,
            dashboardTiles = preferences[Keys.dashboardTiles]?.split(ROUTE_SEPARATOR)?.filter { it.isNotEmpty() },
            authorizedRanges = preferences[Keys.authorizedRanges]?.split(RANGE_SEPARATOR)?.filter { it.isNotEmpty() }
                ?: defaults.authorizedRanges,
            macTipDismissed = preferences[Keys.macTipDismissed] ?: defaults.macTipDismissed,
            customScan = SavedScanOptions(
                ping = preferences[Keys.scanPing] ?: defaults.customScan.ping,
                tcpPorts = preferences[Keys.scanTcpPorts] ?: defaults.customScan.tcpPorts,
                udpPorts = preferences[Keys.scanUdpPorts] ?: defaults.customScan.udpPorts,
                timeout = preferences[Keys.scanTimeout] ?: defaults.customScan.timeout,
                concurrency = preferences[Keys.scanConcurrency] ?: defaults.customScan.concurrency,
                resolveNames = preferences[Keys.scanResolveNames] ?: defaults.customScan.resolveNames,
                dnsServer = preferences[Keys.scanDnsServer] ?: defaults.customScan.dnsServer,
            ),
            introsEnabled = preferences[Keys.introsEnabled] ?: defaults.introsEnabled,
            seenIntros = preferences[Keys.seenIntros] ?: defaults.seenIntros,
            newTools = preferences[Keys.newTools] ?: defaults.newTools,
            startTabs = toMap(preferences[Keys.startTabs]),
            lastTabs = toMap(preferences[Keys.lastTabs]),
            hideUnnamedBluetooth = preferences[Keys.hideUnnamedBluetooth] ?: defaults.hideUnnamedBluetooth,
            bluetoothFilterOnMap = preferences[Keys.bluetoothFilterOnMap] ?: defaults.bluetoothFilterOnMap,
            showCardDetails = preferences[Keys.showCardDetails] ?: defaults.showCardDetails,
            channelChartBand = preferences[Keys.channelChartBand],
            foldedSections = preferences[Keys.foldedSections] ?: defaults.foldedSections,
            wifiFilter = toMap(preferences[Keys.wifiFilter]),
            tileSizes = preferences[Keys.tileSizes].orEmpty()
                .mapNotNull { entry -> entry.split(ENTRY_SEPARATOR, limit = 2).takeIf { it.size == 2 } }
                .associate { (size, id) -> id to size },
            speedTestConsent = preferences[Keys.speedTestConsent] ?: defaults.speedTestConsent,
            sshNotificationExplained = preferences[Keys.sshNotificationExplained] ?: defaults.sshNotificationExplained,
            keepsCommandHistory = preferences[Keys.keepsCommandHistory] ?: defaults.keepsCommandHistory,
            scanProfile = preferences[Keys.scanProfile],
            portScan = SavedPortScan(
                protocol = preferences[Keys.portProtocol],
                preset = preferences[Keys.portPreset],
                ports = preferences[Keys.portList].orEmpty(),
            ),
            font = AppFont.entries.firstOrNull { it.name == preferences[Keys.font] } ?: defaults.font,
            searchBar = SearchBarPlace.entries.firstOrNull { it.name == preferences[Keys.searchBar] }
                ?: defaults.searchBar,
            searchOnDashboard = preferences[Keys.searchOnDashboard] ?: defaults.searchOnDashboard,
            keepsRecentHosts = preferences[Keys.keepsRecentHosts] ?: defaults.keepsRecentHosts,
            dnsServers = toDnsServers(preferences[Keys.dnsServers]),
            wakeDevices = preferences[Keys.wakeDevices].orEmpty().split(RANGE_SEPARATOR).mapNotNull { line ->
                val fields = line.split(FIELD_SEPARATOR)
                val port = fields.getOrNull(3)?.toIntOrNull() ?: return@mapNotNull null
                WakeDevice(fields[0], fields[1], fields[2], port)
            },
            terminalTextSize = preferences[Keys.terminalTextSize],
        )
    }

    // Maps from route to tab are stored as a set of "route=tab" entries. Neither part contains "=".
    private fun toMap(entries: Set<String>?): Map<String, String> = entries.orEmpty()
        .mapNotNull { entry -> entry.split(ENTRY_SEPARATOR, limit = 2).takeIf { it.size == 2 } }
        .associate { (key, value) -> key to value }

    private fun withEntry(entries: Set<String>?, key: String, value: String?): Set<String> {
        val others = entries.orEmpty().filterNot { it.startsWith(key + ENTRY_SEPARATOR) }.toSet()
        return if (value == null) others else others + (key + ENTRY_SEPARATOR + value)
    }

    private object Keys {
        val themeMode = stringPreferencesKey("theme_mode")
        val mainScreen = stringPreferencesKey("main_screen")
        val accentColor = intPreferencesKey("accent_color")
        val monochrome = booleanPreferencesKey("monochrome")
        val animationsEnabled = booleanPreferencesKey("animations_enabled")
        val blurEnabled = booleanPreferencesKey("blur_enabled")
        val dashboardTiles = stringPreferencesKey("dashboard_layout")
        val authorizedRanges = stringPreferencesKey("authorized_ranges")
        val macTipDismissed = booleanPreferencesKey("mac_tip_dismissed")
        val scanPing = booleanPreferencesKey("scan_ping")
        val scanTcpPorts = stringPreferencesKey("scan_tcp_ports")
        val scanUdpPorts = stringPreferencesKey("scan_udp_ports")
        val scanTimeout = stringPreferencesKey("scan_timeout")
        val scanConcurrency = stringPreferencesKey("scan_concurrency")
        val scanResolveNames = booleanPreferencesKey("scan_resolve_names")
        val scanDnsServer = stringPreferencesKey("scan_dns_server")
        val introsEnabled = booleanPreferencesKey("intros_enabled")
        val seenIntros = stringSetPreferencesKey("seen_intros")
        val knownTools = stringSetPreferencesKey("known_tools")
        val newTools = stringSetPreferencesKey("new_tools")
        val startTabs = stringSetPreferencesKey("start_tabs")
        val lastTabs = stringSetPreferencesKey("last_tabs")
        val hideUnnamedBluetooth = booleanPreferencesKey("hide_unnamed_bluetooth")
        val bluetoothFilterOnMap = booleanPreferencesKey("bluetooth_filter_on_map")
        val showCardDetails = booleanPreferencesKey("show_card_details")
        val channelChartBand = stringPreferencesKey("channel_chart_band")
        val foldedSections = stringSetPreferencesKey("folded_sections")
        val wifiFilter = stringSetPreferencesKey("wifi_filter")
        val tileSizes = stringSetPreferencesKey("tile_sizes")
        val knownTabs = stringSetPreferencesKey("known_tabs")
        val speedTestConsent = booleanPreferencesKey("speed_test_consent")
        val sshNotificationExplained = booleanPreferencesKey("ssh_notification_explained")
        val keepsCommandHistory = booleanPreferencesKey("keeps_command_history")
        val scanProfile = stringPreferencesKey("scan_profile")
        val portProtocol = stringPreferencesKey("port_scan_protocol")
        val portPreset = stringPreferencesKey("port_scan_preset")
        val portList = stringPreferencesKey("port_scan_list")
        val font = stringPreferencesKey("font")
        val searchBar = stringPreferencesKey("search_bar")
        val searchOnDashboard = booleanPreferencesKey("search_on_dashboard")
        val keepsRecentHosts = booleanPreferencesKey("keeps_recent_hosts")
        val dnsServers = stringPreferencesKey("dns_servers")
        val wakeDevices = stringPreferencesKey("wake_devices")
        val terminalTextSize = floatPreferencesKey("terminal_text_size")
    }

    private companion object {
        const val OPAQUE_ALPHA = 0xFF000000.toInt()
        const val ROUTE_SEPARATOR = ","
        const val RANGE_SEPARATOR = "\n"
        const val ENTRY_SEPARATOR = "="
        const val FIELD_SEPARATOR = "\t"
    }
}
