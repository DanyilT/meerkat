package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.DnsAnswer
import com.danyt.meerkat.core.net.DnsLookup
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsServers
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.NoRouteException
import com.danyt.meerkat.core.net.PingFailure
import com.danyt.meerkat.core.net.PingMode
import com.danyt.meerkat.core.net.PingReply
import com.danyt.meerkat.core.net.PingTally
import com.danyt.meerkat.core.net.Pinger
import com.danyt.meerkat.core.net.TraceHop
import com.danyt.meerkat.core.net.Tracer
import com.danyt.meerkat.core.net.Whois
import com.danyt.meerkat.core.net.addressOf
import com.danyt.meerkat.core.net.nameOf
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.whoisQuery
import com.danyt.meerkat.core.net.withPublic
import com.danyt.meerkat.core.results.dnsReport
import com.danyt.meerkat.core.results.pingReport
import com.danyt.meerkat.core.results.traceReport
import com.danyt.meerkat.core.results.whoisReport
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.text.dnsCodeName
import com.danyt.meerkat.core.text.label
import com.danyt.meerkat.core.text.millis
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** "ping": checks that a host answers, and how fast. Goes on until it is stopped, as it does everywhere else. */
class PingCommand(private val pinger: Pinger, private val network: LocalNetwork) : ShellCommand(
    name = "ping",
    group = CommandGroup.Network,
    summary = R.string.shell_ping,
    usage = listOf("ping host"),
    about = R.string.shell_ping_about,
    options = listOf(Count, Interval, Wait, TcpPort),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val host = arguments.single(R.string.shell_no_host)
        val count = arguments.number(Count, 1..MAX_COUNT)
        val interval = arguments.seconds(Interval, 0.2..3_600.0) ?: Pinger.DEFAULT_INTERVAL_MILLIS
        val wait = arguments.seconds(Wait, 0.1..60.0)?.toInt() ?: Pinger.DEFAULT_TIMEOUT_MILLIS
        val port = arguments.number(TcpPort, 1..MAX_PORT)
        val address = call.lookUp(network, host)
        val shown = address.hostAddress.orEmpty()
        call.say(
            if (port == null) {
                call.text(R.string.shell_ping_start, host, shown)
            } else {
                call.text(R.string.shell_ping_start_tcp, host, shown, port)
            },
        )
        var tally = PingTally()
        var problem: Throwable? = null
        val mode = if (port == null) PingMode.Icmp else PingMode.Tcp
        val startedAt = System.currentTimeMillis()
        // The latest ones, for a report.
        val replies = ArrayDeque<PingReply>()
        val conclude: suspend () -> Unit = {
            if (tally.sent > 0) {
                call.conclude(tally)
                call.found(call.resources.pingReport(host, shown, port, startedAt, tally.stats, replies.toList()))
            }
        }
        call.concluding(conclude) {
            pinger.ping(address, mode, port ?: Pinger.DEFAULT_TCP_PORT, count, interval, wait)
                .stoppable()
                .catch { problem = it }
                .collect { reply ->
                    tally += reply
                    replies += reply
                    if (replies.size > MAX_REPLIES) replies.removeFirst()
                    call.line("${reply.sequence.toString().padStart(SEQUENCE_WIDTH)}  ${call.describe(reply)}")
                }
        }
        when (problem) {
            null -> Unit
            is NoRouteException -> throw ShellException(R.string.tool_ping_no_route)
            else -> throw ShellException(if (port == null) R.string.shell_ping_blocked else R.string.tool_failed)
        }
        return if (tally.received > 0) ShellStatus.OK else ShellStatus.FAILED
    }

    private fun ShellCall.describe(reply: PingReply): String {
        val millis = reply.millis
        return when {
            millis != null && reply.refused -> text(R.string.tool_ping_refused, resources.millis(millis))
            millis != null -> resources.millis(millis)
            reply.failure == PingFailure.Unreachable -> bad(text(R.string.tool_ping_unreachable))
            else -> bad(text(R.string.tool_ping_timeout))
        }
    }

    private suspend fun ShellCall.conclude(tally: PingTally) {
        val stats = tally.stats
        line()
        say(text(R.string.shell_ping_counts, stats.sent, stats.received, "%.0f".format(stats.lossPercent)))
        val (fastest, average, slowest) = listOf(stats.min, stats.average, stats.max)
        if (fastest == null || average == null || slowest == null) return
        val times = listOf(fastest, average, slowest, stats.jitter ?: 0.0).map(resources::millis)
        say(text(R.string.shell_ping_times, times[0], times[1], times[2], times[3]))
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.hosts

    private companion object {
        val Count = ShellOption("-c", value = "count", about = R.string.shell_ping_count)
        val Interval = ShellOption("-i", value = "seconds", about = R.string.shell_ping_interval)
        val Wait = ShellOption("-W", value = "seconds", about = R.string.shell_ping_wait)
        val TcpPort = ShellOption("--tcp", value = "port", about = R.string.shell_ping_tcp)
        const val MAX_COUNT = 1_000_000

        /** As many as the Ping tool keeps. */
        const val MAX_REPLIES = 1_000
        const val SEQUENCE_WIDTH = 3
    }
}

