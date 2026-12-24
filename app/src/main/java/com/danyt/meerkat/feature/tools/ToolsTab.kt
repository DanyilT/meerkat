package com.danyt.meerkat.feature.tools

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons

/**
 * The tools inside Tools, in list order. Each has its own screen at "tools/[key]". [key] is stored (dashboard
 * tiles, "New" badges), so it must not change.
 */
enum class ToolsTab(
    val key: String,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val icon: ImageVector,
) {
    DeviceInfo("device", R.string.tool_device_title, R.string.tool_device_description, AppIcons.Phone),
    SpeedTest("speed", R.string.tool_speed_title, R.string.tool_speed_description, AppIcons.Speed),
    Ping("ping", R.string.tool_ping_title, R.string.tool_ping_description, AppIcons.Ping),
    Traceroute("traceroute", R.string.tool_traceroute_title, R.string.tool_traceroute_description, AppIcons.Route),
    Dns("dns", R.string.tool_dns_title, R.string.tool_dns_description, AppIcons.Dns),
    Whois("whois", R.string.tool_whois_title, R.string.tool_whois_description, AppIcons.IdCard),
    WakeOnLan("wol", R.string.tool_wol_title, R.string.tool_wol_description, AppIcons.Power),
    Telnet("telnet", R.string.tool_telnet_title, R.string.tool_telnet_description, AppIcons.Terminal),
    Netcat("netcat", R.string.tool_netcat_title, R.string.tool_netcat_description, AppIcons.Plug),
}
