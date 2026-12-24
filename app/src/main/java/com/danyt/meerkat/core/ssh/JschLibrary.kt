package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.net.closeQuietly
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.Identity
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchAlgoNegoFailException
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.JSchHostKeyException
import com.jcraft.jsch.JSchSessionDisconnectException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Logger
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch

/**
 * [SshLibrary] with JSch, in its maintained form (com.github.mwiede:jsch).
 *
 * JSch creates many of its classes by name. The rules for R8 that go with it are in proguard-rules.pro: without them
 * a release build silently does without the newer kinds of encryption, or fails.
 */
class JschLibrary : SshLibrary {
    init {
        NistCurves.supplyIfMissing()
    }

    override fun openShell(socket: Socket, request: ShellRequest, asks: ShellAsks, output: ShellOutput): SshShell {
        val jsch = JSch()
        val log = SessionLog()
        jsch.setInstanceLogger(log)
        val server = ServerKeyCheck(request, asks)
        jsch.hostKeyRepository = server
        val session = jsch.getSession(request.user, request.host, request.port)
        session.setSocketFactory(Connected(socket))
        session.setDaemonThread(true)
        session.userInfo = Asker(asks)
        session.serverAliveInterval = KEEP_ALIVE_MILLIS
        session.serverAliveCountMax = KEEP_ALIVE_TRIES
        session.choose(request.allowOutdated)
        var open = false
        try {
            if (request.publicKey != null) jsch.addIdentity(LazyKey(jsch, request.publicKey, asks), null)
            session.connect(LOGIN_TIMEOUT_MILLIS)
            return session.openShell(request, output, log, server.key).also { open = true }
        } catch (error: JSchException) {
            throw log.explain(error)
        } finally {
            jsch.removeAllIdentity()
            if (!open) {
                session.disconnect()
                socket.closeQuietly()
            }
        }
    }

    private fun Session.openShell(
        request: ShellRequest,
        output: ShellOutput,
        log: SessionLog,
        serverKey: ByteArray,
    ): SshShell {
        val details = log.details(serverVersion, serverKey)
        try {
            val channel = openChannel("shell") as ChannelShell
            channel.setPtyType(request.terminalName, request.columns, request.rows, 0, 0)
            // Little enough that Ctrl+C is not followed by seconds of text that was already on its way.
            channel.localWindowSizeMax = WINDOW_BYTES
            val ended = CountDownLatch(1)
            channel.setOutputStream(Printer(output, ended))
            val input = channel.outputStream
            channel.connect(LOGIN_TIMEOUT_MILLIS)
            return Shell(this, channel, input, ended, log, details)
        } catch (error: JSchException) {
            throw log.lost?.let { log.explain(error) } ?: SshException(SshProblem.NoShell, cause = error)
        }
    }

    /** Which kinds of encryption will do, best first. */
    private fun Session.choose(allowOutdated: Boolean) {
        fun set(names: List<String>, good: String, outdated: String) {
            for (name in names) setConfig(name, if (allowOutdated) "$good,$outdated" else good)
        }
        set(listOf("kex"), KEY_EXCHANGES, OLD_KEY_EXCHANGES)
        // Without certificates: the app has no list of authorities, and goes by the server's key itself.
        set(listOf("server_host_key"), SIGNATURES, OLD_SIGNATURES)
        set(listOf("PubkeyAcceptedAlgorithms"), SIGNATURES, OLD_SIGNATURES)
        set(listOf("cipher.s2c", "cipher.c2s"), CIPHERS, OLD_CIPHERS)
        set(listOf("mac.s2c", "mac.c2s"), MACS, OLD_MACS)
        setConfig("StrictHostKeyChecking", "yes")
        setConfig("PreferredAuthentications", "publickey,keyboard-interactive,password")
    }

    override fun createKey(kind: SshKeyKind): SshKeyPair {
        val pair = when (kind) {
            SshKeyKind.Ed25519 -> KeyPair.genKeyPair(JSch(), KeyPair.ED25519)
            SshKeyKind.Rsa -> KeyPair.genKeyPair(JSch(), KeyPair.RSA, RSA_BITS)
        }
        return pair.use()
    }