/** "traceroute": the routers on the way to a host. */
class TracerouteCommand(private val tracer: Tracer, private val network: LocalNetwork) : ShellCommand(
    name = "traceroute",
    group = CommandGroup.Network,
    summary = R.string.shell_trace,
    usage = listOf("traceroute host"),
    options = listOf(MaxHops, Probes, Wait, NoNames),
    aliases = listOf("tracepath", "tracert"),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val host = arguments.single(R.string.shell_no_host)
        val hops = arguments.number(MaxHops, 1..MAX_HOPS) ?: Tracer.DEFAULT_MAX_HOPS
        val probes = arguments.number(Probes, 1..MAX_PROBES) ?: Tracer.DEFAULT_PROBES
        val wait = arguments.seconds(Wait, 0.1..30.0)?.toInt() ?: Tracer.DEFAULT_TIMEOUT_MILLIS
        val address = call.lookUp(network, host)
        call.say(call.text(R.string.shell_trace_start, host, address.hostAddress.orEmpty(), hops))
        val trace = Trace()
        val conclude: suspend () -> Unit = {
            if (trace.hops.isNotEmpty()) call.found(trace.report(call, host, address.hostAddress))
        }
        call.concluding(conclude) {
            coroutineScope {
                // The names are looked up while the trace goes on, and each hop is printed with its own.
                val found = Channel<Pair<TraceHop, Deferred<String?>?>>(Channel.UNLIMITED)
                launch {
                    tracer.trace(address, hops, probes, wait).stoppable().collect { hop ->
                        val name = hop.address?.takeUnless { arguments.has(NoNames) }?.let { router ->
                            async { withTimeoutOrNull(NAME_MILLIS) { nameOf(router) } }
                        }
                        found.send(hop to name)
                    }
                    found.close()
                }
                for ((hop, lookup) in found) {
                    val name = lookup?.await()
                    call.print(hop, name)
                    trace.add(hop, name)
                }
            }
            trace.isFinished = true
        }
        val last = trace.hops.lastOrNull()
        call.line()
        return when {
            last?.reached == true -> {
                val steps = call.resources.getQuantityString(R.plurals.tool_traceroute_reached, last.ttl, last.ttl)
                call.say(steps, call::good)
                ShellStatus.OK
            }
            last?.unreachable == true -> {
                call.say(call.text(R.string.tool_traceroute_unreachable), call::bad)
                ShellStatus.FAILED
            }
            else -> {
                val tried = last?.ttl ?: 0
                call.say(call.resources.getQuantityString(R.plurals.tool_traceroute_gave_up, tried, tried))
                ShellStatus.FAILED
            }
        }
    }

    /** What a trace has found so far. */
    private class Trace {
        private val startedAt = System.currentTimeMillis()
        private val names = mutableMapOf<String, String>()
        val hops = mutableListOf<TraceHop>()

        /** Whether it went to its end, and was not stopped. */
        var isFinished = false

        fun add(hop: TraceHop, name: String?) {
            hops += hop
            val router = hop.address?.hostAddress
            if (router != null && name != null) names[router] = name
        }

        fun report(call: ShellCall, host: String, address: String?) =
            call.resources.traceReport(host, address, startedAt, hops.toList(), isFinished, names.toMap())
    }

    /** One hop: who answered, and on the next line how fast, or all in one line where there is room. */
    private suspend fun ShellCall.print(hop: TraceHop, name: String?) {
        val number = hop.ttl.toString().padStart(2)
        val address = hop.address?.hostAddress
        if (address == null) {
            line("$number  ${dim(text(R.string.tool_traceroute_silent))}")
            return
        }
        val times = hop.millis.joinToString("  ") { it?.let(resources::millis) ?: "*" }
        val router = if (name != null) "$address  $name" else address
        // Another command, or a file, gets each hop in one piece.
        if (!output.isTerminal || NUMBER_WIDTH + router.length + 2 + times.length <= columns) {
            line("$number  $router  ${dim(times)}")
        } else {
            line("$number  $router")
            line(" ".repeat(NUMBER_WIDTH) + dim(times))
        }
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.hosts

    private companion object {
        val MaxHops = ShellOption("-m", value = "hops", about = R.string.shell_trace_hops)
        val Probes = ShellOption("-q", value = "count", about = R.string.shell_trace_probes)
        val Wait = ShellOption("-w", value = "seconds", about = R.string.shell_ping_wait)
        val NoNames = ShellOption("-n", about = R.string.shell_no_names)
        const val MAX_HOPS = 64
        const val MAX_PROBES = 10
        const val NAME_MILLIS = 3_000L
        const val NUMBER_WIDTH = 4
    }
}

