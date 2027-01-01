package com.danyt.meerkat.app

import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.feature.home.SearchPlace
import com.danyt.meerkat.feature.nearby.NearbyTab
import com.danyt.meerkat.feature.tools.ToolsTab

/** Other words for the tools and their parts, by route. Every tool that is built has some. */
private val WordsOfTools: Map<String, Int> = mapOf(
    Routes.LAN to R.string.search_lan,
    Routes.PORTS to R.string.search_ports,
    Routes.HOTSPOT to R.string.search_hotspot,
    Routes.NEARBY to R.string.search_nearby,
    Routes.tab(Routes.NEARBY, NearbyTab.Wifi.key) to R.string.search_wifi,
    Routes.tab(Routes.NEARBY, NearbyTab.Bluetooth.key) to R.string.search_bluetooth,
    Routes.tab(Routes.NEARBY, NearbyTab.Cell.key) to R.string.search_cell,
    Routes.tab(Routes.NEARBY, NearbyTab.Nfc.key) to R.string.search_nfc,
    Routes.TOOLS to R.string.search_tools,
    Routes.tool(ToolsTab.DeviceInfo.key) to R.string.search_device,
    Routes.tool(ToolsTab.SpeedTest.key) to R.string.search_speed,
    Routes.tool(ToolsTab.Ping.key) to R.string.search_ping,
    Routes.tool(ToolsTab.Traceroute.key) to R.string.search_traceroute,
    Routes.tool(ToolsTab.Dns.key) to R.string.search_dns,
    Routes.tool(ToolsTab.Whois.key) to R.string.search_whois,
    Routes.tool(ToolsTab.WakeOnLan.key) to R.string.search_wol,
    Routes.tool(ToolsTab.Telnet.key) to R.string.search_telnet,
    Routes.tool(ToolsTab.Netcat.key) to R.string.search_netcat,
    Routes.REPORTS to R.string.search_reports,
    Routes.SSH to R.string.search_ssh,
    Routes.TERMINAL to R.string.search_terminal,
)

private fun setting(route: String, title: Int, about: Int, words: Int) =
    SearchPlace(route, title, about, words, AppIcons.Settings, isSetting = true)

/** What the search in the toolbox can find: the tools that are built, their tabs and sub-tools, and the settings. */
val SearchPlaces: List<SearchPlace> = Features.filter { it.built }.flatMap { feature ->
    val parts = feature.tabs.map { tab ->
        val route = feature.routeOf(tab)
        SearchPlace(route, tab.title, tab.description ?: feature.title, WordsOfTools.getValue(route), tab.icon)
    }
    val tool = SearchPlace(
        route = feature.route,
        title = feature.title,
        about = feature.description,
        words = WordsOfTools.getValue(feature.route),
        icon = feature.icon,
    )
    listOf(tool) + parts
} + listOf(
    SearchPlace(
        route = Routes.SSH_KEYS,
        title = R.string.ssh_keys_title,
        about = R.string.feature_ssh_title,
        words = R.string.search_keys,
        icon = AppIcons.Key,
    ),
    setting(Routes.SETTINGS, R.string.settings, R.string.all_tools, R.string.search_settings),
    setting(Routes.SETTINGS, R.string.settings_theme, R.string.settings, R.string.search_theme),
    setting(Routes.SETTINGS, R.string.settings_main_screen, R.string.settings, R.string.search_main_screen),
    setting(Routes.SETTINGS, R.string.settings_accent, R.string.settings, R.string.search_accent),
    setting(Routes.SETTINGS, R.string.settings_font, R.string.settings, R.string.search_font),
    setting(Routes.SETTINGS, R.string.settings_animations, R.string.settings, R.string.search_animations),
    setting(Routes.SETTINGS, R.string.settings_blur, R.string.settings, R.string.search_blur),
    setting(Routes.SETTINGS, R.string.settings_search_bar, R.string.settings, R.string.search_search_bar),
    setting(Routes.TOOL_SETTINGS, R.string.settings_tools_row, R.string.settings, R.string.search_tool_settings),
    setting(Routes.SCOPE, R.string.scope_title, R.string.settings_tools_row, R.string.search_scope),
    setting(Routes.DNS_SERVERS, R.string.dns_servers_title, R.string.settings_tools_row, R.string.search_dns_servers),
    setting(Routes.TOOL_SETTINGS, R.string.mac_tip_row, R.string.settings_tools_row, R.string.search_mac),
    setting(Routes.TOOL_SETTINGS, R.string.settings_card_details, R.string.settings_tools_row, R.string.search_cards),
    setting(Routes.TOOL_SETTINGS, R.string.maker_list_title, R.string.settings_tools_row, R.string.search_makers),
    setting(Routes.STORAGE, R.string.settings_clear_cache, R.string.settings_storage_help, R.string.search_cache),
    setting(Routes.STORAGE, R.string.reports_delete_all, R.string.settings_storage_help, R.string.search_delete),
    setting(Routes.STORAGE, R.string.settings_recent, R.string.settings_storage_help, R.string.search_recent),
    setting(Routes.STORAGE, R.string.settings_history, R.string.settings_storage_help, R.string.search_history),
    setting(Routes.STORAGE, R.string.news_title, R.string.settings_storage_help, R.string.search_news),
    setting(Routes.STORAGE, R.string.settings_intros, R.string.settings_storage_help, R.string.search_intros),
    setting(Routes.SETTINGS, R.string.settings_version, R.string.settings, R.string.search_version),
    setting(Routes.LICENSE, R.string.license, R.string.settings, R.string.search_license),
    setting(Routes.CREDITS, R.string.credits, R.string.settings, R.string.search_credits),
    setting(Routes.SETTINGS, R.string.settings_privacy_policy, R.string.settings, R.string.search_privacy),
)
