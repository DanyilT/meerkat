package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.makers.MakerList
import com.danyt.meerkat.core.nearby.BluetoothAddressType
import com.danyt.meerkat.core.nearby.BluetoothFailure
import com.danyt.meerkat.core.nearby.BluetoothKind
import com.danyt.meerkat.core.nearby.BluetoothScanException
import com.danyt.meerkat.core.nearby.BluetoothScanner
import com.danyt.meerkat.core.nearby.BluetoothSighting
import com.danyt.meerkat.core.nearby.CellReader
import com.danyt.meerkat.core.nearby.CellReading
import com.danyt.meerkat.core.nearby.CellTower
import com.danyt.meerkat.core.nearby.NfcNote
import com.danyt.meerkat.core.nearby.NfcReader
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.nearby.WifiBand
import com.danyt.meerkat.core.nearby.WifiConnection
import com.danyt.meerkat.core.nearby.WifiNetwork
import com.danyt.meerkat.core.nearby.WifiScanner
import com.danyt.meerkat.core.nearby.band
import com.danyt.meerkat.core.nearby.bluetoothDetails
import com.danyt.meerkat.core.nearby.cellDetails
import com.danyt.meerkat.core.nearby.cellSummary
import com.danyt.meerkat.core.nearby.cellTech
import com.danyt.meerkat.core.nearby.channelAdvice
import com.danyt.meerkat.core.nearby.channelCrowding
import com.danyt.meerkat.core.nearby.deviceName
import com.danyt.meerkat.core.nearby.deviceSummary
import com.danyt.meerkat.core.nearby.distance
import com.danyt.meerkat.core.nearby.distanceMeters
import com.danyt.meerkat.core.nearby.explanation
import com.danyt.meerkat.core.nearby.heading
import com.danyt.meerkat.core.nearby.ndefRecord
import com.danyt.meerkat.core.nearby.ndefSummary
import com.danyt.meerkat.core.nearby.networkName
import com.danyt.meerkat.core.nearby.nfcFact
import com.danyt.meerkat.core.nearby.securityShort
import com.danyt.meerkat.core.nearby.tagPurpose
import com.danyt.meerkat.core.nearby.wifiDetails
import com.danyt.meerkat.core.results.bluetoothReport
import com.danyt.meerkat.core.results.cellReport
import com.danyt.meerkat.core.results.nfcReport
import com.danyt.meerkat.core.results.wifiReport
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellOption
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withTimeoutOrNull

