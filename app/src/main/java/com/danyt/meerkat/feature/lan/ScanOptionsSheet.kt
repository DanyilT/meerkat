package com.danyt.meerkat.feature.lan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.FieldButton
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.HelpButton
import com.danyt.meerkat.core.design.Menu
import com.danyt.meerkat.core.design.MenuItem
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.help.PortsHelpDialog
import com.danyt.meerkat.core.net.CustomOptions
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.withPublic
import com.danyt.meerkat.core.settings.DnsServer

/**
 * The Custom profile editor. Changes apply as they are made; swipe down to close.
 *
 * @param servers the user's own DNS servers, one of which can be asked for names.
 * @param onEditServers opens the list of them.
 */
@Composable
fun ScanOptionsSheet(
    options: CustomOptions,
    servers: List<DnsServer>,
    onChange: (CustomOptions) -> Unit,
    onEditServers: () -> Unit,
    onDismiss: () -> Unit,
) {
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.lan_options)) {
        ScanOptions(options, servers, onChange, onEditServers)
    }
}

@Composable
private fun ScanOptions(
    options: CustomOptions,
    servers: List<DnsServer>,
    onChange: (CustomOptions) -> Unit,
    onEditServers: () -> Unit,
) {
    val portsError = stringResource(R.string.lan_options_ports_error, CustomOptions.MAX_PORTS_PER_HOST)
    val portsKeyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
    val numberKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    var portsHelp by rememberSaveable { mutableStateOf<Protocol?>(null) }
    var namesHelp by rememberSaveable { mutableStateOf(false) }
    portsHelp?.let { PortsHelpDialog(it, onDismiss = { portsHelp = null }) }
    if (namesHelp) {
        val server = options.dnsServer.trim().takeIf { it.isNotEmpty() && options.dnsServerValid }
        NamesHelpDialog(server, onDismiss = { namesHelp = false })
    }
    FormColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        GroupedSwitchRow(
            title = stringResource(R.string.lan_options_ping),
            subtitle = stringResource(R.string.lan_options_ping_description),
            checked = options.ping,
            onCheckedChange = { onChange(options.copy(ping = it)) },
        )
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = options.tcpPorts,
                onValueChange = { onChange(options.copy(tcpPorts = it)) },
                label = stringResource(R.string.lan_options_tcp),
                placeholder = stringResource(R.string.lan_options_ports_placeholder),
                error = portsError.takeIf { options.tcpPortList == null },
                keyboardOptions = portsKeyboard,
                onHelp = { portsHelp = Protocol.Tcp },
            )
            TextField(
                value = options.udpPorts,
                onValueChange = { onChange(options.copy(udpPorts = it)) },
                label = stringResource(R.string.lan_options_udp),
                placeholder = stringResource(R.string.lan_options_none),
                error = portsError.takeIf { options.udpPortList == null },
                keyboardOptions = portsKeyboard,
                onHelp = { portsHelp = Protocol.Udp },
            )
            TextField(
                value = options.timeout,
                onValueChange = { onChange(options.copy(timeout = it)) },
                label = stringResource(R.string.lan_options_timeout),
                error = stringResource(
                    R.string.lan_options_range_error,
                    CustomOptions.TIMEOUT_RANGE.first,
                    CustomOptions.TIMEOUT_RANGE.last,
                ).takeIf { options.timeoutMillis == null },
                keyboardOptions = numberKeyboard,
            )
            TextField(
                value = options.concurrency,
                onValueChange = { onChange(options.copy(concurrency = it)) },
                label = stringResource(R.string.lan_options_concurrency),
                error = stringResource(
                    R.string.lan_options_range_error,
                    CustomOptions.CONCURRENCY_RANGE.first,
                    CustomOptions.CONCURRENCY_RANGE.last,
                ).takeIf { options.concurrencyValue == null },
                keyboardOptions = numberKeyboard,
            )
        }
        GroupedSwitchRow(
            title = stringResource(R.string.lan_options_names),
            subtitle = stringResource(R.string.lan_options_names_description),
            checked = options.resolveNames,
            onCheckedChange = { onChange(options.copy(resolveNames = it)) },
            titleAccessory = { HelpButton(onClick = { namesHelp = true }) },
        )
        Unfolds(options.resolveNames) {
            var presetsOpen by remember { mutableStateOf(false) }
            TextField(
                value = options.dnsServer,
                onValueChange = { onChange(options.copy(dnsServer = it)) },
                modifier = Modifier.padding(horizontal = 16.dp),
                label = stringResource(R.string.lan_options_dns),
                placeholder = stringResource(R.string.lan_options_dns_default),
                error = stringResource(R.string.ports_host_error).takeIf { !options.dnsServerValid },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, autoCorrectEnabled = false),
                transformInput = { old, new -> formatAddressInput(old, new, allowRange = false) },
                clearable = true,
                // A list of well-known servers to pick from, opened with the chevron. Typing still works.
                trailing = {
                    Box {
                        FieldButton(
                            icon = if (presetsOpen) AppIcons.ChevronUp else AppIcons.ChevronDown,
                            contentDescription = stringResource(R.string.lan_options_dns_choose),
                            onClick = { presetsOpen = !presetsOpen },
                        )
                        DnsMenu(
                            expanded = presetsOpen,
                            servers = servers,
                            selected = options.dnsServer.trim(),
                            onSelect = { address ->
                                presetsOpen = false
                                onChange(options.copy(dnsServer = address))
                            },
                            onEdit = {
                                presetsOpen = false
                                onEditServers()
                            },
                            onDismiss = { presetsOpen = false },
                        )
                    }
                },
            )
        }
        Unfolds(options.hasNoProbe) {
            Note(stringResource(R.string.lan_options_no_probe), Modifier.padding(horizontal = 16.dp))
        }
    }
}

/**
 * The list of DNS servers under the field's chevron: the network's own, the user's, and the public ones. The current
 * choice is marked with a check.
 */
@Composable
private fun DnsMenu(
    expanded: Boolean,
    servers: List<DnsServer>,
    selected: String,
    onSelect: (String) -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = AppTheme.colors
    val networks = DnsServer(address = "", name = stringResource(R.string.lan_options_dns_network))
    // A scan asks for names over IPv4 only.
    val usable = servers.withPublic().filter { Ipv4.parse(it.address) != null }
    Menu(expanded = expanded, onDismiss = onDismiss) {
        (listOf(networks) + usable).forEach { server ->
            MenuItem(
                text = server.label,
                onClick = { onSelect(server.address) },
                trailing = {
                    if (server.address == selected) {
                        Icon(AppIcons.Check, contentDescription = null, tint = colors.accent)
                    } else if (server.name.isNotBlank() && server.address.isNotEmpty()) {
                        Text(server.address, style = AppTheme.typography.subhead, color = colors.secondaryLabel)
                    }
                },
            )
        }
        MenuItem(stringResource(R.string.dns_servers_edit_list), onEdit, icon = AppIcons.Edit)
    }
}

@Preview
@Composable
private fun ScanOptionsPreview() {
    AppTheme {
        var options by remember { mutableStateOf(CustomOptions(udpPorts = "53, 99999")) }
        Box(Modifier.background(AppTheme.colors.background).padding(top = 16.dp)) {
            ScanOptions(options, listOf(DnsServer("192.168.1.5", "Pi-hole")), onChange = { options = it }, {})
        }
    }
}