/** "dig", also as "host" and "nslookup": asks a DNS server. */
class DigCommand(
    private val lookup: DnsLookup,
    private val network: LocalNetwork,
    private val servers: DnsServers,
) : ShellCommand(
    name = "dig",
    group = CommandGroup.Network,
    summary = R.string.shell_dig,
    usage = listOf("dig name", "dig name mx", "dig @1.1.1.1 name", "dig address"),
    about = R.string.shell_dig_about,
    options = listOf(Type, Reverse, Short),
    aliases = listOf("host", "nslookup"),
) {
    private class Question(val name: String, val type: DnsType, val server: String?)

    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val question = read(call, arguments.rest, arguments.value(Type))
        val server = if (question.server != null) {
            parseNumericAddress(servers.saved.value.withPublic().addressOf(question.server))
                ?: throw ShellException(R.string.tool_dns_bad_server)
        } else {
            network.dnsServers().firstOrNull() ?: throw ShellException(R.string.shell_dig_no_server)
        }
        if (!call.desk.reachesLocalNetwork && withContext(Dispatchers.IO) { network.isLocal(server) }) {
            call.needLocalNetwork()
        }
        val answer = try {
            stoppable { lookup.lookup(question.name, question.type, server) }
        } catch (_: UnknownHostException) {
            throw ShellException(R.string.tool_dns_bad_name)
        } catch (_: IOException) {
            throw ShellException(R.string.tool_dns_no_answer)
        }
        call.found(call.resources.dnsReport(question.name, question.type, answer, System.currentTimeMillis()))
        if (arguments.has(Short) || "+short" in arguments.rest) {
            answer.answers.forEach { call.line(it.value) }
        } else {
            call.print(answer)
        }
        return if (answer.answers.isEmpty()) ShellStatus.FAILED else ShellStatus.OK
    }

    /** What is asked, from words in any order: a name, a type, and a server, as in "dig @1.1.1.1 example.com mx". */
    private fun read(call: ShellCall, words: List<String>, givenType: String?): Question {
        var server = words.firstOrNull { it.startsWith("@") }?.drop(1)
        words.firstOrNull { it.startsWith("+") && it != "+short" }
            ?.let { throw misused(R.string.shell_unknown_option, it) }
        val plain = words.filterNot { it.startsWith("@") || it.startsWith("+") }.toMutableList()
        // A lone word is a name, also when it is called like a type.
        val typeWord = plain.takeIf { it.size > 1 }?.lastOrNull { typeOf(it) != null }
        if (typeWord != null) plain.remove(typeWord)
        val type = (givenType ?: typeWord)?.let { typeOf(it) ?: throw misused(R.string.shell_dig_no_type, it) }
        val name = plain.firstOrNull() ?: throw misused(R.string.shell_dig_no_name)
        // "host name server" and "nslookup name server"
        if (plain.size == 2 && call.name != "dig" && server == null) server = plain.removeAt(1)
        if (plain.size > 1) throw misused(R.string.shell_too_many, plain[1])
        val isAddress = parseNumericAddress(name) != null
        return Question(name, type ?: if (isAddress) DnsType.PTR else DnsType.A, server)
    }

    private fun typeOf(word: String): DnsType? = DnsType.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }

    private suspend fun ShellCall.print(answer: DnsAnswer) {
        table(answer.answers.map { row(it) }, right = setOf(1))
        if (answer.answers.isEmpty()) {
            line(
                text(
                    when (answer.code) {
                        NXDOMAIN -> R.string.tool_dns_no_name
                        0 -> R.string.tool_dns_none
                        else -> R.string.tool_dns_no_records
                    },
                ),
            )
            if (answer.authority.isNotEmpty()) {
                line()
                line(dim(text(R.string.tool_dns_authority)))
                table(answer.authority.map { row(it) }, right = setOf(1))
            }
        }
        line()
        val from = answer.server.hostAddress.orEmpty()
        say(text(R.string.shell_dig_from, dnsCodeName(answer.code), from, answer.millis), ::dim)
        if (answer.overTcp) say(text(R.string.tool_dns_tcp), ::dim)
    }

    private fun ShellCall.row(record: DnsRecord) = listOf(
        record.name,
        dim(record.ttl.toString()),
        accent(DnsType.of(record.type)?.name ?: record.type.toString()),
        record.value,
    )

    override fun suggest(words: List<String>, known: KnownNames): List<String> =
        if (words.size > 1) DnsType.entries.map { it.name.lowercase() } + serverWords() else known.hosts

    /** The servers there are to choose from, by name, or by address where the name has a blank in it. */
    private fun serverWords() = servers.saved.value.withPublic().map { server ->
        "@" + server.label.lowercase().takeUnless { word -> word.any { it.isWhitespace() } }.orEmpty()
            .ifEmpty { server.address }
    }

    private companion object {
        val Type = ShellOption("-t", value = "type", about = R.string.shell_dig_type)
        val Reverse = ShellOption("-x", about = R.string.shell_dig_reverse)
        val Short = ShellOption("--short", about = R.string.shell_dig_short)
        const val NXDOMAIN = 3
    }
}