/** "wifi": the access points in range, how full their channels are, or one of them in detail. */
class WifiCommand(private val scanner: WifiScanner, private val makers: MakerList) : ShellCommand(
    name = "wifi",
    group = CommandGroup.Radio,
    summary = R.string.shell_wifi,
    usage = listOf("wifi", "wifi channels", "wifi name"),
    about = R.string.shell_wifi_about,
) {
    // A radio is only used while the user looks at what it hears.
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val wanted = call.arguments().rest.joinToString(" ")
        if (!scanner.isSupported) throw ShellException(R.string.nearby_wifi_unsupported)
        if (!call.desk.allow(scanner.permissions)) throw ShellException(R.string.nearby_wifi_permission)
        if (scanner.needsLocationOn) throw ShellException(R.string.nearby_wifi_location)
        if (!scanner.canScan) throw ShellException(R.string.nearby_wifi_off)
        val heard = call.scan()
        val networks = heard.networks.sortedByDescending { it.dbm }
        val connection = scanner.connection()
        when {
            networks.isEmpty() -> throw ShellException(R.string.shell_wifi_none)
            wanted == CHANNELS -> call.channels(networks)
            wanted.isEmpty() -> {
                call.list(networks, connection)
                call.found(call.resources.wifiReport(networks, heard.at))
            }
            else -> {
                val matching = networks.filter {
                    it.ssid.orEmpty().contains(wanted, ignoreCase = true) || it.bssid.equals(wanted, ignoreCase = true)
                }
                if (matching.isEmpty()) throw ShellException(R.string.shell_wifi_not_found, wanted)
                makers.load()
                matching.forEachIndexed { index, network ->
                    if (index > 0) call.line()
                    call.details(network, connection)
                }
            }
        }
        return ShellStatus.OK
    }

    /** What was heard, and when. */
    private class Heard(val networks: List<WifiNetwork>, val at: Long)

    /** Asks for a new scan and waits for it. Android allows few of them; without one, it tells what it knows anyway. */
    private suspend fun ShellCall.scan(): Heard {
        val mayScan = desk.allow(scanner.scanPermissions)
        progress(text(R.string.shell_wifi_scanning))
        var asked = false
        val update = withTimeoutOrNull(SCAN_MILLIS) {
            scanner.updates().transformWhile { update ->
                // What comes first is what Android knows already.
                val goesOn = !asked && mayScan && scanner.startScan()
                asked = true
                if (!goesOn) emit(update)
                goesOn
            }.first()
        }
        progress(null)
        val now = System.currentTimeMillis()
        if (update?.fresh == true) return Heard(update.networks, now)
        say(text(R.string.shell_wifi_old), ::dim)
        val networks = update?.networks ?: scanner.currentResults()
        return Heard(networks, networks.maxOfOrNull { it.seenAt }?.coerceAtMost(now) ?: now)
    }

    private suspend fun ShellCall.list(networks: List<WifiNetwork>, connection: WifiConnection?) {
        val header = listOf(
            R.string.shell_dbm,
            R.string.shell_channel_short,
            R.string.nearby_band,
            R.string.nearby_security,
            R.string.nearby_name,
        )
        val rows = networks.map { network ->
            val name = resources.networkName(network)
            listOf(
                signal(network.dbm),
                network.channel?.toString().orEmpty(),
                resources.band(network.band),
                resources.securityShort(network.security),
                if (connection?.isOn(network) == true) accent("$name *") else name,
            )
        }
        table(listOf(header.map { dim(text(it)) }) + rows, right = setOf(0, 1))
        line()
        val count = networks.size
        line(dim(resources.getQuantityString(R.plurals.nearby_wifi_access_points, count, count)))
    }

    /** How many networks reach into each channel, as bars. */
    private suspend fun ShellCall.channels(networks: List<WifiNetwork>) {
        WifiBand.entries.forEach { band ->
            val crowding = channelCrowding(networks, band)
            if (crowding.none { it.second > 0 }) return@forEach
            line(bold(resources.band(band)))
            val rows = crowding.map { (channel, count) ->
                listOf(channel.toString(), count.toString(), accent("█".repeat(count)))
            }
            table(rows, right = setOf(0, 1))
            resources.channelAdvice(networks, band).forEach { say(it) }
            line()
        }
    }

    private suspend fun ShellCall.details(network: WifiNetwork, connection: WifiConnection?) {
        val isConnected = connection?.isOn(network) == true
        val connected = if (isConnected) "  " + accent(text(R.string.nearby_wifi_connected)) else ""
        line(bold(resources.networkName(network)) + connected)
        val groups = resources.wifiDetails(network, connection, makers.lookup.value?.of(network.bssid))
        // All of them line up, so they go into one table.
        facts(groups.flatMap { it.facts })
    }

    override fun suggest(words: List<String>, known: KnownNames) = listOf(CHANNELS)

    private companion object {
        const val CHANNELS = "channels"
        const val SCAN_MILLIS = 12_000L
    }
}

