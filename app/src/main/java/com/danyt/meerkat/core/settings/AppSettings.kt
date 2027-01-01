package com.danyt.meerkat.core.settings

/** How the app picks between its light and dark palettes. */
enum class ThemeMode { System, Light, Dark }

/** What the app opens with: the tiles, or the command line. The other one is always a tap away. */
enum class MainScreen { Dashboard, Terminal }

/** What the app's text is set in: the font of the device, or one of two that are made for easier reading. */
enum class AppFont { System, OpenDyslexic, Lexend }

/** Where on the screen the search bar is. */
enum class SearchBarPlace { Top, Bottom }

/**
 * User preferences that apply to the whole app.
 *
 * @property themeMode light, dark, or follow the system.
 * @property mainScreen what the app opens with.
 * @property accentColor accent as an opaque ARGB integer.
 * @property monochrome when true the accent is replaced by the label color (black or white).
 * @property font what the app's text is set in.
 * @property animationsEnabled when false, transitions and component animations are skipped.
 * @property blurEnabled when false, glass surfaces and screen transitions are drawn without blur.
 * @property dashboardTiles routes of the tools on the dashboard, in display order, or null if the user never
 * changed them.
 * @property authorizedRanges the scope guard list: targets the user said they may scan, as typed (an address,
 * a range, or a CIDR block). Scans outside these ask for confirmation first.
 * @property macTipDismissed true once the user chose not to see the MAC address privacy tip again.
 * @property customScan the Custom profile of the network scanner.
 * @property scanProfile the profile that the network scanner was used with last, by name, or null before that.
 * @property portScan what the port scanner was used with last.
 * @property introsEnabled whether screens introduce themselves to a new user and show an info button.
 * @property seenIntros keys of the introductions the user has already acknowledged.
 * @property newTools routes of tools that recently became available and show a "New" badge until opened.
 * @property startTabs for tools with tabs: the tab each opens on, by route, or [LAST_TAB] for the one used last.
 *   A tool that is not listed opens on its first tab.
 * @property lastTabs for tools with tabs: the tab the user looked at last, by route.
 * @property hideUnnamedBluetooth whether the Nearby tool leaves Bluetooth devices without a name out of its list.
 * @property bluetoothFilterOnMap whether the Bluetooth filter applies to the distance map too.
 * @property showCardDetails whether the NFC reader reads and shows a bank card's number and expiry date.
 * @property channelChartBand the Wi-Fi band the user last picked on the channel chart, by name, or null. A band
 *   the chart falls back to by itself is never stored here.
 * @property foldedSections keys of the sections the user folded away, such as a tool's chart.
 * @property wifiFilter the Nearby tool's Wi-Fi filter as named text entries; the tool reads and writes them.
 * @property tileSizes the size of each dashboard tile that is not large, by tile id (a tool's or tab's route), as
 *   the size's name.
 * @property speedTestConsent whether the user agreed to the internet speed test contacting Cloudflare.
 * @property dnsServers the DNS servers that the user has saved, in their order.
 * @property wakeDevices the computers saved in Wake-on-LAN, in the user's order.
 * @property terminalTextSize the size of the text in terminals, in sp, or null while the user never changed it.
 * @property sshNotificationExplained whether the user was told what the notification of an SSH connection is for.
 * @property keepsCommandHistory whether the terminal remembers the lines entered from one start to the next.
 * @property searchBar where the search bar is, in the toolbox and on the dashboard.
 * @property searchOnDashboard whether the dashboard has a search bar, too.
 * @property keepsRecentHosts whether the app remembers the hosts that the tools were used with last.
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val mainScreen: MainScreen = MainScreen.Dashboard,
    val accentColor: Int = DEFAULT_ACCENT_COLOR,
    val monochrome: Boolean = false,
    val font: AppFont = AppFont.System,
    val animationsEnabled: Boolean = true,
    val blurEnabled: Boolean = true,
    val dashboardTiles: List<String>? = null,
    val authorizedRanges: List<String> = emptyList(),
    val macTipDismissed: Boolean = false,
    val customScan: SavedScanOptions = SavedScanOptions(),
    val scanProfile: String? = null,
    val portScan: SavedPortScan = SavedPortScan(),
    val introsEnabled: Boolean = true,
    val seenIntros: Set<String> = emptySet(),
    val newTools: Set<String> = emptySet(),
    val startTabs: Map<String, String> = emptyMap(),
    val lastTabs: Map<String, String> = emptyMap(),
    val hideUnnamedBluetooth: Boolean = false,
    val bluetoothFilterOnMap: Boolean = false,
    val showCardDetails: Boolean = false,
    val channelChartBand: String? = null,
    val foldedSections: Set<String> = emptySet(),
    val wifiFilter: Map<String, String> = emptyMap(),
    val tileSizes: Map<String, String> = emptyMap(),
    val speedTestConsent: Boolean = false,
    val dnsServers: List<DnsServer> = emptyList(),
    val wakeDevices: List<WakeDevice> = emptyList(),
    val terminalTextSize: Float? = null,
    val sshNotificationExplained: Boolean = false,
    val keepsCommandHistory: Boolean = true,
    val searchBar: SearchBarPlace = SearchBarPlace.Top,
    val searchOnDashboard: Boolean = false,
    val keepsRecentHosts: Boolean = true,
) {
    /**
     * The tab the tool at [route] should open on when no tab was asked for, or null for its first tab.
     */
    fun startTabOf(route: String): String? = when (val choice = startTabs[route]) {
        LAST_TAB -> lastTabs[route]
        else -> choice
    }

    companion object {
        /** In [startTabs]: open the tab used last. */
        const val LAST_TAB = "last"

        /** A violet, used until the user picks an accent. */
        const val DEFAULT_ACCENT_COLOR: Int = 0xFF7C5CFC.toInt()
    }
}

