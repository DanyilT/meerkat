package com.danyt.meerkat.core.net

import android.icu.text.IDNA
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import java.io.FileDescriptor
import java.io.IOException
import java.io.UncheckedIOException
import java.net.ConnectException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive

/** Where names are looked up. The system cannot stop a lookup, and without an answer one takes many seconds. */
private val lookups = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Looks up [host] (a name or an address) with the system resolver, IPv4 addresses first. A name it does not know may
 * be one of a device around, which [network] can find out. Throws [UnknownHostException] when the name does not exist.
 * Cancelling returns at once; the lookup ends unseen.
 */
suspend fun resolveHost(
    host: String,
    network: NetworkChoice = NetworkChoice.SystemDefault,
): List<InetAddress> = lookups.async {
    val name = asciiName(host.trim())
    val found = try {
        InetAddress.getAllByName(name).toList()
    } catch (error: UnknownHostException) {
        network.lookUpAround(name).ifEmpty { throw error }
    }
    found.sortedBy { if (it is Inet4Address) 0 else 1 }
}.await()

/** The name that DNS knows [address] by, or null without one. Cancelling returns at once, like [resolveHost]. */
suspend fun nameOf(address: InetAddress): String? = lookups.async {
    address.canonicalHostName.takeIf { it != address.hostAddress }?.let(::sanitizeHostname)
}.await()

/**
 * [name] the way DNS servers know it: "münchen.de" is "xn--mnchen-3ya.de" there. Names in plain ASCII stay as they are.
 * Throws [UnknownHostException] when it cannot be a name.
 *
 * @param convert does that for a name in another script, and gives null when it is none.
 */
internal fun asciiName(name: String, convert: (String) -> String? = ::toAsciiName): String =
    if (name.all { it.code < 128 }) name else convert(name) ?: throw UnknownHostException(name)

/**
 * Goes by the rules that browsers follow today. Java's own class for this, IDN, still has the first ones, which make
 * "strasse.de" of "straße.de": the name of someone else.
 */
private fun toAsciiName(name: String): String? {
    val info = IDNA.Info()
    val rules = IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_ASCII)
    return rules.nameToASCII(name, StringBuilder(), info).toString().takeUnless { info.hasErrors() }
}

/**
 * Decides which network a new connection leaves through. [LocalNetwork] knows better than the system at times; see
 * [pickNetwork].
 */
interface NetworkChoice {
    /** Called before [socket] connects or sends to [address]. */
    fun useNetworkOf(address: InetAddress, socket: Socket) = Unit

    /** The same for UDP. Waits while another thread is receiving with [socket]. */
    fun useNetworkOf(address: InetAddress, socket: DatagramSocket) = Unit

    /** The same for a socket Java has no class for, such as one for pings. */
    fun useNetworkOf(address: InetAddress, socket: FileDescriptor) = Unit

    /**
     * The DNS server to ask about [address], when the device is on a network with it but the system would ask on
     * another one. Null when the system asks the right one.
     */
    fun dnsServerFor(address: InetAddress): InetAddress? = null

    /**
     * The addresses of [name] on the networks around that the system did not ask, or none. Only for names that are
     * local by their form; see [isLocalName]. Blocking.
     */
    fun lookUpAround(name: String): List<InetAddress> = emptyList()

    /**
     * This choice with the networks as they are now. Asking the system takes a moment, so a scan with its thousands
     * of connections takes this once at its start.
     */
    fun asOfNow(): NetworkChoice = this

    /** Leaves the choice to the system. */
    object SystemDefault : NetworkChoice
}

/** Why a connection could not be made. */
enum class ConnectProblem { UnknownHost, Refused, Timeout, NoRoute, Failed }

/** What [error], thrown while connecting, means for the user. */
fun connectProblem(error: IOException): ConnectProblem {
    // Android wraps the system's own error number, which says more than the exception's class.
    val errno = (error.cause as? ErrnoException)?.errno
    return when {
        error is UnknownHostException -> ConnectProblem.UnknownHost
        error is SocketTimeoutException || errno == OsConstants.ETIMEDOUT -> ConnectProblem.Timeout
        error is NoRouteToHostException -> ConnectProblem.NoRoute
        errno == OsConstants.ENETUNREACH || errno == OsConstants.EHOSTUNREACH -> ConnectProblem.NoRoute
        // Android reports what the system itself forbids the same way, as a VPN or a firewall on the device can.
        error is ConnectException && (errno == null || errno == OsConstants.ECONNREFUSED) -> ConnectProblem.Refused
        else -> ConnectProblem.Failed
    }
}