/** "bluetooth": the devices in range, for as long as it listens, or one of them in detail. */
class BluetoothCommand(private val scanner: BluetoothScanner, private val makers: MakerList) : ShellCommand(
    name = "bluetooth",
    group = CommandGroup.Radio,
    summary = R.string.shell_bluetooth,
    usage = listOf("bluetooth", "bluetooth name"),
    about = R.string.shell_bluetooth_about,
    options = listOf(Seconds, Named),
    aliases = listOf("bt"),
) {
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val wanted = arguments.rest.joinToString(" ")
        val millis = arguments.seconds(Seconds, 1.0..600.0) ?: DEFAULT_MILLIS
        if (!scanner.isSupported) throw ShellException(R.string.nearby_bt_unsupported)
        if (!call.desk.allow(scanner.permissions)) throw ShellException(R.string.nearby_bt_permission)
        if (!scanner.isEnabled) throw ShellException(R.string.nearby_bt_off)
        if (scanner.needsLocationOn) throw ShellException(R.string.nearby_bt_location)
        makers.load()
        val found = mutableMapOf<String, BluetoothSighting>()
        val startedAt = System.currentTimeMillis()
        val end = startedAt + millis
        try {
            val conclude: suspend () -> Unit = {
                if (wanted.isEmpty()) {
                    val shown = found.values.filter { it.name != null || !arguments.has(Named) }
                        .sortedByDescending { it.dbm }
                    call.print(shown)
                    // Without any, there can be a reason, and that is only in the text.
                    if (shown.isNotEmpty()) call.found(call.resources.bluetoothReport(shown, startedAt))
                } else {
                    call.details(found.values.filter { it.isCalled(wanted) })
                }
            }
            call.concluding(conclude) {
                withTimeoutOrNull(millis) {
                    scanner.scan().collect { sighting ->
                        found[sighting.address] = found[sighting.address]?.merge(sighting) ?: sighting
                        val left = ((end - System.currentTimeMillis()) / MILLIS).coerceAtLeast(0).toInt()
                        call.progress(call.text(R.string.shell_bluetooth_progress, found.size, left))
                    }
                }
            }
        } catch (error: BluetoothScanException) {
            throw ShellException(
                when (error.failure) {
                    BluetoothFailure.Unsupported -> R.string.nearby_bt_unsupported
                    BluetoothFailure.Off -> R.string.nearby_bt_off
                    BluetoothFailure.NoPermission -> R.string.nearby_bt_permission
                    BluetoothFailure.LowEnergyFailed -> R.string.shell_bluetooth_failed
                },
            )
        }
        if (wanted.isNotEmpty() && found.values.none { it.isCalled(wanted) }) {
            throw ShellException(R.string.shell_bluetooth_not_found, wanted)
        }
        return if (found.isEmpty()) ShellStatus.FAILED else ShellStatus.OK
    }

    private fun BluetoothSighting.isCalled(wanted: String) =
        name.orEmpty().contains(wanted, ignoreCase = true) || address.equals(wanted, ignoreCase = true)

    /** Who registered the address of [device]. Only one of the device's own has a maker. The others are made up. */
    private fun makerOf(device: BluetoothSighting): String? {
        val own = device.kind != BluetoothKind.LowEnergy || device.addressType == BluetoothAddressType.Public
        return if (own) makers.lookup.value?.of(device.address) else null
    }

    private suspend fun ShellCall.details(devices: List<BluetoothSighting>) =
        devices.sortedByDescending { it.dbm }.forEachIndexed { index, device ->
            if (index > 0) line()
            line(bold(resources.deviceName(device)))
            facts(resources.bluetoothDetails(device, makerOf(device)))
        }

    private suspend fun ShellCall.print(devices: List<BluetoothSighting>) {
        devices.forEach { device ->
            val name = resources.deviceName(device)
            line("${signal(device.dbm)}  ${if (device.name != null) bold(name) else dim(name)}")
            line("     " + listOfNotNull(resources.deviceSummary(device), makerOf(device)).joinToString(" · "))
            line("     " + dim(device.address))
        }
        if (devices.isNotEmpty()) line()
        line(resources.getQuantityString(R.plurals.nearby_bt_count, devices.size, devices.size))
    }

    private companion object {
        val Seconds = ShellOption("-t", value = "seconds", about = R.string.shell_bluetooth_time)
        val Named = ShellOption("-n", about = R.string.shell_bluetooth_named)
        const val DEFAULT_MILLIS = 12_000L
        const val MILLIS = 1_000
    }
}

