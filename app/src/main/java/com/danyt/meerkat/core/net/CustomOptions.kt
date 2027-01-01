package com.danyt.meerkat.core.net

import androidx.compose.runtime.Immutable
import com.danyt.meerkat.core.settings.SavedScanOptions

/**
 * The Custom profile of the LAN scanner as the user types it. Fields stay text so half-typed values are kept; the
 * parsed values are null while a field is invalid.
 */
@Immutable
data class CustomOptions(
    val ping: Boolean = true,
    val tcpPorts: String = SavedScanOptions().tcpPorts,
    val udpPorts: String = "",
    val timeout: String = "500",
    val concurrency: String = "64",
    val resolveNames: Boolean = true,
    val dnsServer: String = "",
) {
    /** False while the DNS server field holds something that is not an address. Empty is fine. */
    val dnsServerValid: Boolean get() = dnsServer.isBlank() || Ipv4.parse(dnsServer.trim()) != null

    val tcpPortList: List<Int>? get() = parsePorts(tcpPorts, MAX_PORTS_PER_HOST)
    val udpPortList: List<Int>? get() = parsePorts(udpPorts, MAX_PORTS_PER_HOST)
    val timeoutMillis: Int? get() = timeout.trim().toIntOrNull()?.takeIf { it in TIMEOUT_RANGE }
    val concurrencyValue: Int? get() = concurrency.trim().toIntOrNull()?.takeIf { it in CONCURRENCY_RANGE }

    /** True when every field is valid but no probe is switched on, so a scan could not find anything. */
    val hasNoProbe: Boolean get() = !ping && tcpPortList?.isEmpty() == true && udpPortList?.isEmpty() == true

    /** The scan settings these options describe, or null while something is invalid. */
    val config: ScanConfig?
        get() {
            val tcp = tcpPortList ?: return null
            val udp = udpPortList ?: return null
            val timeoutValue = timeoutMillis ?: return null
            val threads = concurrencyValue ?: return null
            if (hasNoProbe || !dnsServerValid) return null
            return ScanConfig(ping, tcp, udp, timeoutValue, threads, resolveNames, Ipv4.parse(dnsServer.trim()))
        }

    fun toSaved() = SavedScanOptions(ping, tcpPorts, udpPorts, timeout, concurrency, resolveNames, dnsServer)

    companion object {
        /** A network scan probes every port on every address, so the list per host is kept short. */
        const val MAX_PORTS_PER_HOST = 100
        val TIMEOUT_RANGE = 50..10_000
        val CONCURRENCY_RANGE = 1..256

        fun from(saved: SavedScanOptions) = CustomOptions(
            saved.ping, saved.tcpPorts, saved.udpPorts, saved.timeout, saved.concurrency, saved.resolveNames,
            saved.dnsServer,
        )

        /** The options that lead to [config]. */
        fun from(config: ScanConfig) = CustomOptions(
            ping = config.ping,
            tcpPorts = formatPorts(config.tcpPorts),
            udpPorts = formatPorts(config.udpPorts),
            timeout = config.timeoutMillis.toString(),
            concurrency = config.concurrency.toString(),
            resolveNames = config.resolveNames,
            dnsServer = config.dnsServer?.toString().orEmpty(),
        )
    }
}
