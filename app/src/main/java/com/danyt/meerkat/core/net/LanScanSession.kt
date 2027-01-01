package com.danyt.meerkat.core.net

import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ScanStatus { Idle, Running, Finished, Cancelled }

/**
 * A network scan as the UI sees it.
 *
 * @property target what the user asked to scan, as they typed it. Null before the first scan.
 * @property mode a name for how it scans, chosen by the caller, so results can say which mode made them.
 * @property startedAt when the scan was started, in milliseconds since 1970 UTC. Null before the first scan.
 * @property scanned how many of the [total] addresses are finished.
 * @property devices the hosts found so far, sorted by address.
 * @property config how it scans.
 * @property known the hosts that earlier scans of the same target with the same settings have found, with this device
 *   itself. Null when none of them has found anything since the app was started.
 * @property network the network this device was on at the start, in CIDR form, or null when it was on none.
 */
data class LanScanState(
    val target: String? = null,
    val status: ScanStatus = ScanStatus.Idle,
    val scanned: Int = 0,
    val total: Int = 0,
    val devices: List<Device> = emptyList(),
    val startedAt: Long? = null,
    val mode: String? = null,
    val config: ScanConfig? = null,
    val known: Set<Ipv4>? = null,
    val network: String? = null,
) {
    /** Whether [device] was not there before. Nothing is new as long as there is nothing to compare with. */
    fun isNew(device: Device): Boolean = known != null && device.address !in known
}

/**
 * Runs one network scan at a time and keeps its results.
 *
 * It lives for the whole app, not for one screen, so a scan keeps running and its results stay available when
 * the user moves to another screen. Nothing is written to disk.
 */
class LanScanSession(
    private val scanner: LanScanner,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(LanScanState())

    /** The current scan, updated as results arrive. */
    val state: StateFlow<LanScanState> = _state.asStateFlow()

    private var job: Job? = null
    private val generation = AtomicInteger()

    /**
     * What scans have in common that can be compared. With other settings a scan finds others, and on another network
     * other devices have the same addresses.
     */
    private data class Kind(val range: IpRange, val config: ScanConfig, val network: String?)

    /** What the finished scans have found. */
    private val seen = ConcurrentHashMap<Kind, Set<Ipv4>>()

    /**
     * Starts scanning [range], replacing any earlier scan and its results.
     *
     * @param target the text to show for it.
     * @param mode a name for the settings used.
     * @param network the network this device is on.
     * @param own the addresses of this device, which is never new, also when it has got another one.
     */
    fun start(
        target: String,
        range: IpRange,
        config: ScanConfig,
        mode: String? = null,
        network: LocalSubnet? = null,
        own: Collection<Ipv4> = emptyList(),
    ) {
        job?.cancel()
        val kind = Kind(range, config, network?.mark)
        val id = generation.incrementAndGet()
        _state.value = LanScanState(
            target = target,
            status = ScanStatus.Running,
            total = range.size.toInt(),
            startedAt = clock(),
            mode = mode,
            config = config,
            known = seen[kind]?.plus(own),
            network = network?.cidr,
        )
        job = scope.launch {
            val found = TreeMap<Ipv4, Device>()
            scanner.scan(range, config).collect { event ->
                when (event) {
                    // The last ones finish at the same moment, and their news can arrive in any order.
                    is ScanEvent.Progress -> update(id) { it.copy(scanned = maxOf(it.scanned, event.scanned)) }
                    is ScanEvent.Found -> {
                        found[event.device.address] = event.device
                        val devices = found.values.toList()
                        update(id) { it.copy(devices = devices) }
                    }
                }
            }
            // Only of one that was not stopped, because it has looked everywhere. And before it counts as finished, so
            // that the next one can be compared with it. One that has found nothing had no network to look at.
            if (found.isNotEmpty()) seen.merge(kind, found.keys.toSet()) { before, now -> before + now }
            update(id) { it.copy(status = ScanStatus.Finished) }
        }
    }

    /** Stops the running scan and keeps what it found. Does nothing when no scan is running. */
    fun cancel() {
        job?.cancel()
        update(generation.get()) { if (it.status == ScanStatus.Running) it.copy(status = ScanStatus.Cancelled) else it }
    }

    /** Forgets the results, and stops the scan if it is still running. What is new the next time goes on as before. */
    fun clear() {
        job?.cancel()
        generation.incrementAndGet()
        _state.value = LanScanState()
    }

    /** Applies [change] only while scan [id] is still the current one, so a replaced scan cannot write results. */
    private fun update(id: Int, change: (LanScanState) -> LanScanState) {
        _state.update { if (generation.get() == id) change(it) else it }
    }
}
