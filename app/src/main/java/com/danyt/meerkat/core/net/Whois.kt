package com.danyt.meerkat.core.net

import com.danyt.meerkat.core.text.isHiddenControl
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The facts picked out of a whois answer, for a summary above the raw text. */
enum class WhoisField {
    Domain, Registrar, Created, Updated, Expires, Status, NameServers, Dnssec,
    Range, NetName, Organisation, Country, Abuse,
}

/**
 * A whois answer.
 *
 * @property servers the whois servers asked, in order; the last one gave [raw].
 * @property raw the last server's answer as text, cleaned of control characters.
 * @property fields the facts found in the answers, each with its values (a domain can have several name servers).
 */
data class WhoisResult(
    val query: String,
    val servers: List<String>,
    val raw: String,
    val fields: Map<WhoisField, List<String>>,
)

/**
 * Looks up who registered a domain name or an IP address block, in the public whois databases (TCP port 43).
 *
 * The question goes to IANA first, which says which registry holds the answer; for domains whose registry
 * keeps only a summary (such as .com), the registrar's own server is asked as well. Each server sees the name or
 * address looked up and this device's IP address.
 */
class Whois {

    /** Looks up [input]: a domain, an IP address, or a link (its host is used). Throws [IOException] on failure. */
    suspend fun lookup(input: String): WhoisResult = withContext(Dispatchers.IO) {
        val query = whoisQuery(input) ?: throw IOException("Nothing to look up")
        val servers = mutableListOf<String>()
        val answers = mutableListOf<String>()
        var server = IANA
        while (servers.size < MAX_HOPS && server !in servers) {
            val answer = try {
                ask(server, query)
            } catch (error: IOException) {
                // A referral that does not answer: show what the earlier server said, if anything.
                if (answers.isEmpty()) throw error else break
            }
            servers += server
            answers += answer
            server = referral(answer)?.takeIf { it.isNotBlank() } ?: break
        }
        // IANA's own answer describes the whole top-level domain or address block, not what was asked, so it counts
        // only when it is the only answer. Later, more specific answers win over a registry's summary.
        val relevant = if (answers.size > 1) answers.drop(1) else answers
        val fields = relevant.map(::whoisFields).fold(emptyMap<WhoisField, List<String>>()) { merged, found ->
            merged + found
        }
        WhoisResult(query, servers, answers.last(), fields)
    }

    private fun ask(server: String, query: String): String = Socket().use { socket ->
        socket.connect(InetSocketAddress(server, PORT), TIMEOUT_MILLIS)
        socket.soTimeout = TIMEOUT_MILLIS
        socket.getOutputStream().apply {
            write("$query\r\n".toByteArray(Charsets.UTF_8))
            flush()
        }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        val input = socket.getInputStream()
        while (out.size() < MAX_ANSWER_BYTES) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        cleanWhoisText(out.toString(Charsets.UTF_8.name()))
    }

    private companion object {
        const val IANA = "whois.iana.org"
        const val PORT = 43
        const val MAX_HOPS = 3
        const val TIMEOUT_MILLIS = 10_000
        const val BUFFER_BYTES = 8 * 1024
        const val MAX_ANSWER_BYTES = 256 * 1024
    }
}

/**
 * What to send for [input]: the host of a link, an address as it is, or a domain in its ASCII form (so names in
 * other scripts work). Null when there is nothing usable.
 */
fun whoisQuery(input: String): String? = whoisQuery(input, ::asciiName)

/** The same with [ascii] to turn a name into its ASCII form; see [asciiName]. */
internal fun whoisQuery(input: String, ascii: (String) -> String): String? {
    val host = input.trim()
        .substringAfter("://")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfter('@')
        .trimEnd('.')
        .lowercase()
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    // An IPv4 address (perhaps with a port) or an IPv6 address goes as it is.
    if (':' in host && host.count { it == ':' } > 1) return host
    val withoutPort = host.substringBefore(':')
    return try {
        ascii(withoutPort).ifEmpty { null }
    } catch (_: UnknownHostException) {
        null
    }
}

/** The next whois server an answer points to: IANA's "refer:", or a registry's "Registrar WHOIS Server:". */
internal fun referral(answer: String): String? = answer.lineSequence()
    .map { it.trim() }
    .firstNotNullOfOrNull { line ->
        val key = line.substringBefore(':').trim().lowercase()
        if (key == "refer" || key == "whois" || key == "registrar whois server") {
            line.substringAfter(':').trim()
                .removePrefix("whois://")
                .substringBefore('/')
                .takeIf { it.isNotEmpty() && '.' in it && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
        } else {
            null
        }
    }

/** Picks the main facts out of a whois answer. Registries word their keys differently; the common ones are known. */
internal fun whoisFields(answer: String): Map<WhoisField, List<String>> {
    val found = linkedMapOf<WhoisField, MutableList<String>>()
    answer.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.startsWith('%') || line.startsWith('#') || ':' !in line) return@forEach
        val key = line.substringBefore(':').trim().lowercase()
        val value = line.substringAfter(':').trim()
        if (value.isEmpty()) return@forEach
        val field = FieldKeys.entries.firstOrNull { (_, keys) -> key in keys }?.key ?: return@forEach
        val values = found.getOrPut(field) { mutableListOf() }
        val shown = if (field == WhoisField.NameServers) value.lowercase().substringBefore(' ') else value
        if (shown !in values && values.size < MAX_VALUES) values += shown
    }
    return found
}

/** The keys that name each fact, as different registries and address registries write them. */
private val FieldKeys: Map<WhoisField, Set<String>> = mapOf(
    WhoisField.Domain to setOf("domain name", "domain"),
    WhoisField.Registrar to setOf("registrar", "sponsoring registrar", "registrar name"),
    WhoisField.Created to setOf(
        "creation date", "created", "registered", "registration time", "created on", "regdate",
    ),
    WhoisField.Updated to setOf("updated date", "updated", "last-modified", "changed", "last updated", "modified"),
    WhoisField.Expires to setOf(
        "registry expiry date", "registrar registration expiration date", "expiration date", "expires",
        "expire", "paid-till", "expiry date",
    ),
    WhoisField.Status to setOf("domain status", "status", "state"),
    WhoisField.NameServers to setOf("name server", "nserver", "nameserver", "name servers"),
    WhoisField.Dnssec to setOf("dnssec"),
    WhoisField.Range to setOf("netrange", "inetnum", "inet6num", "cidr", "route"),
    WhoisField.NetName to setOf("netname", "net-name"),
    WhoisField.Organisation to setOf("orgname", "org-name", "organization", "organisation", "owner", "descr"),
    WhoisField.Country to setOf("country"),
    WhoisField.Abuse to setOf("orgabuseemail", "abuse-mailbox", "abuse contact email", "registrar abuse contact email"),
)

/** Text from a whois server is shown, never trusted: no control characters or direction marks, but lines kept. */
private fun cleanWhoisText(text: String): String =
    text.replace("\r\n", "\n").filter { it == '\n' || it == '\t' || !it.isHiddenControl() }.trim()

private const val MAX_VALUES = 8
