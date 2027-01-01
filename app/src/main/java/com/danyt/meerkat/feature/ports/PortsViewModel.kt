package com.danyt.meerkat.feature.ports

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.net.DnsServers
import com.danyt.meerkat.core.net.IpRange
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.PortPreset
import com.danyt.meerkat.core.net.PortScanSession
import com.danyt.meerkat.core.net.PortScanState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.WellKnownPorts
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.dnsServerAt
import com.danyt.meerkat.core.net.formatPorts
import com.danyt.meerkat.core.net.isInScope
import com.danyt.meerkat.core.net.isLoopback
import com.danyt.meerkat.core.net.parsePorts
import com.danyt.meerkat.core.net.touchesLocalNetwork
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportHashes
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.DnsServer
import com.danyt.meerkat.core.settings.SavedPortScan
import com.danyt.meerkat.core.settings.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * @property host the address as typed.
 * @property hostError true when [host] was refused on the last attempt to scan.
 * @property customPorts the user's own port list as typed, used with [PortPreset.Custom].
 * @property customPortsError true when [customPorts] was refused on the last attempt to scan.
 * @property reportHashes fingerprints of saved and exported reports, for spotting copies.
 * @property scan the running or last scan.
 */
@Immutable
data class PortsUiState(
    val host: String = "",
    val hostError: Boolean = false,
    val preset: PortPreset = PortPreset.Common,
    val customPorts: String = "",
    val customPortsError: Boolean = false,
    val protocol: Protocol = Protocol.Tcp,
    val reportHashes: ReportHashes = ReportHashes(),
    val scan: PortScanState = PortScanState(),
    val hostIsOwn: Boolean = false,
)

