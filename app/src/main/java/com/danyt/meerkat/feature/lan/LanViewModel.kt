package com.danyt.meerkat.feature.lan

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.makers.MakerLookup
import com.danyt.meerkat.core.net.CustomOptions
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.IpRange
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.net.LanScanState
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.PortPreset
import com.danyt.meerkat.core.net.PortScanSession
import com.danyt.meerkat.core.net.PortScanState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ScanConfig
import com.danyt.meerkat.core.net.ScanStatus
import com.danyt.meerkat.core.net.TargetError
import com.danyt.meerkat.core.net.TargetResult
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.isInScope
import com.danyt.meerkat.core.net.parseMac
import com.danyt.meerkat.core.net.parseTarget
import com.danyt.meerkat.core.net.touchesLocalNetwork
import com.danyt.meerkat.core.reports.Report
import com.danyt.meerkat.core.reports.ReportHashes
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.settings.AppSettings
import com.danyt.meerkat.core.settings.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ScanProfile { Quick, Full, Custom }

/**
 * @property target the target as typed.
 * @property targetError why [target] was refused on the last attempt to scan, or null.
 * @property currentNetwork the Wi-Fi or Ethernet network the phone is on, in CIDR form, or null when there is none.
 * @property currentNetworkWired true when [currentNetwork] is Ethernet, false for Wi-Fi.
 * @property hotspotNetwork the network of the phone's own hotspot, in CIDR form, or null when it is off.
 * @property ownAddresses this phone's own addresses, so its row in the results can be marked.
 * @property gateway the device that leads out of the current network, usually the router.
 * @property showMacTip true when the MAC address privacy tip should be offered.
 * @property reportHashes fingerprints of saved and exported reports, for spotting copies.
 * @property scan the running or last scan, unless it has nothing to do with what the screen was opened for.
 */
@Immutable
data class LanUiState(
    val target: String = "",
    val targetError: TargetError? = null,
    val currentNetwork: String? = null,
    val currentNetworkWired: Boolean = false,
    val hotspotNetwork: String? = null,
    val ownAddresses: List<Ipv4> = emptyList(),
    val gateway: Ipv4? = null,
    val profile: ScanProfile = ScanProfile.Quick,
    val custom: CustomOptions = CustomOptions(),
    val showMacTip: Boolean = false,
    val reportHashes: ReportHashes = ReportHashes(),
    val scan: LanScanState = LanScanState(),
) {
    /** The network this device is on now, when it was on another one for the scan. */
    val movedTo: String?
        get() = currentNetwork?.takeIf {
            scan.status != ScanStatus.Running && scan.network != null && it != scan.network && it != scan.target
        }
}