    override fun readKey(file: ByteArray, passphrase: ByteArray?): SshKeyPair {
        val text = file.toString(Charsets.ISO_8859_1).trimStart()
        if (PublicKeyStarts.any(text::startsWith)) throw SshKeyException(SshKeyException.Problem.PublicKey)
        if (file.size > MAX_KEY_FILE_BYTES || asksForTooMuchMemory(text)) {
            throw SshKeyException(SshKeyException.Problem.NotAKey)
        }
        try {
            val pair = KeyPair.load(JSch(), file, null)
            if (pair.isEncrypted) {
                val problem = when {
                    passphrase == null -> SshKeyException.Problem.NeedsPassphrase
                    !pair.decrypt(passphrase) -> SshKeyException.Problem.WrongPassphrase
                    else -> null
                }
                if (problem != null) {
                    pair.dispose()
                    throw SshKeyException(problem)
                }
            }
            if (pair.keyType == KeyPair.DSA) throw SshKeyException(SshKeyException.Problem.Outdated)
            return pair.use()
        } catch (error: JSchException) {
            throw SshKeyException(SshKeyException.Problem.NotAKey, error)
        } catch (error: RuntimeException) {
            // JSch reads broken files without checking every length first.
            throw SshKeyException(SshKeyException.Problem.NotAKey, error)
        }
    }

    /** What this key pair consists of. It is wiped, and must not be used afterwards. */
    private fun KeyPair.use(): SshKeyPair = try {
        val out = ByteArrayOutputStream()
        writeOpenSSHv1PrivateKey(out, null)
        val public = publicKeyBlob
        if (public == null || out.size() == 0) throw SshKeyException(SshKeyException.Problem.NotAKey)
        SshKeyPair(public, out.toByteArray())
    } finally {
        dispose()
    }

    /** A PuTTY file says itself how much memory its passphrase takes to check. Usual are 8 MB. */
    private fun asksForTooMuchMemory(file: String): Boolean {
        val asked = Regex("(?m)^Argon2-Memory: *(\\d+)").find(file)?.groupValues?.get(1) ?: return false
        return (asked.toLongOrNull() ?: Long.MAX_VALUE) > MAX_ARGON2_KILOBYTES
    }

    private companion object {
        const val LOGIN_TIMEOUT_MILLIS = 30_000

        // Often enough for routers on the way to remember the connection, and seldom enough for the battery.
        const val KEEP_ALIVE_MILLIS = 60_000
        const val KEEP_ALIVE_TRIES = 2
        const val WINDOW_BYTES = 256 * 1024
        const val RSA_BITS = 3_072
        const val MAX_KEY_FILE_BYTES = 64 * 1024
        const val MAX_ARGON2_KILOBYTES = 256L * 1024

        const val KEY_EXCHANGES = "mlkem768x25519-sha256,sntrup761x25519-sha512,sntrup761x25519-sha512@openssh.com," +
            "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,ecdh-sha2-nistp384," +
            "ecdh-sha2-nistp521,diffie-hellman-group-exchange-sha256,diffie-hellman-group16-sha512," +
            "diffie-hellman-group18-sha512,diffie-hellman-group14-sha256"
        const val SIGNATURES = "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521," +
            "rsa-sha2-512,rsa-sha2-256"
        const val CIPHERS = "aes128-gcm@openssh.com,aes256-gcm@openssh.com,chacha20-poly1305@openssh.com," +
            "aes128-ctr,aes192-ctr,aes256-ctr"
        const val MACS = "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512"

        // For routers and switches of the 2000s, which offer nothing else.
        const val OLD_KEY_EXCHANGES = "diffie-hellman-group-exchange-sha1,diffie-hellman-group14-sha1," +
            "diffie-hellman-group1-sha1"
        const val OLD_SIGNATURES = "ssh-rsa,ssh-dss"
        const val OLD_CIPHERS = "aes128-cbc,aes192-cbc,aes256-cbc,3des-cbc"
        const val OLD_MACS = "hmac-sha1-etm@openssh.com,hmac-sha1,hmac-md5"

        val PublicKeyStarts = listOf("ssh-", "ecdsa-", "sk-", "---- BEGIN SSH2 PUBLIC", "-----BEGIN PUBLIC KEY")
    }
}

/** The connection is already there when JSch asks for it: only this app knows which network it has to go through. */
private class Connected(private val socket: Socket) : SocketFactory {
    override fun createSocket(host: String, port: Int) = socket
    override fun getInputStream(socket: Socket) = socket.getInputStream()
    override fun getOutputStream(socket: Socket) = socket.getOutputStream()
}