/** @param initialHost the address to start with, as by a link from another tool. */
class PortsViewModel(
    private val session: PortScanSession,
    private val localNetwork: LocalNetwork,
    private val settingsRepository: SettingsRepository,
    private val reportStore: ReportStore,
    val memory: HostMemory,
    private val servers: DnsServers,
    private val initialHost: String?,
) : ViewModel() {

    private val settings: StateFlow<AppSettings> = settingsRepository.state(viewModelScope) { it }

    private val form = MutableStateFlow(
        session.state.value.let { last ->
            val form = PortsUiState().of(settingsRepository.latest.portScan)
            // Opened by a link: start with its host. Opened on its own: show the last scan again. The options are the
            // ones that were chosen here last, as that scan can come from a device's sheet, which has no choice.
            form.copy(host = initialHost ?: last.host?.toString().orEmpty())
        },
    )

    // The scan on this screen. The app runs one at a time, and links can lead to another port scanner on top of this
    // one. What is scanned there does not take away the result here.
    private val shown = MutableStateFlow(session.state.value.takeIf(::belongsHere) ?: PortScanState())

    /**
     * Whether [scan] is of use where nothing was scanned yet. One of another host than the link's is not, also when it
     * still runs: its card would stand where the user expects the host that they have come for.
     */
    private fun belongsHere(scan: PortScanState): Boolean =
        initialHost == null || scan.host?.toString() == initialHost

    /** The scan that was there before this screen. A device's sheet that led here by a link shows it as well. */
    private val before: Long? = session.state.value.startedAt

    /** A scan from elsewhere that was there when the results were cleared. It is not to take their place. */
    private var leftOut: Long? = null

    init {
        viewModelScope.launch {
            session.state.collect { now ->
                shown.update {
                    val isWanted = it.startedAt != null || belongsHere(now) && now.startedAt != leftOut
                    if (isWanted) it.followedBy(now) else it
                }
            }
        }
        viewModelScope.launch { reportStore.load() }
        refreshOwnAddress()
    }

    /**
     * Checks again whether the host is this device's address as it is now, for example after returning to the
     * screen on another network. Call when the screen comes back to the front.
     */
    fun refreshOwnAddress() = form.update { it.copy(hostIsOwn = isOwn(it.host)) }

    /** The tip is offered once per visit to the screen, until the user says not to show it again. */
    private var macTipClosed = false

    val uiState: StateFlow<PortsUiState> =
        combine(form, shown, reportStore.hashes) { form, scan, hashes ->
            form.copy(scan = scan, reportHashes = hashes)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), form.value.copy(scan = shown.value))

    /** Fills in this phone's address as it is right now, not as it was when the screen opened. */
    fun useOwnAddress() = form.update { it.copy(host = ownAddress(), hostError = false, hostIsOwn = true) }

    /**
     * True when the MAC address tip should be shown before this scan: the host is on a local network, where
     * the scan exposes the phone's MAC address, and the user has not turned the tip off.
     */
    fun shouldShowMacTip(): Boolean = !macTipClosed && !settings.value.macTipDismissed && hostIsLocal()

    /** Hides the MAC address tip. With [forever], it is not offered again; Settings can still show it. */
    fun closeMacTip(forever: Boolean) {
        macTipClosed = true
        if (forever) viewModelScope.launch { settingsRepository.setMacTipDismissed(true) }
    }

    fun setHost(text: String) = form.update { it.copy(host = text, hostError = false, hostIsOwn = isOwn(text)) }

    fun setPreset(preset: PortPreset) {
        form.update { it.copy(preset = preset) }
        remember()
    }

    fun setCustomPorts(text: String) = form.update { it.copy(customPorts = text, customPortsError = false) }

    fun setProtocol(protocol: Protocol) {
        form.update { it.copy(protocol = protocol) }
        remember()
    }

    /** Remembers the options for the next time. The list of ports only once it was used, and not while it is typed. */
    private fun remember(ports: String = settingsRepository.latest.portScan.ports) {
        val options = SavedPortScan(form.value.protocol.name, form.value.preset.name, ports)
        viewModelScope.launch { settingsRepository.setPortScan(options) }
    }

    private fun PortsUiState.of(saved: SavedPortScan) = copy(
        protocol = Protocol.entries.firstOrNull { it.name == saved.protocol } ?: protocol,
        preset = PortPreset.entries.firstOrNull { it.name == saved.preset } ?: preset,
        customPorts = saved.ports,
    )

    /** Checks the host and the port list, and marks what is wrong. Returns true when a scan can start. */
    fun validate(): Boolean {
        val state = form.value
        val hostOk = Ipv4.parse(state.host.trim()) != null
        val portsOk = !portsFor(state).isNullOrEmpty()
        form.update { it.copy(hostError = !hostOk, customPortsError = !portsOk) }
        return hostOk && portsOk
    }

    /** True when the typed host is a local address, which needs the user's permission on Android 17. */
    fun hostIsLocal(): Boolean = hostRange()?.touchesLocalNetwork() ?: false

    /**
     * The scope guard: true when the typed host is not covered by the user's authorized ranges or by a
     * network of their own, so the scan needs an explicit confirmation first.
     */
    fun hostIsOutsideScope(): Boolean {
        val range = hostRange() ?: return false
        // Loopback never leaves this phone, so it is always the user's own.
        if (range.isLoopback()) return false
        return !isInScope(range, settings.value.authorizedRanges, localNetwork.ownRanges())
    }

    /** Off Wi-Fi and Ethernet, the phone can still check itself through the loopback address. */
    private fun ownAddress(): String = localNetwork.ownAddresses().firstOrNull()?.toString() ?: LOOPBACK

    /**
     * Whether [host] already is what the fill-in button would put there, so it has nothing to add. Read fresh
     * each time: 127.0.0.1 counts only while the device has no other address, and the address can change.
     */
    private fun isOwn(host: String): Boolean = host.trim() == ownAddress()

    private fun hostRange(): IpRange? = Ipv4.parse(form.value.host.trim())?.let { IpRange(it, it) }

    /** Starts the scan. Call after [validate] returned true and any needed network access was granted. */
    fun startScan() {
        val state = form.value
        val host = Ipv4.parse(state.host.trim()) ?: return
        val ports = portsFor(state)?.takeIf { it.isNotEmpty() } ?: return
        memory.used(state.host)
        remember(state.customPorts)
        session.start(host, ports, state.protocol, state.preset.name)
        shown.value = session.state.value
    }

    /** Puts what the results belong to into the form again, which may have been changed since, for one more scan. */
    fun repeatLast() = form.update { it.of(shown.value).copy(hostError = false, customPortsError = false) }

    /** This form, filled in the way that led to [scan], if there was one. */
    private fun PortsUiState.of(scan: PortScanState): PortsUiState {
        if (scan.host == null) return this
        val used = PortPreset.entries.firstOrNull { it.name == scan.preset } ?: preset
        return copy(
            host = scan.host.toString(),
            protocol = scan.protocol,
            preset = used,
            customPorts = if (used == PortPreset.Custom) formatPorts(scan.ports) else customPorts,
        )
    }

    /** The user's own DNS servers. */
    val dnsServers: StateFlow<List<DnsServer>> = servers.saved

    /** Puts the one at [host] into that list, or takes it out again. */
    fun toggleDnsServer(host: Ipv4) {
        dnsServerAt(host.toString())?.let(servers::toggle)
    }

    fun cancelScan() = session.cancel()

    /** Forgets the results here, and for the next port scanner as well, unless they are also shown elsewhere. */
    fun clearResults() {
        val now = session.state.value.startedAt
        val isShared = initialHost != null && now == before
        if (now == shown.value.startedAt && !isShared) session.clear() else leftOut = now
        shown.value = PortScanState()
    }

    /** Remembers that the report with this fingerprint was exported to a file. */
    fun markExported(hash: String) {
        viewModelScope.launch { reportStore.markExported(hash) }
    }

    /** Saves [report] in the app, then gives [onResult] the stored copy, or null when storing failed. */
    fun saveReport(report: Report, onResult: (stored: Report?) -> Unit) {
        viewModelScope.launch {
            onResult(
                try {
                    reportStore.save(report)
                } catch (_: IOException) {
                    null
                },
            )
        }
    }

    private fun portsFor(state: PortsUiState): List<Int>? = when (state.preset) {
        PortPreset.Common -> commonPorts(state.protocol)
        PortPreset.WellKnown -> WellKnownPorts
        PortPreset.Custom -> parsePorts(state.customPorts)
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
    }
}