/**
 * Opens a TCP connection to the first of [addresses] that takes it, trying them in order. When none does, the
 * first address's error is thrown: the others are usually the same host's IPv6 addresses, which fail for the
 * plain reason that the network has no IPv6.
 *
 * Blocking. [opening] gets every socket before it connects, so the caller can close it to give up. It may throw
 * to stop trying further addresses.
 *
 * @param prepare called with each socket and the address it is for, to choose the network it uses.
 */
internal fun connectToFirst(
    addresses: List<InetAddress>,
    port: Int,
    prepare: (Socket, InetAddress) -> Unit = { _, _ -> },
    timeoutMillis: Int = CONNECT_TIMEOUT_MILLIS,
    opening: (Socket) -> Unit = {},
): Socket {
    var first: IOException? = null
    for (address in addresses) {
        val socket = Socket()
        var connected = false
        try {
            opening(socket)
            prepare(socket, address)
            socket.connect(InetSocketAddress(address, port), timeoutMillis)
            connected = true
            return socket
        } catch (error: IOException) {
            first?.addSuppressed(error) ?: run { first = error }
        } finally {
            if (!connected) socket.closeQuietly()
        }
    }
    throw first ?: UnknownHostException()
}

/**
 * Connects like [connectToFirst], through the network that [network] picks, and runs [block] with the connection,
 * which is closed afterwards. Cancelling closes it at once, also while it is still being made.
 */
internal suspend fun <T> withConnection(
    addresses: List<InetAddress>,
    port: Int,
    network: NetworkChoice,
    block: suspend CoroutineScope.(Socket) -> T,
): T {
    val current = AtomicReference<Socket?>()
    return closingOnCancel(onCancel = { current.get()?.closeQuietly() }) {
        val connected = connectToFirst(addresses, port, { socket, to -> network.useNetworkOf(to, socket) }) {
            // In this order, so a cancel at any moment either finds this socket or is noticed here.
            current.set(it)
            ensureActive()
        }
        connected.use { block(it) }
    }
}

/**
 * Makes sure a connection whose other side vanished ends within about two minutes (Android 10 and newer). By default
 * the system starts to ask only after two hours, long after routers on the way have forgotten the connection.
 */
internal fun Socket.noticeSilence() {
    keepAlive = true
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    try {
        withDescriptor({ ParcelFileDescriptor.fromSocket(this) }) { socket ->
            Os.setsockoptInt(socket, OsConstants.IPPROTO_TCP, TCP_KEEPIDLE, KEEPALIVE_AFTER_SECONDS)
            Os.setsockoptInt(socket, OsConstants.IPPROTO_TCP, TCP_KEEPINTVL, KEEPALIVE_EVERY_SECONDS)
            Os.setsockoptInt(socket, OsConstants.IPPROTO_TCP, TCP_KEEPCNT, KEEPALIVE_TRIES)
        }
    } catch (_: ErrnoException) {
        // The system's own pace then.
    } catch (_: IOException) {
        // The same.
    }
}

/**
 * Runs [use] with a copy of a socket's file descriptor, for what Java has no calls for. Throws an [IOException] when
 * the socket is closed. Not before Android 10: there [open] gives out the socket's own descriptor instead of a copy,
 * and closing that one ends the connection.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal inline fun withDescriptor(open: () -> ParcelFileDescriptor?, use: (FileDescriptor) -> Unit) {
    val copy = try {
        open()
    } catch (error: UncheckedIOException) {
        throw IOException(error)
    } ?: throw SocketException("Socket is closed")
    copy.use { use(it.fileDescriptor) }
}

/** Closes the socket, ignoring a failure: there is nothing useful to do about one. */
internal fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Already closed.
    }
}

private const val CONNECT_TIMEOUT_MILLIS = 10_000

// Linux's numbers for these options, which Android does not list.
private const val TCP_KEEPIDLE = 4
private const val TCP_KEEPINTVL = 5
private const val TCP_KEEPCNT = 6
private const val KEEPALIVE_AFTER_SECONDS = 60
private const val KEEPALIVE_EVERY_SECONDS = 15
private const val KEEPALIVE_TRIES = 4