/** Leaves the question whether it is the right server to [asks]. */
private class ServerKeyCheck(private val request: ShellRequest, private val asks: ShellAsks) : HostKeyRepository {
    /** The key the server has shown. */
    var key = ByteArray(0)
        private set

    override fun check(host: String, key: ByteArray): Int {
        this.key = key
        return if (asks.trusts(key)) HostKeyRepository.OK else HostKeyRepository.NOT_INCLUDED
    }

    /** JSch asks the server for a key of the same type as these, so that it does not show another one of its keys. */
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = try {
        listOfNotNull(request.knownServerKey).map { HostKey(request.host, it) }.toTypedArray()
    } catch (_: JSchException) {
        emptyArray()
    }

    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getKnownHostsRepositoryID() = "Meerkat"
    override fun add(hostkey: HostKey, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
}

/** A key whose private half is only fetched for the moment it signs, which is after the server took the public one. */
private class LazyKey(
    private val jsch: JSch,
    private val publicKey: ByteArray,
    private val asks: ShellAsks,
) : Identity {
    override fun getSignature(data: ByteArray, alg: String): ByteArray? {
        val file = asks.privateKey()
        val pair = try {
            KeyPair.load(jsch, file, null)
        } finally {
            file.fill(0)
        }
        return try {
            pair.getSignature(data, alg)
        } finally {
            pair.dispose()
        }
    }

    override fun getSignature(data: ByteArray) = getSignature(data, algName)
    override fun getPublicKeyBlob() = publicKey
    override fun getAlgName() = keyTypeOf(publicKey).orEmpty()
    override fun getName() = "key"
    override fun setPassphrase(passphrase: ByteArray?) = true
    override fun isEncrypted() = false
    override fun clear() = Unit
}

/** Hands on what JSch wants to know from the user. */
private class Asker(private val asks: ShellAsks) : UserInfo, UIKeyboardInteractive {
    private var password: String? = null

    override fun promptPassword(message: String?): Boolean {
        password = asks.password()
        return true
    }

    override fun getPassword(): String? = password.also { password = null }

    override fun promptKeyboardInteractive(
        destination: String?,
        name: String?,
        instruction: String?,
        prompt: Array<String>,
        echo: BooleanArray,
    ): Array<String> {
        val title = name.orEmpty().fromServer(MAX_TITLE).trim()
        val text = instruction.orEmpty().fromServer().trim()
        if (prompt.isEmpty()) {
            // Only something to read.
            asks.banner(listOf(title, text).filter { it.isNotEmpty() }.joinToString("\n"))
            return emptyArray()
        }
        // Most servers ask for the password this way.
        if (prompt.size == 1 && !echo[0] && isPasswordPrompt(prompt[0])) return arrayOf(asks.password())
        val questions = prompt.mapIndexed { index, question ->
            ShellQuestion(question.fromServer(MAX_TITLE).trim(), visible = echo[index])
        }
        return asks.answers(title, text, questions).toTypedArray()
    }

    override fun showMessage(message: String?) = asks.banner(message.orEmpty().fromServer())
    override fun getPassphrase(): String? = null
    override fun promptPassphrase(message: String?) = false
    override fun promptYesNo(message: String?) = false

    private companion object {
        const val MAX_TITLE = 200
    }
}

/** Whether a server that asks [text] wants the user's password, as in "Password:" or "(root@nas) Password: ". */
internal fun isPasswordPrompt(text: String): Boolean = PasswordPrompt.matches(text.trim())

private val PasswordPrompt =
    Regex("""(\([^()]*\)\s*)?(\S+'s\s+)?password(\s+for\s+\S+)?\s*:?""", RegexOption.IGNORE_CASE)

/** Passes on what the shell prints. JSch closes it when there is no more to come. */
private class Printer(private val output: ShellOutput, private val ended: CountDownLatch) : OutputStream() {
    private val single = ByteArray(1)

    override fun write(byte: Int) {
        single[0] = byte.toByte()
        output.receive(single, 0, 1)
    }

    override fun write(bytes: ByteArray, from: Int, length: Int) = output.receive(bytes, from, length)

