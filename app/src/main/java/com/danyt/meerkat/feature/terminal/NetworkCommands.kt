package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.net.HotspotState
import com.danyt.meerkat.core.net.LocalHotspot
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.MAX_PORT
import com.danyt.meerkat.core.net.WakeOnLan
import com.danyt.meerkat.core.net.formatMac
import com.danyt.meerkat.core.net.parseMac
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.qr.QrCode
import com.danyt.meerkat.core.qr.wifiQrText
import com.danyt.meerkat.core.results.speedReport
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.settings.WakeDevice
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
import com.danyt.meerkat.core.speed.InternetSpeedTest
import com.danyt.meerkat.core.speed.LAN_SPEED_PORT
import com.danyt.meerkat.core.speed.LanServerEvent
import com.danyt.meerkat.core.speed.LanSpeedClient
import com.danyt.meerkat.core.speed.LanSpeedServer
import com.danyt.meerkat.core.speed.SpeedPhase
import com.danyt.meerkat.core.speed.SpeedProgress
import com.danyt.meerkat.core.text.message
import com.danyt.meerkat.core.text.millis
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** "ip": the networks and addresses of this device. Android keeps the system's own command of that name from apps. */
class IpCommand(private val network: LocalNetwork, private val reader: DeviceInfoReader) : ShellCommand(
    name = "ip",
    group = CommandGroup.Network,
    summary = R.string.shell_ip,
    usage = listOf("ip"),
    about = R.string.mac_tip_message,
    aliases = listOf("ifconfig"),
) {
    override suspend fun run(call: ShellCall): Int {
        val (networks, servers, interfaces) = withContext(Dispatchers.IO) {
            Triple(network.snapshot(), network.dnsServers(), reader.readBasics().interfaces)
        }
        val own = networks.current
        val rows = buildList {
            if (own != null) {
                val kind = if (own.wired) R.string.shell_ip_ethernet else R.string.device_wifi
                add(call.text(kind) to "${own.address}/${own.prefixLength}")
                add(call.text(R.string.shell_ip_network) to own.cidr)
            }
            networks.hotspot?.let { add(call.text(R.string.shell_ip_hotspot) to "${it.address}/${it.prefixLength}") }
            if (servers.isNotEmpty()) {
                add(call.text(R.string.shell_ip_dns) to servers.mapNotNull { it.hostAddress }.joinToString("\n"))
            }
        }
        call.facts(rows)
        if (own == null) call.say(call.text(R.string.tool_speed_no_wifi))
        if (interfaces.isNotEmpty()) {
            call.line()
            call.facts(interfaces.map { it.name to it.addresses.joinToString("\n") })
        }
        return ShellStatus.OK
    }
}

/**
 * "wol": switches on a computer that waits for it, and keeps a list of those the user has.
 *
 * @param ownBroadcast the broadcast address of the network this device is on, or null without one.
 */
