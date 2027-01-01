package com.danyt.meerkat.feature.lan

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Badge
import com.danyt.meerkat.core.design.ChoiceChips
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.RoundIcon
import com.danyt.meerkat.core.design.SearchField
import com.danyt.meerkat.core.design.Tags
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.links.icon
import com.danyt.meerkat.core.links.label
import com.danyt.meerkat.core.makers.MakerLookup
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.DeviceKind
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanState
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ServiceGroup
import com.danyt.meerkat.core.net.guessKind
import com.danyt.meerkat.core.net.serviceGroups
import com.danyt.meerkat.core.net.serviceName

/** What the user has narrowed the list of devices down to: one of the [DeviceChoice]s, or what they search for. */
@Stable
internal class DeviceView(choice: String = DeviceChoice.ALL, query: String = "", isSearching: Boolean = false) {
    var choice by mutableStateOf(choice)

    /** What the search field holds. */
    val input = TextFieldState(query)
    val query: String get() = input.text.toString()
    var isSearching by mutableStateOf(isSearching)
        private set

    /** Whether the search was just opened, and its field has yet to get the focus. It does not when it comes back. */
    private var wantsFocus = false

    /** Whether the field is to get the focus now, which it does once. */
    fun takeFocus(): Boolean = wantsFocus.also { wantsFocus = false }

    /** Opens the search, which looks through all devices, or closes it again. */
    fun toggleSearch() {
        isSearching = !isSearching
        wantsFocus = isSearching
        input.clearText()
        choice = DeviceChoice.ALL
    }

    /** All devices again, as for a new scan. */
    fun reset() {
        isSearching = false
        input.clearText()
        choice = DeviceChoice.ALL
    }

    companion object {
        val Saver = listSaver<DeviceView, Any>(
            save = { listOf(it.choice, it.query, it.isSearching) },
            restore = { (choice, query, isSearching) ->
                DeviceView(choice as String, query as String, isSearching as Boolean)
            },
        )
    }
}

@Composable
internal fun rememberDeviceView(): DeviceView = rememberSaveable(saver = DeviceView.Saver) { DeviceView() }

/** A part of the devices one can choose to see. [key] stays the same while devices come in. */
internal class DeviceChoice(val key: String, val group: ServiceGroup?, val devices: List<Device>) {
    companion object {
        const val ALL = "all"
        const val NEW = "new"
    }
}

/** The parts of the devices that [scan] has found that are worth a look of their own, all of them first. */
internal fun choicesOf(scan: LanScanState): List<DeviceChoice> {
    val byGroup = ServiceGroup.entries.associateWith { mutableListOf<Device>() }
    scan.devices.forEach { device -> serviceGroups(device).forEach { byGroup.getValue(it) += device } }
    val new = scan.devices.filter(scan::isNew)
    return listOf(DeviceChoice(DeviceChoice.ALL, null, scan.devices)) +
        listOfNotNull(new.takeIf { it.isNotEmpty() }?.let { DeviceChoice(DeviceChoice.NEW, null, it) }) +
        byGroup.filterValues { it.isNotEmpty() }.map { (group, devices) -> DeviceChoice(group.name, group, devices) }
}

/**
 * Whether [query] is in what is known about this device: its name, its address, its MAC address, the [maker] of its
 * network chip, or an open port, by number or by name.
 */
internal fun Device.matches(query: String, maker: String? = null): Boolean {
    val wanted = query.trim()
    if (wanted.isEmpty()) return true
    fun String.has(part: String = wanted) = contains(part, ignoreCase = true)
    // However it is written: "001122", "00-11-22", or "00:11:22".
    val digits = wanted.filter { it !in ":-" }
    return address.toString().has() || hostname?.has() == true || maker?.has() == true ||
        digits.isNotEmpty() && mac?.filter(Char::isLetterOrDigit)?.has(digits) == true ||
        ports.any { it.port.toString() == wanted || serviceName(it.port, it.protocol)?.has() == true }
}

/** The devices that the list shows: a part of [choices] or what was searched for, and this one, with [own], first. */
@Composable
internal fun DeviceView.shownOf(choices: List<DeviceChoice>, own: List<Ipv4>, makers: MakerLookup?): List<Device> =
    remember(choices, choice, query, makers, own) {
        val chosen = choices.firstOrNull { it.key == choice } ?: choices.first()
        val shown = chosen.devices.filter { it.matches(query, it.mac?.let { mac -> makers?.of(mac) }) }
        shown.partition { it.address in own }.run { first + second }
    }