/**
 * What the port scanner was used with last. The names are the scanner's own; one that it does not know counts as none.
 *
 * @property protocol TCP or UDP, by name, or null before the first time.
 * @property preset the set of ports, by name, or null before the first time.
 * @property ports the user's own list of ports, as typed.
 */
data class SavedPortScan(val protocol: String? = null, val preset: String? = null, val ports: String = "")

/**
 * The network scanner's Custom profile as the user typed it. The fields are kept as text, so a value the
 * scanner would refuse is still saved and can be corrected later.
 *
 * @property tcpPorts ports to try with TCP, such as "22, 80, 8000-8010".
 * @property udpPorts ports to try with UDP. Empty for none.
 * @property timeout how long each probe waits, in milliseconds.
 * @property concurrency how many probes run at the same time.
 * @property dnsServer the DNS server to ask for device names, as an address. Empty means the network's own.
 */
data class SavedScanOptions(
    val ping: Boolean = true,
    val tcpPorts: String = "22, 53, 80, 443, 445, 3389, 8080, 62078",
    val udpPorts: String = "",
    val timeout: String = "500",
    val concurrency: String = "64",
    val resolveNames: Boolean = true,
    val dnsServer: String = "",
)

/**
 * A computer saved in Wake-on-LAN.
 *
 * @property mac its network card's address, as "AA:BB:CC:DD:EE:FF".
 * @property broadcast where the magic packet is sent: usually the network's broadcast address.
 * @property port the UDP port, usually 9.
 */
data class WakeDevice(val name: String, val mac: String, val broadcast: String, val port: Int) {
    /** What the device is called: its name, or its address when it has none. */
    val label: String get() = name.ifBlank { mac }
}

/**
 * A DNS server that can be asked.
 *
 * @property address its IPv4 or IPv6 address.
 * @property name what the user calls it, or nothing.
 */
data class DnsServer(val address: String, val name: String = "") {
    /** What the server is called: its name, or its address when it has none. */
    val label: String get() = name.ifBlank { address }
}

/** How many authorized ranges a user can list. Each scan is compared with all of them. */
const val MAX_AUTHORIZED_RANGES = 50
