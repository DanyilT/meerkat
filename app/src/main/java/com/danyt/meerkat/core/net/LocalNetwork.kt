package com.danyt.meerkat.core.net

import androidx.core.content.ContextCompat
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The local network the phone is on: its own [address] and the network's [prefixLength].
 *
 * @property wired true for Ethernet, false for Wi-Fi.
 */
data class LocalSubnet(val address: Ipv4, val prefixLength: Int, val wired: Boolean = false) {
    /** The whole network, for the scope guard. */
    val block: IpRange get() = cidrRange(address, prefixLength, hostsOnly = false)

    /** The network in CIDR form, such as "192.168.1.0/24". */
    val cidr: String get() = "${block.first}/$prefixLength"

    /** The network's broadcast address, such as "192.168.1.255", which reaches every device on it. */
    val broadcast: Ipv4 get() = block.last
}

/**
 * The device's own networks at one moment, read together so they cannot disagree.
 *
 * @property current the Wi-Fi or Ethernet network the device is on, or null.
 * @property hotspot the network of the device's own hotspot or tethering, or null.
 */
data class NetworkSnapshot(val current: LocalSubnet?, val hotspot: LocalSubnet?) {
    /** Both networks as ranges, for the scope guard. */
    val ownRanges: List<IpRange> get() = listOfNotNull(current?.block, hotspot?.block)

    /** The device's own address on each network. */
    val ownAddresses: List<Ipv4> get() = listOfNotNull(current?.address, hotspot?.address)
}

/** The addresses that share their first [length] bits with [address]: one network, in IPv4 or IPv6. */
data class AddressPrefix(val address: InetAddress, val length: Int) {
    operator fun contains(other: InetAddress): Boolean {
        val own = address.address
        val bytes = other.address
        if (own.size != bytes.size) return false
        val whole = length / BITS
        for (index in 0 until whole) if (own[index] != bytes[index]) return false
        val rest = length % BITS
        return rest == 0 || (own[whole].toInt() xor bytes[whole].toInt()) and 0xFF shr (BITS - rest) == 0
    }

    private companion object {
        const val BITS = 8
    }
}

/**
 * The networks right around this device: its Wi-Fi or Ethernet, and its own hotspot, with IPv6. Mobile data is not
 * one of them, although its addresses often look the same.
 *
 * @property addresses this device's own addresses there.
 * @property prefixes the networks those addresses are in.
 * @property mobileData whether a mobile data connection is up at the same time.
 */
data class NearNetworks(
    val addresses: List<InetAddress> = emptyList(),
    val prefixes: List<AddressPrefix> = emptyList(),
    val mobileData: Boolean = false,
) {
    /**
     * Whether [peer] may use a port this device listens on: this device itself, and others on the networks around it.
     *
     * The kind of address is not enough to tell. Mobile networks hand out private addresses too, so strangers there
     * would look local; and on Wi-Fi with IPv6 the neighbours have worldwide addresses.
     *
     * @param at the address of this device the peer connected to, or null when that is not known, as for UDP.
     */
    fun admit(peer: InetAddress, at: InetAddress? = null): Boolean = when {
        peer.isLoopbackAddress -> true
        at != null && at !in addresses -> false
        prefixes.any { peer in it } -> true
        // A private address from another part of the same site, such as the wired network of an office.
        else -> peer.isOnLocalNetwork() && addresses.isNotEmpty() && (at != null || !mobileData)
    }

    /** Whether [address] stands for many devices: multicast, or the broadcast address of a network around here. */
    fun isGroup(address: InetAddress): Boolean {
        if (address.isMulticastAddress) return true
        val bytes = (address as? Inet4Address)?.address ?: return false
        return bytes.all { it == 0xFF.toByte() } || prefixes.any { prefix ->
            // The last address of the network. Very small ones, such as links between two routers, have none.
            prefix.length <= MAX_BROADCAST_PREFIX && address in prefix &&
                Ipv4.of(bytes).bits or (UInt.MAX_VALUE shl (Int.SIZE_BITS - prefix.length)) == UInt.MAX_VALUE
        }
    }

    private companion object {
        const val MAX_BROADCAST_PREFIX = 30
    }
}

/**
 * Reads which local networks the device is on and shares. Needs only ACCESS_NETWORK_STATE and
 * ACCESS_WIFI_STATE, not location. Every call reads the current state; nothing is cached or sent anywhere.
 */
class LocalNetwork(context: Context) : NetworkChoice {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private val wifi = appContext.getSystemService(WifiManager::class.java)

    /**
     * Both networks at once. Prefer this over the single calls when both are needed: it asks the system once.
     *
     * Listing the network interfaces can take a few milliseconds, so call it off the main thread where possible.
     */
    fun snapshot(): NetworkSnapshot {
        val shared = sharedInterfaces()
        val current = currentSubnet(shared)
        return NetworkSnapshot(current, hotspotSubnet(shared, current))
    }