class WakeCommand(
    private val wakeOnLan: WakeOnLan,
    private val settings: SettingsRepository,
    private val ownBroadcast: () -> String?,
) : ShellCommand(
    name = "wol",
    group = CommandGroup.Network,
    summary = R.string.shell_wol,
    usage = listOf(
        "wol",
        "wol name",
        "wol 00:11:22:33:44:55",
        "wol add name 00:11:22:33:44:55",
        "wol remove name",
    ),
    about = R.string.shell_wol_about,
    options = listOf(Broadcast, Port),
    aliases = listOf("wakeonlan"),
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        val saved = settings.settings.first().wakeDevices
        val words = arguments.rest
        when {
            words.isEmpty() -> {
                if (saved.isEmpty()) throw ShellException(R.string.shell_wol_none)
                call.table(saved.map { listOf(it.label, call.dim(it.mac), call.dim(it.broadcast)) })
            }
            // A computer can be called that too, but then nothing comes after it.
            words.size > 1 && words[0] == ADD -> call.add(words.drop(1), arguments, saved)
            words.size > 1 && words[0] == REMOVE -> {
                val typed = words.drop(1).joinToString(" ")
                val device = saved.called(typed) ?: throw ShellException(R.string.shell_wol_unknown, typed)
                call.line("${device.mac}  ${device.broadcast}")
                if (call.agrees(call.text(R.string.shell_delete, device.label))) settings.setWakeDevices(saved - device)
            }
            else -> {
                val typed = words.joinToString(" ")
                val new = WakeDevice(name = "", mac = typed, broadcast = "", port = WakeOnLan.DEFAULT_PORT)
                call.wake(saved.called(typed) ?: new, arguments)
            }
        }
        return ShellStatus.OK
    }

    private fun List<WakeDevice>.called(typed: String): WakeDevice? {
        // Not every computer has a name.
        if (typed.isBlank()) return null
        val mac = parseMac(typed)?.let(::formatMac)
        return firstOrNull { it.name.equals(typed, ignoreCase = true) || (mac != null && it.mac.equals(mac, true)) }
    }

    private suspend fun ShellCall.wake(device: WakeDevice, arguments: ShellArguments) {
        val mac = parseMac(device.mac) ?: throw ShellException(R.string.shell_wol_unknown, device.mac)
        val broadcast = arguments.value(Broadcast) ?: device.broadcast.ifEmpty { defaultBroadcast() }
        val target = parseNumericAddress(broadcast) ?: throw misused(R.string.shell_bad_address, broadcast)
        needLocalNetwork()
        wakeOnLan.wake(mac, target, arguments.number(Port, 1..MAX_PORT) ?: device.port)
        say(text(R.string.shell_wol_sent, device.label, broadcast))
    }

    /** Stores a computer, in place of the one that has its name or its address already. */
    private suspend fun ShellCall.add(words: List<String>, arguments: ShellArguments, saved: List<WakeDevice>) {
        val mac = parseMac(words.last())?.let(::formatMac)
            ?: throw misused(R.string.shell_wol_no_mac, words.last())
        val broadcast = arguments.value(Broadcast) ?: defaultBroadcast()
        if (parseNumericAddress(broadcast) == null) throw misused(R.string.shell_bad_address, broadcast)
        val device = WakeDevice(
            name = words.dropLast(1).joinToString(" ").take(MAX_NAME),
            mac = mac,
            broadcast = broadcast,
            port = arguments.number(Port, 1..MAX_PORT) ?: WakeOnLan.DEFAULT_PORT,
        )
        val others = saved.filterNot {
            it.mac == mac || (device.name.isNotEmpty() && it.name.equals(device.name, ignoreCase = true))
        }
        settings.setWakeDevices(others + device)
        say(text(R.string.shell_report_saved, device.label))
    }

    private suspend fun defaultBroadcast(): String =
        withContext(Dispatchers.IO) { ownBroadcast() } ?: GLOBAL_BROADCAST

    override fun suggest(words: List<String>, known: KnownNames) = when {
        words.size == 1 -> known.sleepers + ADD + REMOVE
        words[1] == REMOVE -> known.sleepers
        else -> emptyList()
    }

    private companion object {
        const val ADD = "add"
        const val REMOVE = "remove"
        const val MAX_NAME = 40
        val Broadcast = ShellOption("-i", value = "address", about = R.string.shell_wol_broadcast)
        val Port = ShellOption("-p", value = "port", about = R.string.shell_wol_port)
        const val GLOBAL_BROADCAST = "255.255.255.255"
    }
}

/** Asks for the same agreement as the Speed Test tool, which it counts for as well. */
internal suspend fun ShellCall.agreesToSpeedTest(): Boolean {
    listOf(
        R.string.tool_speed_consent_what,
        R.string.tool_speed_consent_ip,
        R.string.tool_speed_consent_results,
        R.string.tool_speed_consent_data,
    ).forEach { id -> say(text(id)) }
    return agrees(text(R.string.shell_agree))
}

