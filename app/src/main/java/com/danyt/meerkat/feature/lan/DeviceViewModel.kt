package com.danyt.meerkat.feature.lan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.makers.MakerLookup
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.net.LanScanState
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.parseMac
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Follows one device from the scan results. [address] is the dotted address the screen was opened for. */
class DeviceViewModel(
    session: LanScanSession,
    localNetwork: LocalNetwork,
    val address: String,
    makerList: MakerList? = null,
    private val wakeOnLan: WakeOnLan? = null,
) : ViewModel() {
    private val ip = Ipv4.parse(address)
    private val subnet = localNetwork.currentSubnet()

    private val _woken = MutableStateFlow<Boolean?>(null)

    /** Whether the last Wake-on-LAN packet went out, or null before any was sent. */
    val woken: StateFlow<Boolean?> = _woken

    /**
     * Whether Wake-on-LAN can reach the device: only on the network this device is on, through its broadcast
     * address. A device found by scanning another network is out of reach (routers do not pass broadcasts on).
     */
    val canWake: Boolean = ip != null && subnet != null && ip in subnet.block

    /** Sends a Wake-on-LAN packet to [mac], through the current network's broadcast address. */
    fun wake(mac: String) {
        val bytes = parseMac(mac) ?: return
        val wake = wakeOnLan ?: return
        if (!canWake) return
        viewModelScope.launch {
            _woken.value = try {
                val broadcast = subnet?.broadcast?.toInetAddress() ?: return@launch
                wake.wake(bytes, broadcast)
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    /** True when the device is this phone. There is no SSH server to connect to on the phone itself. */
    val isOwnDevice: Boolean = ip != null && ip in localNetwork.ownAddresses()

    /**
     * The device, or null when the results no longer hold it. While a scan is still running the device keeps
     * updating, for example when its name arrives. If a new scan drops it, the last known details stay.
     */
    val device: StateFlow<Device?> = session.state
        .mapNotNull(::find)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), find(session.state.value))

    private fun find(scan: LanScanState): Device? = scan.devices.firstOrNull { it.address == ip }

    /** The downloaded maker list, to name who registered the device's MAC address; null when there is none. */
    val makers: StateFlow<MakerLookup?> = makerList?.lookup ?: MutableStateFlow(null)

    init {
        makerList?.let { viewModelScope.launch { it.load() } }
    }
}

private const val GLOBAL_BROADCAST = "255.255.255.255"
