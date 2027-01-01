package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.net.CustomOptions
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.IpRange
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.LanScanner
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_TARGET_SIZE
import com.danyt.meerkat.core.net.PortResult
import com.danyt.meerkat.core.net.PortScanner
import com.danyt.meerkat.core.net.PortState
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.QuickTcpPorts
import com.danyt.meerkat.core.net.ScanConfig
import com.danyt.meerkat.core.net.ScanEvent
import com.danyt.meerkat.core.net.TargetError
import com.danyt.meerkat.core.net.TargetResult
import com.danyt.meerkat.core.net.WellKnownPorts
import com.danyt.meerkat.core.net.addressOf
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.isInScope
import com.danyt.meerkat.core.net.isLoopback
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.parsePorts
import com.danyt.meerkat.core.net.parseTarget
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.net.touchesLocalNetwork
import com.danyt.meerkat.core.net.withPublic
import com.danyt.meerkat.core.results.ScanSummary
import com.danyt.meerkat.core.results.devicesReport
import com.danyt.meerkat.core.results.portsReport
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellArguments
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import java.net.Inet4Address
import java.net.Inet6Address
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * "scan": finds the devices of a network, or the open ports of one device. Its options are those people know from other
 * scanners.
 *
 * @param onFound gets the devices of each scan of a network, for their names to be suggested later.
 */
