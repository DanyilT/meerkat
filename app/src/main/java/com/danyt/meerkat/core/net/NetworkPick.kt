package com.danyt.meerkat.core.net

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** What a network is good for when it comes to reaching devices around here. */
internal enum class NetworkKind {
    /** Wi-Fi or Ethernet: there can be other devices on it. */
    Near,

    /** Mobile data: only the internet. */
    Mobile,

    /** A tunnel to somewhere else. */
    Vpn,
    Other,
}

/**
 * One of the networks the device is on.
 *
 * @property network the system's handle for it.
 * @property inUse whether Android sends everything through it that does not ask for another one.
 * @property prefixes this device's addresses on it, each with the range that is directly on it.
 * @property dnsServers the servers it names, in its order.
 * @property domains the endings it names for the devices on it, such as "fritz.box", in lower case.
 */
internal class NetworkFacts<N>(
    val network: N,
    val kind: NetworkKind,
    val inUse: Boolean,
    val prefixes: List<AddressPrefix>,
    val dnsServers: List<InetAddress> = emptyList(),
    val domains: List<String> = emptyList(),
) {
    fun holds(address: InetAddress) = prefixes.any { address in it }
}

/**
 * Which of [networks] a connection to [address] has to be sent through, or null when Android gets that right by itself.
 *
 * Android uses one network for everything. That is the wrong one for a device on a Wi-Fi without internet, such as a
 * new router or another device's own access point: mobile data stays in use then, and what is meant for 192.168.88.1
 * leaves through it and gets no answer.
 *
 * @param shared the networks of this device's own hotspot or tethering. Android reaches those on its own, but not for
 *   a connection that was sent through another network.
 */
internal fun <N> pickNetwork(
    address: InetAddress,
    networks: List<NetworkFacts<N>>,
    shared: List<AddressPrefix> = emptyList(),
): NetworkFacts<N>? {
    if (address.isLoopbackAddress || address.isAnyLocalAddress || shared.any { address in it }) return null
    // An address of this kind names the interface it is on.
    if (address is Inet6Address && address.isLinkLocalAddress) return null
    val inUse = networks.firstOrNull { it.inUse }
    // The DNS servers of mobile networks often have private addresses.
    val onInUse = inUse != null && (inUse.holds(address) || address in inUse.dnsServers)
    // On mobile data there are no neighbours, also where it has the same range of addresses as the Wi-Fi.
    if (onInUse && inUse?.kind != NetworkKind.Mobile) return null
    val others = networks.filter { it.kind == NetworkKind.Near && !it.inUse }
    others.firstOrNull { it.holds(address) }?.let { return it }
    val aroundHere = !onInUse && when (inUse?.kind) {
        // Private addresses are no use on mobile data. This one is in another part of the Wi-Fi's own site.
        NetworkKind.Mobile, null -> address.isOnLocalNetwork()
        // A private address may well be at the other end of a tunnel. "Everyone around" never is.
        NetworkKind.Vpn -> address.isEveryone()
        NetworkKind.Near, NetworkKind.Other -> false
    }
    // Some phones list their own hotspot like a Wi-Fi they are on.
    val real = others.filterNot { other -> other.prefixes.any { own -> shared.any { it.address == own.address } } }
    return if (aroundHere) real.firstOrNull() else null
}

/**
 * The DNS server to ask about [address] when Android would ask on the wrong network, or null when it would not. Only
 * a server on the local network can know the devices there.
 */
internal fun <N> pickDnsServer(
    address: InetAddress,
    networks: List<NetworkFacts<N>>,
    shared: List<AddressPrefix> = emptyList(),
): InetAddress? {
    val around = pickNetwork(address, networks, shared) ?: return null
    return around.dnsServers.filter { it.isOnLocalNetwork() || around.holds(it) }
        .minByOrNull { if (it is Inet4Address) 0 else 1 }
}

/**
 * Whether [name] is one that only a local network can know: without a dot, with an ending that does not exist on the
 * internet, or under one of the network's own [domains].
 *
 * Other names are not asked for on a Wi-Fi that Android does not use. One with a sign-in page answers every name with
 * its own address, so a mistyped name, and perhaps a password after it, would go there.
 */
internal fun isLocalName(name: String, domains: List<String> = emptyList()): Boolean {
    val plain = name.trim().trimEnd('.').lowercase()
    if (plain.isEmpty()) return false
    // A network cannot claim a whole ending such as "com" for itself.
    val endings = LocalEndings + domains.filter { '.' in it }
    return '.' !in plain || endings.any { plain == it || plain.endsWith(".$it") }
}

private val LocalEndings =
    listOf("local", "lan", "home", "home.arpa", "internal", "intranet", "private", "corp", "localdomain")

/** Whether this stands for all devices around: a multicast address, or 255.255.255.255. */
internal fun InetAddress.isEveryone() = isMulticastAddress || (address.size == 4 && address.all { it == 0xFF.toByte() })