/** "cell": the mobile network's cells that this device hears. */
class CellCommand(private val reader: CellReader) : ShellCommand(
    name = "cell",
    group = CommandGroup.Radio,
    summary = R.string.shell_cell,
    usage = listOf("cell"),
    options = listOf(All),
) {
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(0)
        if (!reader.isSupported) throw ShellException(R.string.nearby_cell_unsupported)
        if (!call.desk.allow(reader.permissions)) throw ShellException(R.string.nearby_cell_permission)
        val reading = reader.read()
        val cells = when (reading) {
            is CellReading.Cells -> reading.cells
            CellReading.Unsupported -> throw ShellException(R.string.nearby_cell_unsupported)
            CellReading.NoPermission -> throw ShellException(R.string.nearby_cell_permission)
            CellReading.LocationOff -> throw ShellException(R.string.nearby_cell_location)
        }
        if (cells.isEmpty()) throw ShellException(R.string.nearby_cell_empty)
        if (arguments.has(All)) {
            cells.sortedByDescending { it.registered }.forEachIndexed { index, cell ->
                if (index > 0) call.line()
                call.line(call.bold(call.resources.cellTech(cell.tech)))
                call.facts(call.resources.cellDetails(cell))
            }
            return ShellStatus.OK
        }
        val (used, others) = cells.partition { it.registered }
        call.print(R.string.nearby_cell_serving, used)
        if (used.isNotEmpty() && others.isNotEmpty()) call.line()
        call.print(R.string.nearby_cell_neighbours, others)
        call.found(call.resources.cellReport(cells, reading.operatorName, System.currentTimeMillis()))
        return ShellStatus.OK
    }

    private suspend fun ShellCall.print(title: Int, cells: List<CellTower>) {
        if (cells.isEmpty()) return
        line(dim(text(title)))
        cells.forEach { cell ->
            val far = cell.distanceMeters()?.takeIf { it > 0 }?.let { "~" + resources.distance(it) }
            val name = listOfNotNull(resources.cellTech(cell.tech), cell.operator, far).joinToString("  ")
            line("${cell.dbm?.let { signal(it) } ?: "    "}  ${if (cell.registered) bold(name) else name}")
            val bands = cell.bands.takeIf { it.isNotEmpty() }
                ?.let { "${text(R.string.nearby_cell_bands)} ${it.joinToString(", ")}" }
            line("      " + dim(listOfNotNull(cellSummary(cell).ifEmpty { null }, bands).joinToString(" · ")))
        }
    }

    private companion object {
        val All = ShellOption("-a", "--all", about = R.string.shell_cell_all)
    }
}

/** "nfc": what the tag or card at the back of the device is. */
class NfcCommand(private val reader: NfcReader) : ShellCommand(
    name = "nfc",
    group = CommandGroup.Radio,
    summary = R.string.shell_nfc,
    usage = listOf("nfc"),
    about = R.string.shell_nfc_about,
) {
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        call.arguments().atMost(0)
        if (!reader.isSupported) throw ShellException(R.string.nearby_nfc_unsupported)
        if (!reader.isEnabled) throw ShellException(R.string.nearby_nfc_off)
        call.progress(call.text(R.string.nearby_nfc_hold))
        val tag = call.desk.tags().firstOrNull() ?: return ShellStatus.FAILED
        call.progress(null)
        call.print(tag)
        return ShellStatus.OK
    }

    private suspend fun ShellCall.print(tag: NfcTag) {
        line(bold(resources.tagPurpose(tag)))
        val known = tag.facts.map { (fact, value) -> resources.nfcFact(fact) to value }
        val records = tag.ndef?.records.orEmpty().map { resources.ndefRecord(it) }
        facts(
            listOf(
                text(R.string.nearby_nfc_id) to tag.id,
                text(R.string.nearby_nfc_techs) to tag.techs.joinToString(", "),
            ) + known + listOfNotNull(resources.ndefSummary(tag)) + records,
        )
        tag.notes.sorted().forEach { note ->
            line()
            line(text(note.heading))
            say(text(note.explanation), ::dim)
            // The setting that shows them is not for here.
            if (note == NfcNote.PaymentCard) say(text(R.string.shell_nfc_card), ::dim)
        }
        found(resources.nfcReport(listOf(tag)))
    }
}

/** A signal strength in the colour of the bars it would have. */
private fun ShellCall.signal(dbm: Int): String {
    val shown = dbm.toString().padStart(SIGNAL_WIDTH)
    return when {
        dbm >= -60 -> good(shown)
        dbm >= -80 -> shown
        else -> bad(shown)
    }
}

private const val SIGNAL_WIDTH = 4
