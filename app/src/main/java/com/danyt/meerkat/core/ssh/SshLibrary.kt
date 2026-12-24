package com.danyt.meerkat.core.ssh

import java.io.IOException
import java.net.Socket

/**
 * What the app needs from an SSH library. There is one implementation, [JschLibrary]; everything else goes by this
 * interface, so that the library can be changed.
 */
interface SshLibrary {
    /**
     * Logs in over the connected [socket] and opens a shell. Blocking, also while the user is asked something. Throws
     * an [SshException] or an [IOException] when that does not work, and passes on what [asks] throws. After a
     * failure the socket is closed.
     *
     * @param output gets what the shell prints, on a thread of the library, from before this returns until the end.
     */
    fun openShell(socket: Socket, request: ShellRequest, asks: ShellAsks, output: ShellOutput): SshShell

    /** Makes a new key pair. Takes a while for RSA. */
    fun createKey(kind: SshKeyKind): SshKeyPair

    /**
     * Reads a private key from a file in any of the usual formats: OpenSSH, PEM, or PuTTY. Throws an [SshKeyException]
     * when it cannot, for example because the file is locked with a passphrase and [passphrase] is null or wrong.
     */
    fun readKey(file: ByteArray, passphrase: ByteArray? = null): SshKeyPair
}

/** The kinds of key the app makes. RSA is for old servers that do not know the other. */
enum class SshKeyKind { Ed25519, Rsa }

/** A key pair. [privateKey] is a file in the format of OpenSSH, not locked. Wipe it after use. */
class SshKeyPair(val publicKey: ByteArray, val privateKey: ByteArray)

/** Why a private key could not be read. */
class SshKeyException(val problem: Problem, cause: Throwable? = null) : Exception(problem.name, cause) {
    enum class Problem {
        /** It is locked with a passphrase. */
        NeedsPassphrase,

        /** The passphrase does not open it. Or it does, and shows a kind of key the library cannot read. */
        WrongPassphrase,

        /** The other half of a key: it has nothing to log in with. */
        PublicKey,

        /** A type that is no longer safe, and that servers refuse. */
        Outdated,
        NotAKey,
    }
}

/**
 * Where to log in, and with what.
 *
 * @property publicKey the public half of the key to log in with, or null for a password.
 * @property knownServerKey the server's key from last time. The server is asked for one of the same type.
 * @property allowOutdated whether old encryption will do.
 */
class ShellRequest(
    val host: String,
    val port: Int,
    val user: String,
    val columns: Int,
    val rows: Int,
    val terminalName: String,
    val publicKey: ByteArray? = null,
    val knownServerKey: ByteArray? = null,
    val allowOutdated: Boolean = false,
)

/**
 * What comes up while logging in. Every call is made on the thread that logs in, which waits for the answer. To give
 * up, an implementation throws a RuntimeException.
 */
interface ShellAsks {
    /** Whether [key] is the server's own. Asked before anything that matters is sent. */
    fun trusts(key: ByteArray): Boolean

    /** The private half of the key, once the server has said that the public half may log in. It is wiped after use. */
    fun privateKey(): ByteArray

    /** The password. Asked again when the server did not take it. */
    fun password(): String

    /** Answers to questions of the server's own, such as a code from an app, in their order. */
    fun answers(title: String, text: String, questions: List<ShellQuestion>): List<String>

    /** Text the server shows before the login. */
    fun banner(text: String)
}

/** A question of the server. [visible] is false for what nobody should be able to read while it is typed. */
class ShellQuestion(val text: String, val visible: Boolean)

/** Takes what a shell prints. */
fun interface ShellOutput {
    /** Called with [length] bytes from [from] on. The array is used again afterwards. */
    fun receive(bytes: ByteArray, from: Int, length: Int)
}

/** An open shell. Its calls are blocking, and may be made from any thread. */
interface SshShell {
    val details: SshDetails

    /** Sends what was typed. Waits while the server is not ready for it. */
    fun send(bytes: ByteArray)

    /** Tells the server the size of the terminal. */
    fun resize(columns: Int, rows: Int)

    /** Waits until the shell is over, and says how it went. */
    fun awaitEnd(): ShellEnd

    fun close()
}

/**
 * How a connection is protected, for those who want to know.
 *
 * @property server what the server calls itself, such as "SSH-2.0-OpenSSH_10.2".
 * @property keyExchange how the two sides agreed on a secret.
 * @property mac how changes on the way are noticed, or null when the cipher does that by itself.
 * @property serverKey the server's public key.
 */
class SshDetails(
    val server: String,
    val keyExchange: String,
    val cipher: String,
    val mac: String?,
    val serverKey: ByteArray,
)

/** How a shell ended. */
sealed interface ShellEnd {
    /** The shell itself ended, with [status], or by a [signal] such as "TERM". */
    data class Exited(val status: Int?, val signal: String?) : ShellEnd

    /** The server ended the connection, and may have said why. */
    data class Closed(val reason: String?) : ShellEnd

    /** The connection broke. */
    data object Broken : ShellEnd
}

/** Why no shell could be opened. [text] is what the server said about it. */
class SshException(val problem: SshProblem, val text: String? = null, cause: Throwable? = null) :
    IOException(problem.name, cause)

/** Why there is no open shell. */
enum class SshProblem {
    // Without a connection.
    UnknownHost,
    Refused,
    Timeout,
    NoRoute,

    /** Android's permission for devices on the local network is missing. */
    NoLocalAccess,

    // With one.
    /** Something else answers on that port. */
    NotSsh,

    /** The two sides know no common encryption. Old devices are like that. */
    NoCommonEncryption,

    /** The user did not confirm that it is the right server. */
    NotTrusted,

    /** The server refused every way to log in. */
    LoginRefused,

    /** The server ended the connection before the login was over. */
    ClosedEarly,

    /** Logged in, but no shell: some accounts are only for file transfer. */
    NoShell,

    /** Android has destroyed the key that protected saved passwords and private keys. */
    SecretLost,
    Failed,
}