/** The line above the devices: the parts of them to choose from, and a way to search. */
@Composable
internal fun DeviceFilterBar(choices: List<DeviceChoice>, view: DeviceView) {
    Row(
        // As high with the field as with the chips, so the list below stays where it is.
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (view.isSearching) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (view.takeFocus()) focus.requestFocus() }
            SearchField(
                state = view.input,
                modifier = Modifier.weight(1f).padding(start = 16.dp).focusRequester(focus),
                placeholder = stringResource(R.string.lan_search),
            )
        } else {
            ChoiceChips(
                options = choices.map { "${it.title()} ${it.devices.size}" },
                selectedIndex = choices.indexOfFirst { it.key == view.choice }.coerceAtLeast(0),
                onSelected = { view.choice = choices[it].key },
                modifier = Modifier.weight(1f).padding(start = 16.dp),
                singleLine = true,
            )
        }
        IconButton(
            icon = if (view.isSearching) AppIcons.Close else AppIcons.Search,
            contentDescription =
                stringResource(if (view.isSearching) R.string.lan_search_close else R.string.lan_search),
            onClick = view::toggleSearch,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
private fun DeviceChoice.title(): String = stringResource(
    group?.label ?: if (key == DeviceChoice.NEW) R.string.lan_new else R.string.lan_all,
)

/**
 * One device that was found: what it probably is, its name and address, and what its open ports are for. A long press
 * copies the address.
 */
@Composable
internal fun DeviceRow(
    device: Device,
    isMe: Boolean,
    isNew: Boolean,
    isGateway: Boolean,
    maker: String?,
    onOpen: () -> Unit,
) {
    val colors = AppTheme.colors
    val copy = rememberCopyText()
    val address = device.address.toString()
    val name = if (isMe) stringResource(R.string.lan_this_device) else device.hostname
    val kind = remember(device, isMe, isGateway) { if (isMe) DeviceKind.Phone else guessKind(device, isGateway) }
    val services = remember(device.ports) { serviceGroups(device) }
    val about = listOfNotNull(address.takeIf { name != null }, device.hostname.takeIf { isMe }, maker)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = stringResource(R.string.link_copy),
                onLongClick = { copy(address) },
                onClick = onOpen,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RoundIcon(
            icon = kind.icon,
            modifier = Modifier.padding(top = 2.dp),
            size = 36.dp,
            soft = !isMe,
            name = kind.label?.takeIf { !isMe }?.let { stringResource(it) },
        )
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = name ?: address,
                    style = AppTheme.typography.body,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isNew) Badge(stringResource(R.string.lan_new), emphasized = true)
            }
            if (about.isNotEmpty()) {
                Text(
                    text = about.joinToString(" · "),
                    style = AppTheme.typography.subhead,
                    color = colors.secondaryLabel,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Tags(services.map { stringResource(it.label) }, Modifier.padding(top = 5.dp))
        }
        device.latencyMillis?.takeIf { !isMe }?.let {
            Box(Modifier.padding(top = 2.dp)) {
                Text(latencyText(it), style = AppTheme.typography.subhead, color = colors.secondaryLabel, maxLines = 1)
            }
        }
    }
}

/** A round-trip time for display. Anything under a millisecond is shown as "<1 ms". */
@Composable
internal fun latencyText(millis: Long): String =
    if (millis < 1) stringResource(R.string.lan_latency_under_one) else stringResource(R.string.lan_latency, millis)

@Preview(widthDp = 400)
@Composable
private fun DeviceListPreview() {
    fun device(address: String, name: String?, millis: Long, vararg ports: Int) = Device(
        address = Ipv4.parse(address)!!,
        hostname = name,
        latencyMillis = millis,
        ports = ports.map { PortResult(it, Protocol.Tcp, PortState.Open) },
    )
    val scan = LanScanState(
        devices = listOf(
            device("192.168.1.1", "router.lan", 2, 22, 53, 80),
            device("192.168.1.10", "nas.lan", 1, 22, 80, 445, 5432, 8200, 9100, 32400),
            device("192.168.1.23", "pixel.lan", 0),
            device("192.168.1.45", "front-door-camera.lan", 12, 80, 554),
            device("192.168.1.77", null, 31),
        ),
    )
    AppTheme {
        Column {
            DeviceFilterBar(choicesOf(scan), remember { DeviceView() })
            GroupedSection {
                scan.devices.forEachIndexed { index, it ->
                    DeviceRow(it, isMe = index == 2, isNew = index == 3, isGateway = index == 0, null, onOpen = {})
                }
            }
        }
    }
}
