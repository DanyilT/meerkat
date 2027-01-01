package com.danyt.meerkat.app

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.feature.nearby.NearbyTab
import com.danyt.meerkat.feature.tools.ToolsTab

/** Navigation routes that the code refers to by name. Routes of tools not built yet live only in [Features]. */
object Routes {
    /** What the app opens with: the dashboard or the terminal, as the user has chosen. */
    const val HOME = "home"

    /** The dashboard while it is not what the app opens with. */
    const val DASHBOARD = "dashboard"
    const val FEATURES = "features"
    const val SETTINGS = "settings"
    const val LAN = "lan"
    const val HOTSPOT = "hotspot"
    const val NEARBY = "nearby"
    const val TOOLS = "tools"
    const val ARG_TARGET = "target"
    const val ARG_TAB = "tab"

    /** A tab of a tool that has tabs, such as [NEARBY]. */
    fun tab(route: String, tab: String) = "$route?$ARG_TAB=$tab"

    /** A tool inside [TOOLS], by its key. */
    fun tool(key: String) = "$TOOLS/$key"

    /** The pattern of [route] with optional [fields], which a link can fill in. */
    fun fillable(route: String, vararg fields: String) = fields.joinToString("&", prefix = "$route?") { "$it={$it}" }

    /**
     * The screen that [link] leads to, with its fields filled in. Null for a link that leaves the app.
     *
     * @param encode makes a value safe for a route: a "%", as in "fe80::1%wlan0", means something else there.
     */
    fun link(link: ToolLink, encode: (String) -> String = Uri::encode): String? {
        fun filled(route: String, vararg fields: Pair<String, Any?>): String {
            val values = fields.mapNotNull { (name, value) -> value?.let { "$name=${encode(it.toString())}" } }
            return if (values.isEmpty()) route else values.joinToString("&", prefix = "$route?")
        }
        return when (link) {
            is ToolLink.Lan -> filled(LAN, ARG_TARGET to link.target)
            is ToolLink.Ports -> filled(PORTS, ARG_HOST to link.host)
            is ToolLink.Ping -> filled(tool(ToolsTab.Ping.key), ARG_HOST to link.host)
            is ToolLink.Traceroute -> filled(tool(ToolsTab.Traceroute.key), ARG_HOST to link.host)
            is ToolLink.Dns -> filled(
                tool(ToolsTab.Dns.key),
                ARG_HOST to link.name.ifEmpty { null },
                ARG_SERVER to link.server,
            )
            is ToolLink.Whois -> filled(tool(ToolsTab.Whois.key), ARG_HOST to link.query)
            is ToolLink.Ssh -> filled(SSH_HOST, ARG_HOST to link.host, ARG_PORT to link.port)
            is ToolLink.Telnet ->
                filled(tool(ToolsTab.Telnet.key), ARG_HOST to link.host, ARG_PORT to link.port)
            is ToolLink.Netcat -> filled(
                tool(ToolsTab.Netcat.key),
                ARG_HOST to link.host,
                ARG_PORT to link.port,
                ARG_PROTOCOL to link.protocol.name,
            )
            is ToolLink.Web -> null
        }
    }

    /** The LAN scanner with a target filled in. */
    fun lan(target: String): String = checkNotNull(link(ToolLink.Lan(target)))
    const val PORTS = "ports"
    const val SSH = "ssh"
    const val SSH_KEYS = "ssh/keys"
    const val SSH_SESSION = "ssh/session/{id}"
    const val ARG_PORT = "port"
    const val ARG_PROTOCOL = "protocol"
    const val ARG_SERVER = "server"

    fun sshSession(id: String) = "ssh/session/$id"

    /** The form for a stored server. */
    fun sshHost(id: String) = "$SSH_HOST?$ARG_ID=$id"

    /** The form for a server: a new one, unless there are arguments. */
    const val SSH_HOST = "ssh/host"

    /** The terminal while it is not what the app opens with. */
    const val TERMINAL = "terminal"
    const val REPORTS = "reports"
    const val REPORT = "reports/{id}?edit={edit}"
    const val ARG_ID = "id"
    const val ARG_EDIT = "edit"

    /** A saved report, whose title and notes can be changed right away if it [isEdited]. */
    fun report(id: String, isEdited: Boolean = false) = "reports/$id" + if (isEdited) "?edit=true" else ""

    /** The host that tools can be opened with. */
    const val ARG_HOST = "host"

    const val CREDITS = "settings/credits"
    const val NOTICES = "settings/credits/notices"
    const val LICENSE = "settings/license"
    const val SCOPE = "settings/scope"
    const val DNS_SERVERS = "settings/dns"
    const val TOOL_SETTINGS = "settings/tools"

