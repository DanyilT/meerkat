package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.WakeDevice
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellHistory
import com.danyt.meerkat.core.ssh.SshStore
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Names to complete commands with: devices of the last scans, hosts in the lines entered before, and the servers and
 * computers that are stored.
 */
class TerminalNames(
    private val lanScan: LanScanSession,
    private val sshStore: SshStore,
    private val history: ShellHistory,
    settings: SettingsRepository,
    private val scope: CoroutineScope,
) : KnownNames {
    @Volatile
    private var scanned: List<Device> = emptyList()

    private val computers: StateFlow<List<WakeDevice>> =
        settings.settings.map { it.wakeDevices }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Takes the devices that "scan" has found. */
    fun found(devices: List<Device>) {
        scanned = devices
    }

    /** Reads the stored servers, so that they are there when a name is typed. */
    fun load() {
        scope.launch {
            try {
                sshStore.load()
            } catch (_: IOException) {
                // Then none of them is suggested.
            }
        }
    }

    override val hosts: List<String>
        get() = (scanned + lanScan.state.value.devices).flatMap(::namesOf)
            .plus(sshStore.book.value?.hosts.orEmpty().map { it.host })
            .plus(entered())
            .distinct()

    /** Devices choose their names themselves. One that is no proper name of a host would not be found by it. */
    private fun namesOf(device: Device): List<String> =
        listOfNotNull(device.hostname?.takeIf { hostLinks(it).isNotEmpty() }, device.address.toString())

    /** The hosts in the latest lines, the last one first. */
    private fun entered(): List<String> = history.lines.takeLast(LINES).asReversed()
        .flatMap { line -> line.split(' ').filter { word -> '.' in word && hostLinks(word).isNotEmpty() } }

    override val servers: List<String>
        get() = sshStore.book.value?.hosts.orEmpty().map { it.label }

    override val sleepers: List<String> get() = computers.value.map { it.label }

    private companion object {
        /** How many of the lines entered before are looked at. */
        const val LINES = 100
    }
}
