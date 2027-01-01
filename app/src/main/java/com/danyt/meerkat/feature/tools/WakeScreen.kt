package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.Menu
import com.danyt.meerkat.core.design.MenuItem
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.TextButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.formatMac
import com.danyt.meerkat.core.net.formatMacInput
import com.danyt.meerkat.core.net.parseMac
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.WakeDevice
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The outcome of the last wake: sent to whom, or why it failed. */
@Immutable
data class WakeResult(val name: String, val sent: Boolean)

class WakeViewModel(
    private val wakeOnLan: WakeOnLan,
    private val settingsRepository: SettingsRepository,
    private val localNetwork: LocalNetwork,
) : ViewModel() {
    val devices: StateFlow<List<WakeDevice>> = settingsRepository.state(viewModelScope) { it.wakeDevices }

    private val _result = MutableStateFlow<WakeResult?>(null)
    val result: StateFlow<WakeResult?> = _result.asStateFlow()

    /** The broadcast address of the network the device is on, to fill in for a new device. */
    fun defaultBroadcast(): String = localNetwork.currentSubnet()?.broadcast?.toString() ?: GLOBAL_BROADCAST

    /** Sends the magic packet for [device]. */
    fun wake(device: WakeDevice) {
        viewModelScope.launch {
            val mac = parseMac(device.mac)
            val sent = mac != null && try {
                val target = parseNumericAddress(device.broadcast) ?: throw IOException("Not an address")
                wakeOnLan.wake(mac, target, device.port)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            _result.value = WakeResult(device.label, sent)
        }
    }

    /** Adds [device], or replaces the one at [index]. */
    fun save(device: WakeDevice, index: Int?) {
        val list = devices.value.toMutableList()
        if (index != null && index in list.indices) list[index] = device else list += device
        viewModelScope.launch { settingsRepository.setWakeDevices(list) }
    }

    fun delete(index: Int) {
        viewModelScope.launch { settingsRepository.setWakeDevices(devices.value.filterIndexed { i, _ -> i != index }) }
    }

    private companion object {
        const val GLOBAL_BROADCAST = "255.255.255.255"
    }
}

/** Wake-on-LAN: saved computers that can be switched on from here, and a form to add one. */
@Composable
fun WakeScreen(viewModel: WakeViewModel, intros: Intros, onBack: () -> Unit) {
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The device being added (index null) or edited, while the form is open.
    var editing by remember { mutableStateOf<Pair<Int?, WakeDevice>?>(null) }
    var deleting by rememberSaveable { mutableStateOf<Int?>(null) }
    var pending by remember { mutableStateOf<WakeDevice?>(null) }
    // The magic packet is a broadcast on the local network, which Android 17 puts behind a permission.
    val askLocalAccess = rememberLocalAccess {
        pending?.let(viewModel::wake)
        pending = null
    }
    val wake = { device: WakeDevice ->
        if (hasLocalNetworkAccess(context)) {
            viewModel.wake(device)
        } else {
            pending = device
            askLocalAccess()
        }
    }

    val intro = rememberIntro(intros, IntroKeys.WAKE)
    AppScaffold(
        title = stringResource(R.string.tool_wol_title),
        onTitleClick = onBack,
        actions = { if (intro.enabled) IconButton(AppIcons.Info, stringResource(R.string.intro_button), intro.open) },
    ) {
        item(key = "about") {
            FormColumn(ToolInset.padding(bottom = 18.dp)) {
                Note(stringResource(R.string.tool_wol_about))
                UnfoldsWith(result) { last ->
                    Note(
                        stringResource(
                            if (last.sent) R.string.tool_wol_sent else R.string.tool_wol_failed,
                            last.name,
                        ),
                    )
                }
            }
        }
        item(key = "devices") {
            GroupedSection(header = stringResource(R.string.tool_wol_devices)) {
                MovingRows(
                    rows = devices.withIndex().toList(),
                    rowKey = { it.value.mac },
                    empty = { GroupedRow(stringResource(R.string.tool_wol_empty)) },
                ) { (index, device) ->
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        GroupedRow(
                            title = device.label,
                            subtitle = listOfNotNull(
                                device.mac.takeIf { device.name.isNotBlank() },
                                stringResource(R.string.tool_wol_via, device.broadcast, device.port),
                            ).joinToString("\n"),
                            onClick = { menu = true },
                            trailing = {
                                TextButton(stringResource(R.string.tool_wol_wake), onClick = { wake(device) })
                            },
                        )
                        Menu(expanded = menu, onDismiss = { menu = false }) {
                            MenuItem(stringResource(R.string.tool_wol_wake), onClick = {
                                menu = false
                                wake(device)
                            })
                            MenuItem(stringResource(R.string.action_edit), onClick = {
                                menu = false
                                editing = index to device
                            })
                            MenuItem(stringResource(R.string.action_delete), onClick = {
                                menu = false
                                deleting = index
                            })
                        }
                    }
                }
            }
        }
        item(key = "add") {
            SecondaryButton(
                text = stringResource(R.string.tool_wol_add),
                onClick = {
                    editing = null to WakeDevice("", "", viewModel.defaultBroadcast(), WakeOnLan.DEFAULT_PORT)
                },
                modifier = ToolInset.fillMaxWidth(),
            )
        }
    }

    editing?.let { (index, device) ->
        WakeForm(
            device = device,
            isNew = index == null,
            onSave = { saved ->
                viewModel.save(saved, index)
                editing = null
            },
            onWake = { draft ->
                wake(draft)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { index ->
        ConfirmDialog(
            title = stringResource(R.string.tool_wol_delete_title, devices.getOrNull(index)?.label.orEmpty()),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                viewModel.delete(index)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }

    IntroDialog(intro, stringResource(R.string.tool_wol_title)) {
        InfoText(stringResource(R.string.intro_wol_what))
        InfoHeading(stringResource(R.string.intro_needs_heading))
        InfoText(stringResource(R.string.intro_wol_needs))
        InfoText(stringResource(R.string.intro_wol_mac))
    }
}

/** The form for a device: name, MAC address, where to send, and the port. */
@Composable
private fun WakeForm(
    device: WakeDevice,
    isNew: Boolean,
    onSave: (WakeDevice) -> Unit,
    onWake: (WakeDevice) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(device) { mutableStateOf(device.name) }
    var mac by remember(device) { mutableStateOf(device.mac) }
    var broadcast by remember(device) { mutableStateOf(device.broadcast) }
    var port by remember(device) { mutableStateOf(device.port.toString()) }
    val parsedMac = parseMac(mac)
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    val valid = parsedMac != null && broadcast.isNotBlank() && portNumber != null
    val draft = {
        WakeDevice(name.trim(), parsedMac?.let(::formatMac) ?: mac.trim(), broadcast.trim(), portNumber ?: 0)
    }
    BottomSheet(
        onDismiss = onDismiss,
        title = stringResource(if (isNew) R.string.tool_wol_add else R.string.tool_wol_edit),
    ) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(
                value = name,
                onValueChange = { name = it.take(MAX_NAME) },
                label = stringResource(R.string.tool_wol_name),
                placeholder = stringResource(R.string.tool_wol_name_placeholder),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
            )
            TextField(
                value = mac,
                onValueChange = { mac = it },
                transformInput = ::formatMacInput,
                label = stringResource(R.string.tool_wol_mac),
                placeholder = stringResource(R.string.tool_wol_mac_placeholder),
                error = stringResource(R.string.tool_wol_mac_error).takeIf { mac.isNotBlank() && parsedMac == null },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = broadcast,
                    onValueChange = { broadcast = it },
                    transformInput = { old, new -> formatAddressInput(old, new, allowRange = false) },
                    label = stringResource(R.string.tool_wol_broadcast),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                    modifier = Modifier.weight(2f),
                )
                TextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = stringResource(R.string.tool_port),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.weight(1f),
                )
            }
            Note(stringResource(R.string.tool_wol_form_hint))
            PrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = { onSave(draft()) },
                enabled = valid,
                modifier = Modifier.fillMaxWidth(),
            )
            SecondaryButton(
                text = stringResource(R.string.tool_wol_wake_now),
                onClick = { onWake(draft()) },
                enabled = valid,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }
    }
}

private const val MAX_PORT = 65_535
private const val MAX_NAME = 40