    /** What the app keeps and remembers, and the help it gives. */
    const val STORAGE = "settings/storage"
}

/**
 * A tool the app offers.
 *
 * @property route navigation route.
 * @property title name of the tool, as a string resource.
 * @property description one line shown on the tile, in the list of all tools, and on the "Coming soon" screen.
 * @property built false until the feature has a real screen. Unbuilt features open the placeholder.
 * @property tabs the tool's tabs, offered by a long press on its tile or row. Empty for a tool without tabs.
 * @property hub true for a tool that is a list of separate tools (Tools), false for one screen with tabs.
 */
data class Feature(
    val route: String,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val icon: ImageVector,
    val built: Boolean = false,
    val tabs: List<FeatureTab> = emptyList(),
    val hub: Boolean = false,
) {
    /** The route that opens [tab]: the tab of this screen, or for a hub the tool's own screen. */
    fun routeOf(tab: FeatureTab): String = if (hub) "$route/${tab.key}" else Routes.tab(route, tab.key)
}

/**
 * One tab of a [Feature], or one tool of a hub. [key] is passed to the tool as its [Routes.ARG_TAB] argument, or
 * names the hub's tool. [description] is the one line shown for a hub's tool.
 */
data class FeatureTab(
    val key: String,
    @param:StringRes val title: Int,
    val icon: ImageVector,
    @param:StringRes val description: Int? = null,
)

/**
 * Every tool, in the order of the dashboard and of the list of all tools: the working ones in the order they were
 * finished, then those still to come. So when one is finished, it goes after the other working ones: flip `built`, put
 * it there, and add a destination in [AppNavHost].
 */
val Features = listOf(
    Feature(Routes.LAN, R.string.feature_lan_title, R.string.feature_lan_description, AppIcons.Lan, built = true),
    Feature(
        route = Routes.PORTS,
        title = R.string.feature_ports_title,
        description = R.string.feature_ports_description,
        icon = AppIcons.Ports,
        built = true,
    ),
    Feature(
        route = Routes.HOTSPOT,
        title = R.string.feature_hotspot_title,
        description = R.string.feature_hotspot_description,
        icon = AppIcons.Hotspot,
        built = true,
    ),
    Feature(
        route = Routes.NEARBY,
        title = R.string.feature_nearby_title,
        description = R.string.feature_nearby_description,
        icon = AppIcons.Nearby,
        built = true,
        tabs = NearbyTab.entries.map { FeatureTab(it.key, it.longTitle, it.icon) },
    ),
    Feature(
        route = Routes.TOOLS,
        title = R.string.feature_tools_title,
        description = R.string.feature_tools_description,
        icon = AppIcons.Tools,
        built = true,
        tabs = ToolsTab.entries.map { FeatureTab(it.key, it.title, it.icon, it.description) },
        hub = true,
    ),
    Feature(
        route = Routes.REPORTS,
        title = R.string.feature_reports_title,
        description = R.string.feature_reports_description,
        icon = AppIcons.Reports,
        built = true,
    ),
    Feature(Routes.SSH, R.string.feature_ssh_title, R.string.feature_ssh_description, AppIcons.Terminal, built = true),
    Feature(
        route = Routes.TERMINAL,
        title = R.string.feature_terminal_title,
        description = R.string.feature_terminal_description,
        icon = AppIcons.Prompt,
        built = true,
    ),
    // Still to come.
    Feature("linux", R.string.feature_linux_title, R.string.feature_linux_description, AppIcons.Linux),
    Feature("traffic", R.string.feature_traffic_title, R.string.feature_traffic_description, AppIcons.Traffic),
)

/** What the terminal's "open" command knows, and the route each name leads to. */
val ShellPages: Map<String, String> = buildMap {
    put("dashboard", Routes.DASHBOARD)
    put("tools", Routes.FEATURES)
    put("lan", Routes.LAN)
    put("ports", Routes.PORTS)
    put("hotspot", Routes.HOTSPOT)
    put("nearby", Routes.NEARBY)
    NearbyTab.entries.forEach { put(it.key, Routes.tab(Routes.NEARBY, it.key)) }
    ToolsTab.entries.forEach { put(it.key, Routes.tool(it.key)) }
    put("reports", Routes.REPORTS)
    put("ssh", Routes.SSH)
    put("keys", Routes.SSH_KEYS)
    put("settings", Routes.SETTINGS)
    put("ranges", Routes.SCOPE)
    put("dnsservers", Routes.DNS_SERVERS)
    put("storage", Routes.STORAGE)
    put("credits", Routes.CREDITS)
}
