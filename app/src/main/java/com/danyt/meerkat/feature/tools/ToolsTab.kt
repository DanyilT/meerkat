package com.danyt.meerkat.feature.tools

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons

/** The sections that the tools are listed in, in their order. */
enum class ToolGroup(@param:StringRes val title: Int, @param:StringRes val about: Int) {
    /** What talks to a host, or measures the way to it. */
    Network(R.string.tools_network, R.string.tools_network_about),

    /** What asks others about a host, which hears nothing of that. */
    Records(R.string.tools_records, R.string.tools_records_about),

    /** What needs no network. */
    Device(R.string.tools_device, R.string.tools_device_about),
}

/**
 * The tools inside Tools, in list order: those of a [group] stand together. Each has its own screen at "tools/[key]".
 * [key] is stored (dashboard tiles, "New" badges), so it must not change.
 */
enum class ToolsTab(
    val key: String,
    val group: ToolGroup,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val icon: ImageVector,
) {
    Ping("ping", ToolGroup.Network, R.string.tool_ping_title, R.string.tool_ping_description, AppIcons.Ping),
    Traceroute(
        key = "traceroute",
        group = ToolGroup.Network,
        title = R.string.tool_traceroute_title,
        description = R.string.tool_traceroute_description,
        icon = AppIcons.Route,
    ),
    SpeedTest("speed", ToolGroup.Network, R.string.tool_speed_title, R.string.tool_speed_description, AppIcons.Speed),
    WakeOnLan("wol", ToolGroup.Network, R.string.tool_wol_title, R.string.tool_wol_description, AppIcons.Power),
    Telnet(
        key = "telnet",
        group = ToolGroup.Network,
        title = R.string.tool_telnet_title,
        description = R.string.tool_telnet_description,
        icon = AppIcons.Terminal,
    ),
    Netcat("netcat", ToolGroup.Network, R.string.tool_netcat_title, R.string.tool_netcat_description, AppIcons.Plug),
    Dns("dns", ToolGroup.Records, R.string.tool_dns_title, R.string.tool_dns_description, AppIcons.Dns),
    Whois("whois", ToolGroup.Records, R.string.tool_whois_title, R.string.tool_whois_description, AppIcons.IdCard),
    DeviceInfo(
        key = "device",
        group = ToolGroup.Device,
        title = R.string.tool_device_title,
        description = R.string.tool_device_description,
        icon = AppIcons.Phone,
    ),
}
