package com.danyt.meerkat.core.net

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where a netcat session stands.
 *
 * @property peer who gets what is sent, as "address:port", or null while there is nobody.
 * @property peers everyone who can be answered, when there may be several (listening with UDP).
 * @property weFinished and [theyFinished]: which sides said they have nothing more to send (TCP).
 */
data class NetcatStatus(
    val phase: Phase = Phase.Opening,
    val peer: String? = null,
    val peers: List<String> = emptyList(),
    val weFinished: Boolean = false,
    val theyFinished: Boolean = false,
) {
    enum class Phase { Opening, Waiting, Open }

    val canSend: Boolean get() = phase == Phase.Open && peer != null && !weFinished
}

/**
 * A raw connection over TCP or UDP, in either direction, like the netcat program: what goes in comes out on the
 * other side unchanged. What happens is written to [log].
 *
 * Use it once: run [connect] or [listen], and [send] meanwhile. Cancelling either closes everything at once.
 *
 * @param network picks the network each connection leaves through.
 * @param onReceived gets everything that comes in, for more than the log keeps. It is called on the thread that
 *   receives, so the other side has to wait for as long as it takes.
 */
class NetcatSession(
    private val log: NetcatLog,
    private val network: NetworkChoice = NetworkChoice.SystemDefault,
    private val onReceived: (ByteArray) -> Unit = {},
) {
    private val _status = MutableStateFlow(NetcatStatus())
    val status: StateFlow<NetcatStatus> = _status.asStateFlow()

    /**
     * The way to the other side.
     *
     * @property finish says that nothing more will be sent.
     * @property over ends a conversation whose other side has finished: completed when this side has too.
     */
    private class Link(
        val peer: String,
        val send: (ByteArray) -> Unit,
        val finish: () -> Unit = {},
        val over: CompletableDeferred<Unit> = CompletableDeferred(),
    )

    @Volatile
    private var link: Link? = null
    private val sending = Mutex()

    /** Those who sent a UDP packet to the port this one listens on, and how to answer each. */
    private val callers = LinkedHashMap<String, Link>()

    /** The device connected to the TCP port this one listens on. */
    private val visit = AtomicReference<Visit?>()

    /**
     * Opens a connection to the first of [addresses] that works, and returns when both sides are done with it.
     * Throws an [IOException] when none does or the connection breaks.
     *
     * @param group whether the address stands for many devices (broadcast or multicast). Over UDP they then all may
     *   answer, each from its own address.
     */
    suspend fun connect(protocol: Protocol, addresses: List<InetAddress>, port: Int, group: Boolean = false) =
        withContext(Dispatchers.IO) {
            when {
                protocol == Protocol.Tcp -> connectTcp(addresses, port)
                group -> connectGroup(addresses.first(), port)
                else -> connectUdp(addresses, port)
            }
        }

    /**
     * Waits on [port] for others, until cancelled. TCP serves one device at a time and then waits for the next;
     * UDP takes packets from everyone and answers the first who sent one, until [answer] picks someone else.
     * Throws an [IOException] when the port cannot be used.
     *
     * @param admit whether a device may talk to this one. It gets the device's address and, for TCP, the address of
     *   this device it connected to; see [NearNetworks.admit].
     */
    suspend fun listen(protocol: Protocol, port: Int, admit: (peer: InetAddress, at: InetAddress?) -> Boolean) =
        withContext(Dispatchers.IO) {
            when (protocol) {
                Protocol.Tcp -> listenTcp(port, admit)
                Protocol.Udp -> listenUdp(port, admit)
            }
        }

    /** Sends [bytes] to the other side. False when it did not work, which the log then says. */
    suspend fun send(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        sending.withLock {
            val link = link ?: return@withLock false
            // Written down first, or a fast answer would stand before what it answers.
            val entry = log.sent(bytes, link.peer)
            try {
                link.send(bytes)
                true
            } catch (_: IOException) {
                log.notSent(entry, link.peer)
                // Over TCP that means the connection is gone. If the other side had finished too, nothing is left.
                link.over.complete(Unit)
                false
            }
        }
    }

    /** Sends to [peer] from now on: one of [NetcatStatus.peers]. */
    fun answer(peer: String) {
        synchronized(callers) {
            link = callers[peer] ?: return
            _status.update { it.copy(peer = peer) }
        }
    }

    /** Tells the other side that nothing more will be sent. It can still send. TCP only. */
    suspend fun finishSending() = withContext(Dispatchers.IO) {
        sending.withLock {
            val link = link ?: return@withLock
            if (_status.value.weFinished) return@withLock
            try {
                link.finish()
            } catch (_: IOException) {
                // The connection is gone already; the reading side says so.
            }
            log.note(NetcatEvent.WeFinished, link.peer)
            _status.update { it.copy(weFinished = true) }
            if (_status.value.theyFinished) link.over.complete(Unit)
        }
    }

    /** Disconnects the device that is connected to the port this one listens on, and waits for the next. */
    fun letGo() {
        visit.get()?.end()
    }

    private suspend fun connectTcp(addresses: List<InetAddress>, port: Int) {
        withConnection(addresses, port, network) { socket ->
            log.note(NetcatEvent.Connected, socket.peer())
            converse(socket, onFinished = {})
        }
    }

    private fun received(bytes: ByteArray, length: Int, peer: String?, stream: Boolean) {
        log.received(bytes, length, peer, stream)
        onReceived(bytes.copyOf(length))
    }

    /** Receives until the other side has nothing more to send, and stays until this side is done as well. */
    private suspend fun converse(socket: Socket, onFinished: () -> Unit) {
        val peer = socket.peer()
        socket.tcpNoDelay = true
        socket.noticeSilence()
        val output = socket.getOutputStream()
        val current = Link(peer, send = output::write, finish = socket::shutdownOutput)
        link = current
        _status.value = NetcatStatus(NetcatStatus.Phase.Open, peer)
        try {
            val input = socket.getInputStream()
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                received(buffer, count, peer, stream = true)
            }
            log.note(NetcatEvent.TheyFinished, peer)
            _status.update { it.copy(theyFinished = true) }
            onFinished()
            if (!_status.value.weFinished) current.over.await()
        } finally {
            link = null
        }
    }

    /** A device's visit to the TCP port this one listens on. */
    private class Visit(val socket: Socket) {
        lateinit var job: Job

        /** Whether it has nothing more to send, so that it can make room for the next one. */
        @Volatile
        var finished = false

        /** Whether this side ended it. */
        @Volatile
        var ended = false
            private set

        fun end() {
            ended = true
            // Whatever it waits for fails now.
            socket.closeQuietly()
            job.cancel()
        }
    }

    private suspend fun listenTcp(port: Int, admit: (InetAddress, InetAddress?) -> Boolean) {
        val server = ServerSocket()
        val turnedAway = TurnedAway()
        closingOnCancel(
            onCancel = {
                server.closeQuietly()
                visit.get()?.socket?.closeQuietly()
            },
        ) {
            try {
                server.reuseAddress = true
                server.bind(InetSocketAddress(port))
                log.note(NetcatEvent.Listening)
                _status.value = NetcatStatus(NetcatStatus.Phase.Waiting)
                while (true) {
                    ensureActive()
                    val socket = server.accept()
                    val here = visit.get()
                    val reason = when {
                        !admit(socket.inetAddress, socket.localAddress) -> NetcatEvent.NotLocal
                        // One that has finished only waits for an answer, and the next one is more important. One that
                        // was sent home is about to be gone.
                        here != null && !here.finished && !here.ended -> NetcatEvent.Busy
                        else -> null
                    }
                    if (reason != null) {
                        socket.closeQuietly()
                        if (turnedAway.isNew(reason, socket.inetAddress)) log.note(reason, socket.inetAddress.label())
                        continue
                    }
                    here?.end()
                    here?.job?.join()
                    receive(Visit(socket))
                }
            } finally {
                // Both, also when waiting failed: a visit in progress would otherwise keep this from ending.
                server.closeQuietly()
                visit.get()?.socket?.closeQuietly()
            }
        }
    }

    private fun CoroutineScope.receive(next: Visit) {
        val peer = next.socket.peer()
        next.job = launch(start = CoroutineStart.LAZY) {
            log.note(NetcatEvent.Joined, peer)
            try {
                converse(next.socket, onFinished = { next.finished = true })
            } catch (_: IOException) {
                // Broken by the other side or the network; or closed from here, which is no surprise.
                if (!next.ended && isActive) log.note(NetcatEvent.Lost, peer)
            } finally {
                next.finished = true
                next.socket.closeQuietly()
                log.note(NetcatEvent.Left, peer)
                _status.value = NetcatStatus(NetcatStatus.Phase.Waiting)
            }
        }
        visit.set(next)
        // From here on the next device is let in. Not part of the above, which does not run at all for one that is sent
        // home before it has begun.
        next.job.invokeOnCompletion {
            next.socket.closeQuietly()
            visit.compareAndSet(next, null)
        }
        next.job.start()
    }

    private suspend fun connectUdp(addresses: List<InetAddress>, port: Int) = withUdp(DatagramSocket()) { socket ->
        connectToFirst(socket, addresses, port)
        val peer = label(socket.inetAddress, port)
        link = Link(peer, send = { bytes -> sendPacket(socket, DatagramPacket(bytes, bytes.size), peer) })
        log.note(NetcatEvent.Connected, peer)
        _status.value = NetcatStatus(NetcatStatus.Phase.Open, peer)
        receivePackets(socket, onRefused = { log.note(NetcatEvent.NobodyThere, peer) }) { packet ->
            received(packet.data, packet.length, peer, stream = false)
        }
    }

    private fun connectToFirst(socket: DatagramSocket, addresses: List<InetAddress>, port: Int) {
        var first: IOException? = null
        for (address in addresses) {
            try {
                network.useNetworkOf(address, socket)
                // Nothing is sent. This picks the way out, and fails when the network has none to that address.
                socket.connect(InetSocketAddress(address, port))
                return
            } catch (error: IOException) {
                first = first ?: error
            }
        }
        throw first ?: IOException("No address")
    }

    /** Like [connectUdp], for an address many devices listen to. Each answers from an address of its own. */
    private suspend fun connectGroup(address: InetAddress, port: Int) = withUdp(DatagramSocket()) { socket ->
        network.useNetworkOf(address, socket)
        val peer = label(address, port)
        val target = InetSocketAddress(address, port)
        link = Link(peer, send = { bytes -> socket.send(DatagramPacket(bytes, bytes.size, target)) })
        log.note(NetcatEvent.Connected, peer)
        _status.value = NetcatStatus(NetcatStatus.Phase.Open, peer)
        receivePackets(socket) { packet ->
            received(packet.data, packet.length, label(packet.address, packet.port), stream = false)
        }
    }

    private suspend fun listenUdp(port: Int, admit: (InetAddress, InetAddress?) -> Boolean) =
        withUdp(DatagramSocket(null)) { socket ->
            val turnedAway = TurnedAway()
            val networks = RecentNetworks(network)
            socket.bind(InetSocketAddress(port))
            log.note(NetcatEvent.Listening)
            _status.value = NetcatStatus(NetcatStatus.Phase.Waiting)
            receivePackets(socket) { packet ->
                val from = packet.address
                if (admit(from, null)) {
                    val peer = label(from, packet.port)
                    meet(peer, from, packet.port, socket, networks)
                    received(packet.data, packet.length, peer, stream = false)
                } else if (turnedAway.isNew(NetcatEvent.NotLocal, from)) {
                    log.note(NetcatEvent.NotLocal, from.label())
                }
            }
        }

    /** Runs [block] with [socket], which a cancel closes at once. */
    private suspend fun withUdp(socket: DatagramSocket, block: CoroutineScope.(DatagramSocket) -> Unit) {
        closingOnCancel(onCancel = socket::close) {
            socket.use {
                try {
                    block(socket)
                } finally {
                    link = null
                }
            }
        }
    }

    /** Hands every packet to [onPacket], until the socket is closed. */
    private fun CoroutineScope.receivePackets(
        socket: DatagramSocket,
        onRefused: () -> Unit = {},
        onPacket: (DatagramPacket) -> Unit,
    ) {
        val packet = DatagramPacket(ByteArray(MAX_PACKET_BYTES), MAX_PACKET_BYTES)
        while (true) {
            ensureActive()
            packet.length = MAX_PACKET_BYTES
            try {
                socket.receive(packet)
            } catch (_: PortUnreachableException) {
                onRefused()
                continue
            }
            onPacket(packet)
        }
    }

    /**
     * Adds [peer] to those who can be answered. The first one is, until the user picks another.
     *
     * Only the thread that receives may call this. While it waits for a packet the socket is locked, so nobody else
     * could send answers through another network than the one in use. There is one socket for everybody, so with
     * devices on two such networks at once, all answers go through that of the last newcomer.
     */
    private fun meet(peer: String, from: InetAddress, port: Int, socket: DatagramSocket, networks: RecentNetworks) {
        if (synchronized(callers) { peer in callers }) return
        networks.get().useNetworkOf(from, socket)
        synchronized(callers) {
            // Someone sending from ever new ports must not push out the one being answered.
            if (callers.size >= MAX_CALLERS) callers.keys.firstOrNull { it != link?.peer }?.let(callers::remove)
            val caller = Link(
                peer = peer,
                send = { bytes -> sendPacket(socket, DatagramPacket(bytes, bytes.size, from, port), peer) },
            )
            callers[peer] = caller
            val answered = link ?: caller.also { link = it }
            _status.value = NetcatStatus(NetcatStatus.Phase.Open, answered.peer, callers.keys.toList())
        }
    }

    private fun sendPacket(socket: DatagramSocket, packet: DatagramPacket, peer: String) {
        try {
            socket.sendWhole(packet)
        } catch (_: PortUnreachableException) {
            // News about the packet before this one, which the system reports on the next call. Try again.
            log.note(NetcatEvent.NobodyThere, peer)
            socket.sendWhole(packet)
        }
    }

    /** The networks as they were a few seconds ago at most: there can be a new sender with every packet. */
    private class RecentNetworks(private val network: NetworkChoice) {
        private var known = network.asOfNow()
        private var readAt = System.nanoTime()

        fun get(): NetworkChoice {
            val now = System.nanoTime()
            if (now - readAt > NETWORKS_VALID_NANOS) {
                known = network.asOfNow()
                readAt = now
            }
            return known
        }
    }

    /** Remembers who was turned away and why, so someone who keeps trying does not fill the log. */
    private class TurnedAway {
        private val seen = mutableSetOf<Pair<NetcatEvent, InetAddress>>()

        fun isNew(reason: NetcatEvent, address: InetAddress): Boolean =
            seen.size < MAX_TURNED_AWAY && seen.add(reason to address)
    }

    companion object {
        /** The lowest port an app may listen on. Those below need root. */
        const val MIN_LISTEN_PORT = 1024
        private const val BUFFER_BYTES = 16 * 1024
        private const val MAX_PACKET_BYTES = 65_535
        private const val MAX_TURNED_AWAY = 50
        private const val MAX_CALLERS = 20
        private const val NETWORKS_VALID_NANOS = 5_000_000_000L

        private fun Socket.peer() = label(inetAddress, port)

        private fun label(address: InetAddress, port: Int): String =
            if (address is Inet6Address) "[${address.label()}]:$port" else "${address.label()}:$port"

        /** Sends [packet], also an empty one, which Java leaves out without a word when the socket is connected. */
        private fun DatagramSocket.sendWhole(packet: DatagramPacket) {
            if (packet.length > 0 || !isConnected) return send(packet)
            // Better to say that it was not sent than to claim it was.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("Needs Android 10")
            try {
                withDescriptor({ ParcelFileDescriptor.fromDatagramSocket(this) }) { socket ->
                    Os.sendto(socket, packet.data, 0, 0, 0, null, 0)
                }
            } catch (error: ErrnoException) {
                throw if (error.errno == OsConstants.ECONNREFUSED) PortUnreachableException() else IOException(error)
            }
        }

        /** The address without the name of the network interface, which means nothing to the user. */
        private fun InetAddress.label(): String = hostAddress.orEmpty().substringBefore('%')

        private fun ServerSocket.closeQuietly() {
            try {
                close()
            } catch (_: IOException) {
                // Already closed.
            }
        }
    }
}
