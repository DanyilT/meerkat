package com.danyt.meerkat.core.net

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Wake-on-LAN: a "magic packet" that switches on a sleeping or powered-off computer whose network card listens
 * for it. The computer must have Wake-on-LAN turned on, and is usually wired.
 *
 * @param network picks the network the packet leaves through.
 */
class WakeOnLan(private val network: NetworkChoice = NetworkChoice.SystemDefault) {

    /**
     * Sends the magic packet for [mac] to [broadcast] (the network's broadcast address, so the sleeping computer
     * gets it without having an address) on UDP [port], a few times, since UDP may drop a packet.
     */
    suspend fun wake(mac: ByteArray, broadcast: InetAddress, port: Int = DEFAULT_PORT) = withContext(Dispatchers.IO) {
        val packet = magicPacket(mac)
        DatagramSocket().use { socket ->
            socket.broadcast = true
            network.useNetworkOf(broadcast, socket)
            repeat(SENDS) { index ->
                socket.send(DatagramPacket(packet, packet.size, broadcast, port))
                if (index < SENDS - 1) delay(SEND_GAP_MILLIS)
            }
        }
    }

    companion object {
        /** The usual port; some devices listen on 7 instead. */
        const val DEFAULT_PORT = 9
        private const val SENDS = 3
        private const val SEND_GAP_MILLIS = 100L
    }
}

/** The magic packet: six 0xFF bytes, then the MAC address sixteen times. */
fun magicPacket(mac: ByteArray): ByteArray {
    require(mac.size == MAC_LENGTH) { "A MAC address has 6 bytes" }
    return ByteArray(MAC_LENGTH) { 0xFF.toByte() } + ByteArray(MAC_LENGTH * REPEATS) { mac[it % MAC_LENGTH] }
}

/**
 * Reads a MAC address typed in any common form: "AA:BB:CC:DD:EE:FF", "aa-bb-cc-dd-ee-ff", "aabb.ccdd.eeff", or
 * twelve hex digits. Returns null for anything else.
 */
fun parseMac(text: String): ByteArray? {
    val hex = text.trim().filterNot { it == ':' || it == '-' || it == '.' || it == ' ' }
    if (hex.length != MAC_LENGTH * 2 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return ByteArray(MAC_LENGTH) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * Formats a MAC address as it is typed, like the address fields do: only hex digits get through (upper case), and
 * a colon follows every pair typed at the end, so "aabb" becomes "AA:BB:". A colon or dash typed by hand right
 * after an added colon does nothing, a pasted address in any common form is regrouped, and a thirteenth digit is
 * refused.
 *
 * @param old the text before the change.
 * @param new the text the keyboard asks for.
 * @return the text to show.
 */
fun formatMacInput(old: String, new: String): String {
    val digits = new.uppercase().filter { it.isDigit() || it in 'A'..'F' }
    if (digits.length > MAC_LENGTH * 2) return old
    val grouped = digits.chunked(2).joinToString(":")
    val typedAtEnd = new.length == old.length + 1 && new.startsWith(old)
    // A pair just completed at the end: the colon is added, so typing goes straight on with the next pair.
    val complete = digits.isNotEmpty() && digits.length % 2 == 0 && digits.length < MAC_LENGTH * 2
    return if (typedAtEnd && complete) "$grouped:" else grouped
}

/** A MAC address as "AA:BB:CC:DD:EE:FF". */
fun formatMac(mac: ByteArray): String = mac.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

private const val MAC_LENGTH = 6
private const val REPEATS = 16