/** "speedtest": measures the internet connection, or the network between two devices with this app. */
class SpeedTestCommand(
    private val internet: InternetSpeedTest,
    private val lanClient: LanSpeedClient,
    private val lanServer: LanSpeedServer,
    private val network: LocalNetwork,
    private val settings: SettingsRepository,
) : ShellCommand(
    name = "speedtest",
    group = CommandGroup.Network,
    summary = R.string.shell_speed,
    usage = listOf("speedtest", "speedtest --lan 192.168.1.20", "speedtest --wait"),
    about = R.string.shell_speed_about,
    options = listOf(Lan, Wait),
) {
    // Waiting for a test means an open port, which nobody would see in the background.
    override val inBackground: Boolean get() = false

    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(0)
        if (arguments.has(Wait)) return call.waitForTests()
        val other = arguments.value(Lan)
        if (other != null) {
            val address = parseNumericAddress(other) ?: throw misused(R.string.shell_bad_address, other)
            if (!withContext(Dispatchers.IO) { network.isLocal(address) }) {
                throw ShellException(R.string.tool_speed_lan_not_local)
            }
            call.needLocalNetwork()
            return call.measure(lanClient.test(address), isLan = true)
        }
        if (!settings.settings.first().speedTestConsent) {
            if (!call.agreesToSpeedTest()) throw ShellException(R.string.shell_speed_not_agreed)
            settings.setSpeedTestConsent(true)
        }
        // Every time, as it can cost money.
        if (withContext(Dispatchers.IO) { network.isOnMobileData() }) {
            call.say(call.text(R.string.tool_speed_mobile_data))
            if (!call.agrees(call.text(R.string.shell_speed_anyway))) {
                throw ShellException(R.string.shell_speed_not_agreed)
            }
        }
        return call.measure(internet.run(), isLan = false)
    }

    private suspend fun ShellCall.measure(test: Flow<SpeedProgress>, isLan: Boolean): Int {
        val startedAt = System.currentTimeMillis()
        var last: SpeedProgress? = null
        val result = try {
            test.collect { now ->
                last = now
                val phase = when (now.phase) {
                    SpeedPhase.Latency -> R.string.tool_speed_phase_latency
                    SpeedPhase.Download -> R.string.tool_speed_download
                    SpeedPhase.Upload -> R.string.tool_speed_upload
                    SpeedPhase.Done -> null
                }
                progress(phase?.let { listOfNotNull(text(it), now.current?.let { speed(it) }).joinToString("  ") })
            }
            last
        } catch (_: IOException) {
            null
        }
        progress(null)
        if (result?.phase != SpeedPhase.Done) {
            throw ShellException(if (isLan) R.string.tool_speed_lan_failed else R.string.tool_speed_failed)
        }
        found(resources.speedReport(result, isLan, startedAt))
        facts(
            listOfNotNull(
                result.download?.let { text(R.string.tool_speed_download) to speed(it) },
                result.upload?.let { text(R.string.tool_speed_upload) to speed(it) },
                result.latency?.let { text(R.string.tool_speed_latency) to resources.millis(it) },
                result.jitter?.let { text(R.string.tool_ping_jitter) to resources.millis(it) },
                result.server?.let { text(R.string.report_server) to it },
            ),
        )
        line(dim(text(R.string.tool_speed_used, (result.bytes / BYTES_PER_MB).toInt())))
        return ShellStatus.OK
    }

    private suspend fun ShellCall.waitForTests(): Int {
        val own = network.currentSubnet()?.address ?: throw ShellException(R.string.tool_speed_no_wifi)
        needLocalNetwork()
        say(text(R.string.shell_speed_waiting, own.toString(), LAN_SPEED_PORT))
        try {
            lanServer.serve().collect { event ->
                if (event is LanServerEvent.Tested) {
                    val none = text(R.string.tool_none)
                    val download = event.download?.let { speed(it) } ?: none
                    val upload = event.upload?.let { speed(it) } ?: none
                    line("${event.client}  ${text(R.string.tool_speed_test_result, download, upload)}")
                }
            }
        } catch (_: IOException) {
            throw ShellException(R.string.tool_speed_wait_failed)
        }
        return ShellStatus.OK
    }

    private fun ShellCall.speed(value: Double) =
        text(R.string.tool_speed_mbps, if (value < 10) "%.1f".format(value) else "%.0f".format(value))

    private companion object {
        val Lan = ShellOption("--lan", value = "address", about = R.string.shell_speed_lan)
        val Wait = ShellOption("--wait", about = R.string.shell_speed_wait)
        const val BYTES_PER_MB = 1_000_000
    }
}