    override fun close() = ended.countDown()
}

private class Shell(
    private val session: Session,
    private val channel: ChannelShell,
    private val input: OutputStream,
    private val ended: CountDownLatch,
    private val log: SessionLog,
    override val details: SshDetails,
) : SshShell {
    override fun send(bytes: ByteArray) {
        input.write(bytes)
        input.flush()
    }

    override fun resize(columns: Int, rows: Int) = channel.setPtySize(columns, rows, 0, 0)

    override fun awaitEnd(): ShellEnd {
        ended.await()
        // The server says how the shell went right before or after the end of its text.
        val until = System.nanoTime() + WAIT_FOR_STATUS_NANOS
        while (!channel.isClosed && session.isConnected && System.nanoTime() < until) Thread.sleep(10)
        val status = channel.exitStatus.takeIf { it != NO_STATUS }
        val signal = channel.exitSignal?.fromServer(MAX_SIGNAL)?.ifEmpty { null }
        val lost = log.lost
        return when {
            status != null || signal != null || lost == null -> ShellEnd.Exited(status, signal)
            lost is JSchSessionDisconnectException -> ShellEnd.Closed(lost.reason())
            lost.isEndOfStream() -> ShellEnd.Closed(null)
            else -> ShellEnd.Broken
        }
    }

    override fun close() = session.disconnect()

    private companion object {
        const val NO_STATUS = -1
        const val MAX_SIGNAL = 32
        const val WAIT_FOR_STATUS_NANOS = 2_000_000_000L
    }
}

/**
 * Keeps what JSch only tells its log: which encryption is in use, and why a connection ended. The lines are those of
 * the version in libs.versions.toml; JschLibraryTest notices when they change.
 */
private class SessionLog : Logger {
    private var keyExchange = ""
    private var cipher = ""
    private var mac: String? = null
    private var isSsh = false

    /** Why the connection ended after the login, when it was not by the shell's end. */
    @Volatile
    var lost: Throwable? = null
        private set
    private var loginError: Throwable? = null

    override fun isEnabled(level: Int) = level >= Logger.INFO

    override fun log(level: Int, message: String) {
        when {
            message.startsWith(VERSION) -> isSsh = true
            message.startsWith(EXCHANGE) -> keyExchange = message.removePrefix(EXCHANGE)
            else -> CipherLine.matchEntire(message)?.let { line ->
                cipher = line.groupValues[1]
                mac = line.groupValues[2].takeIf { it != "<implicit>" }
            }
        }
    }

    override fun log(level: Int, message: String, cause: Throwable?) {
        when {
            message.startsWith("Caught an exception, leaving main loop") -> lost = cause
            message.startsWith("an exception during authentication") -> loginError = cause
            else -> log(level, message)
        }
    }

    fun details(server: String, serverKey: ByteArray) =
        SshDetails(server.fromServer(MAX_VERSION).trim(), keyExchange, cipher, mac, serverKey)

    /** What [error] means for the user. */
    fun explain(error: JSchException): IOException {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(MAX_CAUSES).toList()
        val goodbye = causes.filterIsInstance<JSchSessionDisconnectException>().firstOrNull()
        return when {
            error is JSchAlgoNegoFailException ->
                SshException(SshProblem.NoCommonEncryption, error.serverProposal.fromServer(), error)
            error is JSchHostKeyException -> SshException(SshProblem.NotTrusted, cause = error)
            goodbye != null -> SshException(SshProblem.ClosedEarly, goodbye.reason(), error)
            !isSsh -> SshException(SshProblem.NotSsh, cause = error)
            causes.any { it is SocketTimeoutException } -> SocketTimeoutException().apply { initCause(error) }
            loginError?.isEndOfStream() == true || causes.any { it.isEndOfStream() } ->
                SshException(SshProblem.ClosedEarly, cause = error)
            error.message.orEmpty().startsWith("Auth ") -> SshException(SshProblem.LoginRefused, cause = error)
            else -> IOException(error)
        }
    }

    private companion object {
        const val VERSION = "Remote version string: "
        const val EXCHANGE = "kex: algorithm: "
        const val MAX_VERSION = 255
        const val MAX_CAUSES = 10
        val CipherLine = Regex("""kex: server->client cipher: (\S+) MAC: (\S+) compression: .*""")
    }
}

/** Whether the other side closed the connection. JSch has no exception of its own for that. */
private fun Throwable.isEndOfStream() =
    message.orEmpty().let { it.contains("End of IO Stream") || it.contains("connection is closed by foreign host") }

/** What the server said when it ended the connection. */
private fun JSchSessionDisconnectException.reason(): String? =
    description?.fromServer(MAX_REASON)?.trim()?.ifEmpty { null }

private const val MAX_REASON = 300