/** "whois": who registered a domain or an address. */
class WhoisCommand(private val whois: Whois) : ShellCommand(
    name = "whois",
    group = CommandGroup.Network,
    summary = R.string.shell_whois,
    usage = listOf("whois example.com", "whois 8.8.8.8"),
    options = listOf(All),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val query = arguments.single(R.string.shell_whois_what)
        if (whoisQuery(query) == null) throw ShellException(R.string.tool_dns_bad_name)
        call.progress(call.text(R.string.tool_dns_asking))
        val result = try {
            stoppable { whois.lookup(query) }
        } catch (_: IOException) {
            throw ShellException(R.string.tool_whois_failed)
        }
        call.progress(null)
        call.found(call.resources.whoisReport(result, System.currentTimeMillis()))
        val facts = result.fields.map { (field, values) -> call.text(field.label) to values.joinToString("\n") }
        // For other commands, as in "whois example.com | grep -i name", there is everything.
        if (facts.isEmpty() || arguments.has(All) || !call.output.isTerminal) {
            result.raw.lines().forEach { call.line(it.trimEnd()) }
        } else {
            call.facts(facts)
            call.line()
            call.say(call.text(R.string.shell_whois_more, result.query), call::dim)
        }
        if (call.output.isTerminal) {
            call.say(call.text(R.string.tool_whois_servers, result.servers.joinToString(" › ")), call::dim)
        }
        return ShellStatus.OK
    }

    override fun suggest(words: List<String>, known: KnownNames) = known.hosts

    private companion object {
        val All = ShellOption("-a", "--all", about = R.string.shell_whois_all)
    }
}