/** "hotspot": this device's hotspot, and the local-only one that an app can start. */
class HotspotCommand(private val hotspot: LocalHotspot, private val network: LocalNetwork) : ShellCommand(
    name = "hotspot",
    group = CommandGroup.Radio,
    summary = R.string.shell_hotspot,
    usage = listOf("hotspot", "hotspot on", "hotspot off", "hotspot qr"),
    about = R.string.shell_hotspot_about,
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(1)
        when (val what = arguments.rest.firstOrNull()?.lowercase()) {
            null, "status" -> Unit
            "on", "start" -> {
                if (!hotspot.isSupported) throw ShellException(R.string.hotspot_local_unsupported)
                if (!call.desk.allow(listOf(LocalHotspot.NEARBY_WIFI_DEVICES))) {
                    throw ShellException(R.string.hotspot_permission_message)
                }
                hotspot.start()
                val state = hotspot.state.first { it is HotspotState.On || it is HotspotState.Failed }
                if (state is HotspotState.Failed) throw ShellException(state.reason.message)
            }
            "off", "stop" -> {
                hotspot.stop()
                // It takes Android a moment. The user's own hotspot stays on, if there is one.
                withTimeoutOrNull(STOP_MILLIS) {
                    while (withContext(Dispatchers.IO) { network.hotspotSubnet() } != null) delay(STOP_CHECK_MILLIS)
                }
            }
            "qr" -> {
                val on = hotspot.state.value as? HotspotState.On ?: throw ShellException(R.string.shell_hotspot_no_qr)
                val text = on.ssid?.let { wifiQrText(it, on.passphrase, on.security) }
                val code = text?.let { QrCode.encode(it) } ?: throw ShellException(R.string.shell_hotspot_no_qr)
                call.desk.hide()
                call.draw(code)
                call.say(call.text(R.string.hotspot_qr_hint))
                return ShellStatus.OK
            }
            else -> throw misused(R.string.shell_too_many, what)
        }
        call.status()
        return ShellStatus.OK
    }

    private suspend fun ShellCall.status() {
        val subnet = withContext(Dispatchers.IO) { network.hotspotSubnet() }
        val own = hotspot.state.value as? HotspotState.On
        val isOn = subnet != null || own != null
        val on = if (isOn) good(text(R.string.hotspot_on)) else text(R.string.hotspot_off)
        // The password lets anyone in.
        if (own?.passphrase != null) desk.hide()
        facts(
            listOfNotNull(
                text(R.string.feature_hotspot_title) to on,
                subnet?.let { text(R.string.hotspot_network) to it.cidr },
                subnet?.let { text(R.string.hotspot_own_address) to it.address.toString() },
                own?.ssid?.let { text(R.string.hotspot_ssid) to it },
                own?.passphrase?.let { text(R.string.hotspot_password) to it },
            ),
        )
        if (subnet != null) say(text(R.string.shell_hotspot_scan, subnet.cidr), ::dim)
    }

    /** Draws [code] with two rows of it in each row of text, dark on light whatever the theme, as cameras expect it. */
    private suspend fun ShellCall.draw(code: QrCode) {
        val all = -QUIET until code.size + QUIET
        if (code.size + 2 * QUIET > columns) throw ShellException(R.string.shell_hotspot_qr_wide)
        for (y in all step 2) {
            val row = all.joinToString("") { x ->
                when {
                    code.isDark(x, y) && code.isDark(x, y + 1) -> "█"
                    code.isDark(x, y) -> "▀"
                    code.isDark(x, y + 1) -> "▄"
                    else -> " "
                }
            }
            line("\u001B[38;2;0;0;0m\u001B[48;2;255;255;255m$row\u001B[0m")
        }
    }

    private fun QrCode.isDark(x: Int, y: Int) = x in 0 until size && y in 0 until size && this[x, y]

    override fun suggest(words: List<String>, known: KnownNames) = listOf("on", "off", "qr")

    private companion object {
        const val STOP_MILLIS = 4_000L
        const val STOP_CHECK_MILLIS = 200L

        /** The light border a QR code needs around it. */
        const val QUIET = 2
    }
}
