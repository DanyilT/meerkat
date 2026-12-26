package com.danyt.meerkat.core.ssh

import com.danyt.meerkat.core.text.isHiddenControl
import java.security.MessageDigest
import kotlin.io.encoding.Base64

/** The usual SSH port. */
const val SSH_PORT = 22

/** Public keys and their fingerprints are written without the filling "=" signs. */
private val PlainBase64 = Base64.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)

/**
 * The type of a public key as it is sent over the network, such as "ssh-ed25519", or null when [publicKey] is not
 * one. Every key starts with this name.
 */
fun keyTypeOf(publicKey: ByteArray): String? = KeyReader(publicKey).text()?.takeIf { name ->
    name.isNotEmpty() && name.length <= MAX_TYPE_LENGTH && name.all { it in '!'..'~' }
}

/** What a public key is called in the app: "Ed25519", "RSA 4096", or "ECDSA 256". */
fun keyLabelOf(publicKey: ByteArray): String {
    val type = keyTypeOf(publicKey) ?: return "?"
    return when {
        type == "ssh-ed25519" -> "Ed25519"
        type == "ssh-ed448" -> "Ed448"
        type == "ssh-rsa" -> listOfNotNull("RSA", rsaBits(publicKey)?.toString()).joinToString(" ")
        type == "ssh-dss" -> "DSA"
        type.startsWith("ecdsa-sha2-nistp") -> "ECDSA ${type.removePrefix("ecdsa-sha2-nistp")}"
        else -> type
    }
}

/** The length of an RSA key: that of its second number, which has a leading zero byte to mark it as positive. */
private fun rsaBits(publicKey: ByteArray): Int? {
    val reader = KeyReader(publicKey)
    reader.bytes() // The type.
    reader.bytes() // The exponent.
    val modulus = reader.bytes()?.dropWhile { it == 0.toByte() }?.ifEmpty { null } ?: return null
    return modulus.size * 8 - modulus.first().toUByte().countLeadingZeroBits()
}

/** The fingerprint of a public key the way OpenSSH shows it: "SHA256:" and 43 characters. */
fun fingerprintOf(publicKey: ByteArray): String =
    "SHA256:" + PlainBase64.encode(MessageDigest.getInstance("SHA-256").digest(publicKey)).trimEnd('=')

/** The one line a server keeps for a key that may log in, as in the file authorized_keys. */
fun publicKeyLine(publicKey: ByteArray, comment: String): String {
    val note = comment.filterNot { it.isHiddenControl() }.trim()
    return listOfNotNull(keyTypeOf(publicKey), encodeKey(publicKey), note.ifEmpty { null }).joinToString(" ")
}

/**
 * A command for the server that lets the key with this public [line] log in. It begins a new line first, in case the
 * file does not end with one; empty lines do no harm there.
 */
internal fun authorizeCommand(line: String): String {
    val quoted = "'" + line.replace("'", "'\\''") + "'"
    return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && printf '\\n%s\\n' $quoted >> ~/.ssh/authorized_keys && " +
        "chmod 600 ~/.ssh/authorized_keys"
}

internal fun encodeKey(publicKey: ByteArray): String = Base64.encode(publicKey)

/** Reads what [encodeKey] wrote. Null when it is something else. */
internal fun decodeKey(text: String): ByteArray? = try {
    PlainBase64.decode(text).takeIf { keyTypeOf(it) != null }
} catch (_: IllegalArgumentException) {
    null
}

/** "user@host", with the port when it is not the usual one, and brackets where the port would be ambiguous. */
fun sshAddress(user: String, host: String, port: Int): String {
    val place = when {
        port == SSH_PORT -> host
        ':' in host -> "[$host]:$port"
        else -> "$host:$port"
    }
    return if (user.isEmpty()) place else "$user@$place"
}

/**
 * What the user typed as a host, taken apart: people paste "admin@192.168.1.1", "ssh://admin@host:2222", or a whole
 * command such as "ssh -p 2222 admin@host" into the host field. Parts that are not there are null.
 */
class TypedServer(val host: String, val user: String?, val port: Int?)

/** Takes [text] apart; see [TypedServer]. */
fun parseTypedServer(text: String): TypedServer {
    val words = text.trim().split(Regex("\\s+"))
    if (words.first() == "ssh" && words.size > 1) return parseCommand(words.drop(1))
    val rest = text.trim().removePrefix("ssh://").trimEnd('/')
    val user = rest.substringBeforeLast('@', "").substringBefore(':').ifEmpty { null }
    // A single colon at the end is one after which the port is still missing.
    val place = rest.substringAfterLast('@').let { if (it.count { char -> char == ':' } == 1) it.trimEnd(':') else it }
    val port = when {
        place.startsWith("[") -> place.substringAfter("]:", "")
        // More than one colon is an IPv6 address.
        place.count { it == ':' } == 1 -> place.substringAfter(':')
        else -> ""
    }
    val host = when {
        place.startsWith("[") -> place.removePrefix("[").substringBefore(']')
        port.isNotEmpty() -> place.substringBefore(':')
        else -> place
    }
    return TypedServer(host, user, port.toIntOrNull()?.takeIf { it in 1..65_535 })
}

/** Takes the arguments of an ssh command apart, as far as they say where to log in and as whom. */
private fun parseCommand(words: List<String>): TypedServer {
    var server: TypedServer? = null
    var user: String? = null
    var port: Int? = null
    var next = 0
    while (next < words.size) {
        val word = words[next++]
        if (word.length < 2 || word[0] != '-') {
            // The first one is the server, and what follows is a command for it. Options can still come in between.
            if (server != null) break
            server = parseTypedServer(word)
            continue
        }
        // Several can be written as one word, of which only the last has a value: "-vp 2222".
        val at = (1 until word.length).firstOrNull { word[it] in OptionsWithValue } ?: continue
        val value = word.drop(at + 1).ifEmpty { words.getOrNull(next++).orEmpty() }
        if (word[at] == 'p') port = value.toIntOrNull()?.takeIf { it in 1..65_535 }
        if (word[at] == 'l') user = value
    }
    return TypedServer(server?.host.orEmpty(), server?.user ?: user, server?.port ?: port)
}

/** The options of OpenSSH that are followed by a value. */
private const val OptionsWithValue = "BbcDEeFIiJLlmOoPpQRSWw"

/** Text a server sends to be read by the user, without anything that could move the cursor or hide a part of it. */
internal fun String.fromServer(maxLength: Int = MAX_SERVER_TEXT): String =
    replace("\r\n", "\n").filter { it == '\n' || !it.isHiddenControl() }.take(maxLength)

/** Reads the parts of a key: each is a length of four bytes and then that many bytes. */
private class KeyReader(private val bytes: ByteArray) {
    private var at = 0

    fun bytes(): ByteArray? {
        if (bytes.size - at < 4) return null
        val length = (0 until 4).fold(0) { all, index -> (all shl 8) or (bytes[at + index].toInt() and 0xFF) }
        if (length < 0 || length > bytes.size - at - 4) return null
        return bytes.copyOfRange(at + 4, at + 4 + length).also { at += 4 + length }
    }

    fun text(): String? = bytes()?.toString(Charsets.US_ASCII)
}

/** The longest name for a server or a key. */
const val MAX_SSH_NAME = 40

/** The largest file that can be a private key. */
const val MAX_KEY_BYTES = 64 * 1024
private const val MAX_TYPE_LENGTH = 64
private const val MAX_SERVER_TEXT = 4_096