/** @param initialTarget the network to start with, as from the hotspot tool. */
class LanViewModel(
    private val session: LanScanSession,
    private val portSession: PortScanSession,
    private val localNetwork: LocalNetwork,
    private val settingsRepository: SettingsRepository,
    private val reportStore: ReportStore,
    private val makerList: MakerList,
    private val wakeOnLan: WakeOnLan,
    initialTarget: String? = null,
) : ViewModel() {

    // The network is read before the first frame, so the "no network" note never flashes on a connected phone.
    // The target starts from the last scan, so coming back to the screen shows what the results belong to.
    // Every network (Wi-Fi, Ethernet, and the hotspot) is read before the first frame, so the "not on a
    // network" note and the fill-in buttons are right from the start instead of flickering a moment later.
    // This takes a few milliseconds once; the regular checks after that run in the background.
    private val form = MutableStateFlow(
        localNetwork.snapshot().let { snapshot ->
            val network = snapshot.current?.cidr
            LanUiState(
                // Opened for a given target, such as a hotspot: use it. Otherwise the last scan's, then the network.
                target = initialTarget ?: session.state.value.target ?: network.orEmpty(),
                currentNetwork = network,
                currentNetworkWired = snapshot.current?.wired == true,
                hotspotNetwork = snapshot.hotspot?.cidr,
                ownAddresses = snapshot.ownAddresses,
                gateway = snapshot.current?.gateway,
                profile = profileOf(settingsRepository.latest.scanProfile) ?: ScanProfile.Quick,
                custom = CustomOptions.from(settingsRepository.latest.customScan),
            )
        },
    )

    /** True once the target was filled in by itself, so it is not filled in again after the user clears it. */
    @Volatile
    private var autoFilled = form.value.target.isNotEmpty()

    private val settings: StateFlow<AppSettings> = settingsRepository.state(viewModelScope) { it }

    /** The tip is offered once per visit to the screen, until the user says not to show it again. */
    private val macTipClosed = MutableStateFlow(false)

    /** When the scan was started that the screen does not show: an old one, not of the target it was opened for. */
    private val leftOut: Long? = session.state.value.let { last ->
        val isOther = initialTarget != null && last.target != initialTarget
        last.startedAt.takeIf { isOther && last.status != ScanStatus.Running }
    }

    private fun shown(scan: LanScanState) = if (leftOut != null && scan.startedAt == leftOut) LanScanState() else scan

    val uiState: StateFlow<LanUiState> =
        combine(form, session.state, settings, macTipClosed, reportStore.hashes) { form, scan, settings, tip, hashes ->
            form.copy(
                scan = shown(scan),
                showMacTip = !settings.macTipDismissed && !tip,
                reportHashes = hashes,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            form.value.copy(scan = shown(session.state.value)),
        )

    /** The downloaded list that names who registered a MAC address, or null when there is none. */
    val makers: StateFlow<MakerLookup?> = makerList.lookup

    /** The port scan that runs or ran last, of whichever host. */
    val portScan: StateFlow<PortScanState> = portSession.state

    private val _woken = MutableStateFlow<Pair<Ipv4, Boolean>?>(null)

    /** The device that a Wake-on-LAN packet was meant for last, and whether it went out. */
    val woken: StateFlow<Pair<Ipv4, Boolean>?> = _woken

    init {
        viewModelScope.launch { reportStore.load() }
        viewModelScope.launch { makerList.load() }
    }

    /** Reads the current network and hotspot again. Fills in the target when the user has not typed one. */
    fun refreshNetwork() {
        // Listing the network interfaces is slow enough to keep off the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            val snapshot = localNetwork.snapshot()
            val subnet = snapshot.current
            val network = subnet?.cidr
            val hotspot = snapshot.hotspot
            form.update {
                it.copy(
                    currentNetwork = network,
                    currentNetworkWired = subnet?.wired == true,
                    hotspotNetwork = hotspot?.cidr,
                    ownAddresses = snapshot.ownAddresses,
                    gateway = subnet?.gateway,
                    // Filled in by itself once, from the network the device is on (never the hotspot). After that
                    // an empty field stays empty: the user cleared it.
                    target = if (it.target.isBlank() && !autoFilled && network != null) {
                        autoFilled = true
                        network
                    } else {
                        it.target
                    },
                )
            }
        }
    }

    fun setTarget(text: String) = form.update { it.copy(target = text, targetError = null) }

    fun useCurrentNetwork() = form.update { it.copy(target = it.currentNetwork ?: it.target, targetError = null) }

    fun useHotspotNetwork() = form.update { it.copy(target = it.hotspotNetwork ?: it.target, targetError = null) }

    /** Changes the profile, and remembers it for the next time. */
    fun setProfile(profile: ScanProfile) {
        form.update { it.copy(profile = profile) }
        viewModelScope.launch { settingsRepository.setScanProfile(profile.name) }
    }

    /** Changes the Custom profile and saves it. */
    fun setCustom(options: CustomOptions) {
        form.update { it.copy(custom = options) }
        viewModelScope.launch { settingsRepository.setCustomScan(options.toSaved()) }
    }

    /** Hides the MAC address tip. With [forever], it is not offered again; Settings can still show it. */
    fun closeMacTip(forever: Boolean) {
        macTipClosed.value = true
        if (forever) viewModelScope.launch { settingsRepository.setMacTipDismissed(true) }
    }

    /** Checks the target and options. Shows the target error, if any. Returns true when a scan can start. */
    fun validate(): Boolean {
        val state = form.value
        val result = parseTarget(state.target)
        form.update { it.copy(targetError = (result as? TargetResult.Invalid)?.error) }
        return result is TargetResult.Valid && configFor(state) != null
    }

    /**
     * The scope guard: true when the typed target is not covered by the user's authorized ranges or by a
     * network of their own, so the scan needs an explicit confirmation first.
     */
    fun targetIsOutsideScope(): Boolean {
        val range = targetRange() ?: return false
        return !isInScope(range, settings.value.authorizedRanges, localNetwork.ownRanges())
    }

    /** True when the typed target includes local addresses, which need the user's permission on Android 17. */
    fun targetIsLocal(): Boolean = targetRange()?.touchesLocalNetwork() ?: false

    /** Starts the scan. Call after [validate] returned true and local network access was granted. */
    fun startScan() {
        val state = form.value
        val range = targetRange() ?: return
        val config = configFor(state) ?: return
        session.start(state.target.trim(), range, config, state.profile.name, state.currentNetwork)
    }

    /** Puts what the results belong to into the form again, which may have been changed since, for one more scan. */
    fun repeatLast() {
        val last = session.state.value
        form.update { it.copy(target = last.target ?: it.target, targetError = null) }
        profileOf(last.mode)?.let(::setProfile)
    }

    private fun profileOf(name: String?) = ScanProfile.entries.firstOrNull { it.name == name }

    // ---- One device ----

    /** Whether a port scan of [host] needs an explicit confirmation first, by the same rule as a network scan. */
    fun isOutsideScope(host: Ipv4): Boolean =
        !isInScope(IpRange(host, host), settings.value.authorizedRanges, localNetwork.ownRanges())

    /** Looks at the common ports of [host]. A port scan of another host that still runs is ended by that. */
    fun scanPorts(host: Ipv4) {
        portSession.start(host, commonPorts(Protocol.Tcp), Protocol.Tcp, PortPreset.Common.name)
    }

    fun cancelPortScan() = portSession.cancel()

    /**
     * Whether Wake-on-LAN can reach [device]: its MAC address is known, and it is on the network this device is on.
     * Routers do not pass broadcasts on.
     */
    fun canWake(device: Device): Boolean {
        val subnet = localNetwork.currentSubnet() ?: return false
        return device.mac != null && device.address in subnet.block && device.address != subnet.address
    }

    /** Sends a Wake-on-LAN packet to [device], through the current network's broadcast address. */
    fun wake(device: Device) {
        val mac = device.mac?.let(::parseMac) ?: return
        viewModelScope.launch {
            val broadcast = withContext(Dispatchers.IO) { localNetwork.currentSubnet() }?.broadcast ?: return@launch
            _woken.value = device.address to try {
                wakeOnLan.wake(mac, broadcast.toInetAddress())
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    fun cancelScan() = session.cancel()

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

    private fun targetRange(): IpRange? = (parseTarget(form.value.target) as? TargetResult.Valid)?.range

    private fun configFor(state: LanUiState): ScanConfig? = when (state.profile) {
        ScanProfile.Quick -> ScanConfig.Quick
        ScanProfile.Full -> ScanConfig.Full
        ScanProfile.Custom -> state.custom.config
    }
}