class ScanCommand(
    private val devices: LanScanner,
    private val ports: PortScanner,
    private val network: LocalNetwork,
    private val settings: SettingsRepository,
    private val makers: MakerList,
    private val onFound: (List<Device>) -> Unit,
) : ShellCommand(
    name = "scan",
    group = CommandGroup.Network,
    summary = R.string.shell_scan,
    usage = listOf("scan", "scan 192.168.1.0/24", "scan 192.168.1.10", "scan -p 1-1024 192.168.1.10"),
    about = R.string.shell_scan_about,
    options = listOf(Ports, NoPorts, Udp, Fast, Full, Custom, NoNames, Dns, Timeout, Threads, Connect, Half, Up),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(1)
        val shown = arguments.rest.firstOrNull() ?: withContext(Dispatchers.IO) { network.currentSubnet() }?.cidr
            ?: throw ShellException(R.string.shell_scan_no_network)
        val target = call.targetOf(shown)
        // One address is asked for its ports, unless it is only to be found. Whatever is wrong with the options is said
        // before the first question.
        val base = baseOf(arguments)
        val plans = if (target.size == 1L && !arguments.has(NoPorts)) plansOf(target.first, arguments, base) else null
        val scan: suspend () -> Int = if (plans.isNullOrEmpty()) {
            val config = configOf(arguments, base)
            val profile = when {
                arguments.has(Custom) -> R.string.lan_profile_custom
                arguments.has(Full) -> R.string.lan_profile_full
                else -> R.string.lan_profile_quick
            };
            { call.scanDevices(target, shown, config, call.text(profile), showPorts = !arguments.has(NoPorts)) }
        } else {
            // It has worked when there was an open port.
            { plans.minOf { call.scanPorts(it, isOnly = plans.size == 1) } }
        }
        if (arguments.has(Half)) call.complain(call.text(R.string.shell_scan_no_half))
        call.checkScope(target, shown)
        if (target.touchesLocalNetwork()) call.needLocalNetwork()
        return scan()
    }

    /** The addresses that [text] means: an address, a range, a network, or a name. */
    private suspend fun ShellCall.targetOf(text: String): IpRange = when (val target = parseTarget(text)) {
        is TargetResult.Valid -> target.range
        is TargetResult.Invalid -> when (target.error) {
            TargetError.TooLarge -> throw ShellException(R.string.lan_target_error_too_large, MAX_TARGET_SIZE.toInt())
            TargetError.Reversed -> throw ShellException(R.string.lan_target_error_reversed)
            TargetError.Empty, TargetError.Malformed -> {
                if ('/' in text) throw ShellException(R.string.lan_target_error_malformed)
                val address = lookUpAll(network, text).firstNotNullOfOrNull { it as? Inet4Address }
                    ?: throw ShellException(R.string.shell_scan_no_ipv4)
                Ipv4.of(address.address).let { IpRange(it, it) }
            }
        }
    }

    /** The scope guard: what is not the user's own network needs their word that they may scan it. */
    private suspend fun ShellCall.checkScope(target: IpRange, shown: String) {
        val saved = settings.settings.first().authorizedRanges
        if (target.isLoopback() || isInScope(target, saved, network.ownRanges())) return
        complain(text(R.string.shell_scan_scope, shown))
        if (!agrees(text(R.string.shell_scan_anyway))) throw ShellException(R.string.shell_scan_not_started)
    }

    // ---- The devices of a network ----

    private suspend fun ShellCall.scanDevices(
        target: IpRange,
        shown: String,
        config: ScanConfig,
        profile: String,
        showPorts: Boolean,
    ): Int {
        makers.load()
        val found = sortedMapOf<Ipv4, Device>()
        var checked = 0
        var isFinished = false
        line(text(R.string.shell_scan_start, shown))
        val began = System.currentTimeMillis()
        concluding(
            atEnd = {
                printDevices(found.values.toList(), showPorts)
                val seconds = (System.currentTimeMillis() - began) / MILLIS
                say(text(R.string.shell_scan_checked, checked, target.size.toInt(), seconds.toInt()), ::dim)
                val summary = ScanSummary(began, isCancelled = !isFinished, checked, target.size.toInt())
                found(resources.devicesReport(shown, profile, summary, found.values.toList()))
                onFound(found.values.toList())
            },
        ) {
            devices.scan(target, config).stoppable().collect { event ->
                when (event) {
                    is ScanEvent.Found -> found[event.device.address] = event.device
                    // Several are checked at the same time, and the last ones can arrive in any order.
                    is ScanEvent.Progress -> checked = maxOf(checked, event.scanned)
                }
                progress(text(R.string.shell_scan_progress, checked, target.size.toInt(), found.size))
            }
            isFinished = true
        }
        return if (found.isEmpty()) ShellStatus.FAILED else ShellStatus.OK
    }

    /** The scan that the other options change. The Custom profile is the one that is saved in the LAN scanner. */
    private suspend fun baseOf(arguments: ShellArguments): ScanConfig {
        val base = when {
            arguments.has(Custom) -> CustomOptions.from(settings.settings.first().customScan).config
                ?: throw ShellException(R.string.shell_scan_bad_custom)
            arguments.has(Full) -> ScanConfig.Full
            else -> ScanConfig.Quick.copy(resolveNames = true)
        }
        val server = arguments.value(Dns) ?: return base
        val known = settings.settings.first().dnsServers.withPublic().addressOf(server)
        if (parseNumericAddress(known) is Inet6Address) throw ShellException(R.string.shell_scan_dns_ipv4)
        val address = Ipv4.parse(known) ?: throw misused(R.string.shell_bad_address, server)
        return base.copy(resolveNames = true, dnsServer = address)
    }

    private fun configOf(arguments: ShellArguments, base: ScanConfig): ScanConfig {
        val given = arguments.value(Ports)?.let { portsOf(it, CustomOptions.MAX_PORTS_PER_HOST) }
        val udp = arguments.has(Udp)
        return base.copy(
            tcpPorts = if (given != null && !udp) given else base.tcpPorts,
            udpPorts = when {
                udp -> given ?: base.udpPorts.ifEmpty { ScanConfig.Full.udpPorts }
                else -> base.udpPorts
            },
            resolveNames = base.resolveNames && !arguments.has(NoNames),
            timeoutMillis = arguments.number(Timeout, CustomOptions.TIMEOUT_RANGE) ?: base.timeoutMillis,
            concurrency = arguments.number(Threads, CustomOptions.CONCURRENCY_RANGE) ?: base.concurrency,
        )
    }

    private suspend fun ShellCall.printDevices(found: List<Device>, ports: Boolean) {
        val own = network.ownAddresses()
        found.forEach { device ->
            val name = device.hostname.orEmpty()
            val me = if (device.address in own) accent(" " + text(R.string.lan_device_me)) else ""
            val latency = device.latencyMillis?.let { dim("  " + latencyText(it)) }.orEmpty()
            line(bold(device.address.toString()) + me + latency)
            if (name.isNotEmpty()) line("  $name")
            device.mac?.let { mac ->
                line("  " + dim(listOfNotNull(mac, makers.lookup.value?.of(mac)).joinToString("  ")))
            }
            if (ports && device.ports.isNotEmpty()) {
                line("  " + good(device.ports.joinToString(" ") { it.label }))
            }
        }
        if (found.isNotEmpty()) line()
        line(resources.getQuantityString(R.plurals.lan_result_devices, found.size, found.size))
    }

    // ---- The ports of one device ----

    /** What to ask [host] for, and how. [set] is what the ports are called, as a string resource. */
    private class PortPlan(
        val host: Ipv4,
        val protocol: Protocol,
        val set: Int,
        val ports: List<Int>,
        val timeoutMillis: Int,
        val threads: Int,
    )

    /**
     * What to ask one address: its TCP or its UDP ports. The Custom profile can have both. When it has none, there is
     * nothing to ask for but whether the address answers.
     */
    private fun plansOf(host: Ipv4, arguments: ShellArguments, base: ScanConfig): List<PortPlan> {
        val protocol = if (arguments.has(Udp)) Protocol.Udp else Protocol.Tcp
        val given = arguments.value(Ports)?.let { portsOf(it, MAX_PORTS) }
        val usual = commonPorts(protocol)
        val sets = when {
            given != null -> listOf(protocol to given)
            arguments.has(Custom) && arguments.has(Udp) -> listOf(protocol to base.udpPorts.ifEmpty { usual })
            arguments.has(Custom) -> listOf(Protocol.Tcp to base.tcpPorts, Protocol.Udp to base.udpPorts)
            arguments.has(Full) -> listOf(protocol to (WellKnownPorts + usual).distinct().sorted())
            arguments.has(Fast) && protocol == Protocol.Tcp -> listOf(protocol to QuickTcpPorts)
            else -> listOf(protocol to usual)
        }
        return sets.filter { it.second.isNotEmpty() }.map { (kind, ports) ->
            PortPlan(
                host = host,
                protocol = kind,
                set = if (ports == usual) R.string.ports_preset_common else R.string.ports_preset_custom,
                ports = ports,
                timeoutMillis = arguments.number(Timeout, CustomOptions.TIMEOUT_RANGE)
                    ?: if (arguments.has(Custom)) base.timeoutMillis else PORT_TIMEOUT_MILLIS,
                threads = arguments.number(Threads, CustomOptions.CONCURRENCY_RANGE)
                    ?: if (arguments.has(Custom)) base.concurrency else PORT_THREADS,
            )
        }
    }

    /** @param isOnly whether this is all that is asked, so that it can become the report of this command. */
    private suspend fun ShellCall.scanPorts(plan: PortPlan, isOnly: Boolean): Int {
        val count = plan.ports.size
        val began = System.currentTimeMillis()
        val open = mutableListOf<PortResult>()
        var closed = 0
        var silent = 0
        var isFinished = false
        line(resources.getQuantityString(R.plurals.shell_scan_ports_start, count, plan.host.toString(), count))
        concluding(
            atEnd = {
                val sorted = open.sortedBy { it.port }
                printPorts(sorted)
                line(text(R.string.ports_summary, open.size, closed, silent))
                if (isOnly) {
                    val checked = open.size + closed + silent
                    val summary = ScanSummary(began, isCancelled = !isFinished, checked, count)
                    val host = plan.host.toString()
                    found(resources.portsReport(host, plan.protocol, text(plan.set), summary, sorted, closed, silent))
                }
            },
        ) {
            ports.scan(
                address = plan.host,
                ports = plan.ports,
                protocol = plan.protocol,
                timeoutMillis = plan.timeoutMillis,
                concurrency = plan.threads,
            ).stoppable().collect { result ->
                when (result.state) {
                    PortState.Open -> open += result
                    PortState.Closed -> closed++
                    PortState.Filtered, PortState.OpenOrFiltered -> silent++
                }
                val done = open.size + closed + silent
                progress(text(R.string.shell_scan_ports_progress, done, count, open.size))
            }
            isFinished = true
        }
        return if (open.isEmpty()) ShellStatus.FAILED else ShellStatus.OK
    }

    private suspend fun ShellCall.printPorts(open: List<PortResult>) {
        if (open.isEmpty()) return
        val header = listOf(R.string.ports_column_port, R.string.ports_column_service, R.string.ports_column_time)
        table(
            listOf(header.map { dim(text(it)) }) + open.map { result ->
                listOf(
                    good(result.label),
                    serviceName(result.port, result.protocol) ?: text(R.string.ports_service_unknown),
                    result.latencyMillis?.let { latencyText(it) }.orEmpty(),
                )
            },
        )
        line()
    }

    private fun ShellCall.latencyText(millis: Long): String =
        if (millis < 1) text(R.string.lan_latency_under_one) else text(R.string.lan_latency, millis.toInt())

    /** The ports in [text], such as "22,80,8000-8010", or all of them for "-". */
    private fun portsOf(text: String, most: Int): List<Int> {
        if (text == "-" && most == MAX_PORTS) return AllPorts
        return parsePorts(text, most)?.takeIf { it.isNotEmpty() }
            ?: throw misused(R.string.lan_options_ports_error, most)
    }

    private val PortResult.label: String get() = if (protocol == Protocol.Udp) "$port/udp" else port.toString()

    override fun suggest(words: List<String>, known: KnownNames): List<String> =
        listOfNotNull(network.currentSubnet()?.cidr) + known.hosts

    private companion object {
        val Ports = ShellOption("-p", value = "ports", about = R.string.shell_scan_p)
        val NoPorts = ShellOption("-sn", about = R.string.shell_scan_sn)
        val Udp = ShellOption("-sU", "-u", about = R.string.shell_scan_su)
        val Full = ShellOption("--full", about = R.string.shell_scan_full)
        val Fast = ShellOption("-F", about = R.string.shell_scan_fast)
        val Custom = ShellOption("--custom", about = R.string.shell_scan_custom)
        val NoNames = ShellOption("-n", about = R.string.shell_no_names)
        val Dns = ShellOption("--dns", value = "address", about = R.string.shell_scan_dns)
        val Timeout = ShellOption("--timeout", value = "ms", about = R.string.shell_scan_timeout)
        val Threads = ShellOption("--threads", value = "count", about = R.string.shell_scan_threads)

        // What other scanners know as well. There is one way to scan here, and it takes these for granted.
        val Connect = ShellOption("-sT", about = R.string.shell_scan_st)
        val Half = ShellOption("-sS", about = R.string.shell_scan_ss)
        val Up = ShellOption("-Pn", about = R.string.shell_scan_pn)

        const val MAX_PORTS = 65_535
        val AllPorts = (1..MAX_PORTS).toList()
        const val PORT_TIMEOUT_MILLIS = 500
        const val PORT_THREADS = 256
        const val MILLIS = 1_000
    }
}
