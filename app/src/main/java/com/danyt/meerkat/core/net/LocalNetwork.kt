package com.danyt.meerkat.core.net

import android.content.Context
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import java.io.FileDescriptor
import java.io.IOException
import java.io.UncheckedIOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The local network the phone is on: its own [address] and the network's [prefixLength].
 *
 * @property wired true for Ethernet, false for Wi-Fi.
 * @property gateway the device that leads out of this network, usually the router. Null when there is none.
 * @property signs what else tells it from another network with the same addresses: its name servers and its domain. The
 *   name of a Wi-Fi network would do so better, but Android only tells that to apps that may know the location.
 */
data class LocalSubnet(
    val address: Ipv4,
    val prefixLength: Int,
    val wired: Boolean = false,
    val gateway: Ipv4? = null,
    val signs: String = "",
) {
    /** The whole network, for the scope guard. */
    val block: IpRange get() = cidrRange(address, prefixLength, hostsOnly = false)

    /** The network in CIDR form, such as "192.168.1.0/24". */
    val cidr: String get() = "${block.first}/$prefixLength"

    /** The network's broadcast address, such as "192.168.1.255", which reaches every device on it. */
    val broadcast: Ipv4 get() = block.last

    /** The same each time the device is on this network, and on most others something else. */
    val mark: String get() = "$cidr $gateway $signs"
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

/** This device's addresses to type on another one. Those of IPv6 only when there are no others. */
fun NearNetworks.shownAddresses(): List<String> =
    addresses.filterIsInstance<Inet4Address>()
        .ifEmpty { addresses.filterNot { it.isLinkLocalAddress } }
        .mapNotNull { it.hostAddress?.substringBefore('%') }

/**
 * Decides who may use a port that this device listens on; see [NearNetworks.admit]. The networks can change meanwhile,
 * so they are read again now and then, but not for every packet: there can be thousands of them in a second.
 *
 * @param near the networks as they are when it starts.
 * @param read reads them anew.
 */
class Doorkeeper(private var near: NearNetworks, private val read: () -> NearNetworks) {
    private var readAt = System.nanoTime()

    fun admit(peer: InetAddress, at: InetAddress?): Boolean {
        val now = System.nanoTime()
        if (now - readAt > VALID_NANOS) {
            near = read()
            readAt = now
        }
        return near.admit(peer, at)
    }

    private companion object {
        const val VALID_NANOS = 5_000_000_000L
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
        val networks = networks()
        val prefixes = networks.filter { it.kind == NetworkKind.Near }.flatMap { it.prefixes } + sharedPrefixes()
        val usable = prefixes.filterNot { it.address.isLoopbackAddress }.distinct()
        return NearNetworks(usable.map { it.address }, usable, networks.any { it.kind == NetworkKind.Mobile })
    }

    /** Every network the device is on right now. */
    private fun networks(): List<NetworkFacts<Network>> {
        val manager = connectivity ?: return emptyList()
        val inUse = manager.activeNetwork
        @Suppress("DEPRECATION") // The replacement needs a callback; this is a one-off read.
        return manager.allNetworks.mapNotNull { network ->
            val capabilities = manager.getNetworkCapabilities(network) ?: return@mapNotNull null
            val link = manager.getLinkProperties(network)
            NetworkFacts(
                network = network,
                kind = capabilities.kind(),
                inUse = network == inUse,
                prefixes = link?.linkAddresses.orEmpty().map { AddressPrefix(it.address, it.prefixLength) },
                dnsServers = link?.dnsServers.orEmpty(),
                domains = link?.domains.orEmpty().lowercase().split(',', ' ').filter { it.isNotEmpty() },
            )
        }
    }

    private fun NetworkCapabilities.kind() = when {
        // First, as a VPN also names what it runs over.
        hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkKind.Vpn
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.Near
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.Near
        hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.Mobile
        else -> NetworkKind.Other
    }

    /** The networks this device shares: its hotspot, or USB and Bluetooth tethering. */
    private fun sharedPrefixes(): List<AddressPrefix> = try {
        val shared = sharedInterfaces()
        val nics = shared?.mapNotNull(NetworkInterface::getByName)
            ?: listOfNotNull(guessHotspot(currentSubnet(shared = null)))
        nics.filter { it.isUp }.flatMap { nic ->
            nic.interfaceAddresses.map { AddressPrefix(it.address, it.networkPrefixLength.toInt()) }
        }
    } catch (_: SocketException) {
        // It went off this moment.
        emptyList()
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
        if (!localAccess && isAskedAround(host)) return@withContext null
        val addresses = resolveHost(host, this@LocalNetwork)
        addresses.takeIf { localAccess || addresses.none(::isLocal) }
    }

    /** Like [lookUp], for a tool that only uses the first address. What the others are makes no difference then. */
    suspend fun lookUpFirst(host: String, localAccess: Boolean): InetAddress? = withContext(Dispatchers.IO) {
        if (!localAccess && isAskedAround(host)) return@withContext null
        resolveHost(host, this@LocalNetwork).first().takeIf { localAccess || !isLocal(it) }
    }

    /** Names ending in ".local" are asked for on the local network itself, so already that needs the permission. */
    private fun isAskedAround(host: String) = host.trim().trimEnd('.').endsWith(".local", ignoreCase = true)

    // One connection at a time asks anew: the networks change while the app runs.
    override fun useNetworkOf(address: InetAddress, socket: Socket) = asOfNow().useNetworkOf(address, socket)

    override fun useNetworkOf(address: InetAddress, socket: DatagramSocket) = asOfNow().useNetworkOf(address, socket)

    override fun useNetworkOf(address: InetAddress, socket: FileDescriptor) = asOfNow().useNetworkOf(address, socket)

    override fun dnsServerFor(address: InetAddress) = asOfNow().dnsServerFor(address)

    override fun lookUpAround(name: String) = asOfNow().lookUpAround(name)

    override fun asOfNow(): NetworkChoice {
        val networks = networks()
        // The usual case: the network around is the one in use, and Android needs no help.
        if (networks.none { it.kind == NetworkKind.Near && !it.inUse }) return NetworkChoice.SystemDefault
        return KnownNetworks(networks, sharedPrefixes())
    }

    /** The networks at one moment, and the way to use another one than Android would. */
    private class KnownNetworks(
        private val networks: List<NetworkFacts<Network>>,
        private val shared: List<AddressPrefix>,
    ) : NetworkChoice {
        override fun useNetworkOf(address: InetAddress, socket: Socket) = through(address) { it.bindSocket(socket) }

        override fun useNetworkOf(address: InetAddress, socket: DatagramSocket) =
            through(address) { it.bindSocket(socket) }

        override fun useNetworkOf(address: InetAddress, socket: FileDescriptor) =
            through(address) { it.bindSocket(socket) }

        override fun dnsServerFor(address: InetAddress) = pickDnsServer(address, networks, shared)

        override fun lookUpAround(name: String): List<InetAddress> {
            // What a VPN's DNS server does not know is not asked for outside of it.
            if (networks.any { it.inUse && it.kind == NetworkKind.Vpn }) return emptyList()
            for (around in networks.filter { it.kind == NetworkKind.Near && !it.inUse }) {
                if (!isLocalName(name, around.domains)) continue
                try {
                    return around.network.getAllByName(name).toList()
                } catch (_: UnknownHostException) {
                    // Perhaps the next one knows it.
                }
            }
            return emptyList()
        }

        private inline fun through(address: InetAddress, bind: (Network) -> Unit) {
            val network = pickNetwork(address, networks, shared)?.network ?: return
            try {
                bind(network)
            } catch (_: IOException) {
                // The network is gone, or a VPN forbids going around it. The connection is tried the normal way.
            } catch (_: UncheckedIOException) {
                // The socket was closed at this moment, by a cancel. Using it fails next, in the usual way.
            }
        }
    }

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
            val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            LocalSubnet(
                address = address.address.address.toIpv4(),
                prefixLength = address.prefixLength,
                wired = wired,
                gateway = gateway?.takeUnless { it.isAnyLocalAddress }?.address?.toIpv4(),
                signs = (link.dnsServers.map { it.hostAddress }.sortedBy { it } + link.domains).joinToString(" "),
            )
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