    /**
     * The Wi-Fi or Ethernet network the device is on, or null when there is none.
     *
     * A mobile data connection is never returned: its "subnet" belongs to the carrier and is not ours to scan.
     * A VPN is skipped too. With one switched on, the default network is the tunnel, whose address says nothing
     * about the local network, so the Wi-Fi or Ethernet network underneath is looked up instead. A hotspot is
     * never returned either, even on phones that list it like a Wi-Fi network.
     */
    fun currentSubnet(): LocalSubnet? = currentSubnet(sharedInterfaces())

    /**
     * The network of the device's own hotspot or USB / Bluetooth tethering, or null when none is switched on.
     *
     * Android announces which interfaces it is sharing in a broadcast that any app may read, so that is asked
     * first. Only when it gives no answer (unusual builds) does this fall back to guessing from interface
     * names, which differ between manufacturers.
     */
    fun hotspotSubnet(): LocalSubnet? = snapshot().hotspot

    /** The networks that are the user's own right now: the one the device is on, and its hotspot. */
    fun ownRanges(): List<IpRange> = snapshot().ownRanges

    /** The device's own addresses on those networks. */
    fun ownAddresses(): List<Ipv4> = snapshot().ownAddresses

    /** The networks around this device, in detail. Call it off the main thread, like [snapshot]. */
    fun near(): NearNetworks {
        val manager = connectivity ?: return NearNetworks()
        val found = mutableListOf<Pair<InetAddress, Int>>()
        var mobileData = false
        @Suppress("DEPRECATION") // The replacement needs a callback; this is a one-off read.
        for (network in manager.allNetworks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) mobileData = true
            if (!capabilities.isNear()) continue
            manager.getLinkProperties(network)?.linkAddresses?.mapTo(found) { it.address to it.prefixLength }
        }
        try {
            val shared = sharedInterfaces()
            val nics = shared?.mapNotNull(NetworkInterface::getByName)
                ?: listOfNotNull(guessHotspot(currentSubnet(shared = null)))
            for (nic in nics.filter { it.isUp }) {
                nic.interfaceAddresses.mapTo(found) { it.address to it.networkPrefixLength.toInt() }
            }
        } catch (_: SocketException) {
            // The hotspot went off this moment. The other networks still count.
        }
        val usable = found.filterNot { (address, _) -> address.isLoopbackAddress }.distinct()
        return NearNetworks(usable.map { it.first }, usable.map { AddressPrefix(it.first, it.second) }, mobileData)
    }

    /**
     * Whether Android counts a connection to [address] as local network access, which needs a permission on Android
     * 17: the kinds of address in [isOnLocalNetwork], and any other on a network this device is directly on.
     */
    fun isLocal(address: InetAddress): Boolean =
        address.isOnLocalNetwork() || near().prefixes.any { address in it }

    /**
     * Looks up [host], a name or an address, for a connection. Null when reaching it needs Android's local network
     * permission and [localAccess] says that is missing: without it the connection would only run into a timeout.
     * Throws [java.net.UnknownHostException] when the name does not exist.
     */
    suspend fun lookUp(host: String, localAccess: Boolean): List<InetAddress>? = withContext(Dispatchers.IO) {
        // Names ending in ".local" are asked for on the local network itself, so already that needs the permission.
        if (!localAccess && host.trim().trimEnd('.').endsWith(".local", ignoreCase = true)) return@withContext null
        val addresses = resolveHost(host)
        addresses.takeIf { localAccess || addresses.none(::isLocal) }
    }

    /**
     * Sends what [socket] is used for through the Wi-Fi or Ethernet network that [address] is on.
     *
     * Android does that by itself, except when that network has no internet, as with a new router or a device's own
     * access point: then mobile data stays in charge, and a connection to 192.168.88.1 would leave through it and get
     * no answer. Call it before connecting.
     */
    override fun useNetworkOf(address: InetAddress, socket: Socket) {
        otherNetworkOf(address)?.let { network -> ignoringRefusal { network.bindSocket(socket) } }
    }

    /** The same for UDP. */
    override fun useNetworkOf(address: InetAddress, socket: DatagramSocket) {
        otherNetworkOf(address)?.let { network -> ignoringRefusal { network.bindSocket(socket) } }
    }

    /** The network [address] is directly on, unless Android uses that one anyway. */
    private fun otherNetworkOf(address: InetAddress): Network? {
        val manager = connectivity ?: return null
        fun Network.holdsAddress() = manager.getLinkProperties(this)?.linkAddresses.orEmpty()
            .any { address in AddressPrefix(it.address, it.prefixLength) }
        val active = manager.activeNetwork
        if (active?.holdsAddress() == true) return null
        @Suppress("DEPRECATION") // The replacement needs a callback; this is a one-off read.
        return manager.allNetworks.firstOrNull { network ->
            network != active && manager.getNetworkCapabilities(network)?.isNear() == true && network.holdsAddress()
        }
    }

    /** A VPN can forbid going around it. The connection is then tried the normal way. */
    private inline fun ignoringRefusal(bind: () -> Unit) {
        try {
            bind()
        } catch (_: IOException) {
            // Not possible.
        } catch (_: SecurityException) {
            // Not allowed.
        }
    }

    private fun NetworkCapabilities.isNear() = !hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
        (hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))

    /** Whether the network in use is mobile data, where a speed test costs the user's data allowance. */
    fun isOnMobileData(): Boolean {
        val manager = connectivity ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /**
     * The DNS servers the network in use gave the device, IPv4 first, or an empty list without a network. With a
     * VPN on, these are the VPN's.
     */
    fun dnsServers(): List<java.net.InetAddress> {
        val manager = connectivity ?: return emptyList()
        val network = manager.activeNetwork ?: return emptyList()
        return manager.getLinkProperties(network)?.dnsServers.orEmpty()
            .sortedBy { if (it is java.net.Inet4Address) 0 else 1 }
    }

    private fun currentSubnet(shared: Set<String>?): LocalSubnet? {
        val manager = connectivity ?: return null
        val sharing = shared.orEmpty()
        val wifiOn = wifi?.isWifiEnabled != false
        @Suppress("DEPRECATION") // The replacement needs a callback; this is a one-off read.
        val candidates = listOfNotNull(manager.activeNetwork) + manager.allNetworks
        return candidates.firstNotNullOfOrNull { network ->
            val capabilities = manager.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
            val wired = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val local = wired || (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && wifiOn)
            if (!local || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@firstNotNullOfOrNull null
            val link = manager.getLinkProperties(network)?.takeIf { it.interfaceName !in sharing }
            val address = link?.linkAddresses?.firstOrNull { it.address is Inet4Address }
                ?: return@firstNotNullOfOrNull null
            LocalSubnet(address.address.address.toIpv4(), address.prefixLength, wired)
        }
    }

    private fun hotspotSubnet(shared: Set<String>?, current: LocalSubnet?): LocalSubnet? = try {
        if (shared != null) {
            shared.firstNotNullOfOrNull { name -> NetworkInterface.getByName(name)?.let(::privateSubnet) }
        } else {
            guessHotspot(current)?.let(::privateSubnet)
        }
    } catch (_: SocketException) {
        null
    }

    /**
     * Names of the interfaces Android is sharing right now (normal hotspot, local-only hotspot, USB, Bluetooth),
     * or null when the system did not say. Read from the last tethering broadcast, which Android keeps.
     */
    private fun sharedInterfaces(): Set<String>? {
        val intent = try {
            ContextCompat.registerReceiver(
                appContext,
                null,
                IntentFilter(ACTION_TETHER_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: SecurityException) {
            null
        } ?: return null
        return (
            intent.getStringArrayListExtra(EXTRA_ACTIVE_TETHER).orEmpty() +
                intent.getStringArrayListExtra(EXTRA_ACTIVE_LOCAL_ONLY).orEmpty()
            ).toSet()
    }

    /** The fallback: a tethering-style interface with a private address that the device is not online through. */
    private fun guessHotspot(current: LocalSubnet?): NetworkInterface? =
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().firstOrNull { nic ->
            val address = if (TetheringPrefixes.any { nic.name.startsWith(it) }) privateSubnet(nic)?.address else null
            address != null && address != current?.address
        }

    private fun privateSubnet(nic: NetworkInterface): LocalSubnet? {
        if (!nic.isUp || nic.isLoopback) return null
        return nic.interfaceAddresses
            .firstOrNull { it.address is Inet4Address && it.address.isSiteLocalAddress }
            ?.let { LocalSubnet(it.address.address.toIpv4(), it.networkPrefixLength.toInt()) }
    }

    private fun ByteArray.toIpv4() = Ipv4.of(this)

    private companion object {
        // The tethering broadcast and its extras. Public in Android's sources but hidden from the SDK.
        const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        const val EXTRA_ACTIVE_TETHER = "tetherArray"
        const val EXTRA_ACTIVE_LOCAL_ONLY = "android.net.extra.ACTIVE_LOCAL_ONLY"

        /** How hotspot, USB, and Bluetooth tethering interfaces are named on common Android builds. */
        val TetheringPrefixes = listOf("ap", "swlan", "softap", "wlan", "wifi_br", "rndis", "usb", "ncm", "bt-pan")
    }
}

/**
 * Whether reaching this address counts as local-network access, which Android 17 puts behind a permission:
 * private, link-local, unique local (IPv6), shared (100.64/10), multicast, and broadcast addresses.
 */
fun java.net.InetAddress.isOnLocalNetwork(): Boolean {
    val bytes = address
    val sharedV4 = this is java.net.Inet4Address && bytes[0] == 100.toByte() && (bytes[1].toInt() and 0xC0) == 0x40
    val uniqueLocalV6 = this is java.net.Inet6Address && (bytes[0].toInt() and 0xFE) == 0xFC
    val broadcastV4 = this is java.net.Inet4Address && bytes.all { it == 0xFF.toByte() }
    return isSiteLocalAddress || isLinkLocalAddress || isMulticastAddress || sharedV4 || uniqueLocalV6 || broadcastV4
}
