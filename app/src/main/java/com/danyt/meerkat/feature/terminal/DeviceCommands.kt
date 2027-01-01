package com.danyt.meerkat.feature.terminal

import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.MAX_COPY_LENGTH
import com.danyt.meerkat.core.device.DeviceDetails
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.device.DeviceSection
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.net.Ipv4
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.TelnetSession
import com.danyt.meerkat.core.permission.AndroidPage
import com.danyt.meerkat.core.results.deviceReport
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.CommandGroup
import com.danyt.meerkat.core.shell.KnownNames
import com.danyt.meerkat.core.shell.ShellCall
import com.danyt.meerkat.core.shell.ShellCommand
import com.danyt.meerkat.core.shell.ShellException
import com.danyt.meerkat.core.shell.ShellStatus
import com.danyt.meerkat.core.shell.arguments
import com.danyt.meerkat.core.shell.misused
import com.danyt.meerkat.core.ssh.SSH_PORT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "device": what Android tells about this device. */
class DeviceCommand(private val reader: DeviceInfoReader, private val details: DeviceDetails) : ShellCommand(
    name = "device",
    group = CommandGroup.Device,
    summary = R.string.shell_device,
    usage = listOf("device", "device battery", "device all"),
    about = R.string.shell_device_about,
) {
    override suspend fun run(call: ShellCall): Int {
        val wanted = call.arguments().rest.map { it.lowercase() }
        val sections = when {
            wanted.isEmpty() -> Overview
            ALL in wanted -> DeviceSection.entries
            else -> wanted.map { word ->
                DeviceSection.entries.firstOrNull { it.name.lowercase() == word }
                    ?: throw misused(R.string.shell_device_no_section, word, Names.joinToString(", "))
            }
        }
        val info = withContext(Dispatchers.IO) {
            val basics = reader.readBasics()
            basics.copy(
                cameras = if (DeviceSection.Cameras in sections) reader.readCameras() else null,
                media = if (DeviceSection.Media in sections) reader.readMedia() else null,
            )
        }
        val shown = sections.filter { it.isKnown(info) }
        shown.forEachIndexed { index, section ->
            if (index > 0) call.line()
            call.line(call.bold(call.text(section.title)))
            call.facts(details.rows(section, info))
        }
        if (shown.isEmpty()) throw ShellException(R.string.device_part_unknown)
        val rows = shown.flatMap { section ->
            details.rows(section, info).map { (label, value) -> listOf(call.text(section.title), label, value) }
        }
        val title = info.overview.run { "$manufacturer $model" }
        call.found(call.resources.deviceReport(title, info.readAt, rows))
        return ShellStatus.OK
    }

    override fun suggest(words: List<String>, known: KnownNames) = Names

    private companion object {
        const val ALL = "all"
        val Overview =
            listOf(DeviceSection.Device, DeviceSection.Battery, DeviceSection.Memory, DeviceSection.Storage)
        val Names = DeviceSection.entries.map { it.name.lowercase() } + ALL
    }
}

/**
 * "open": another part of the app, with a host filled in where that makes sense, a page of Android's settings, or a web
 * page in the browser.
 *
 * @param pages the names that can be opened, and the route each leads to.
 */
class OpenCommand(private val pages: Map<String, String>) : ShellCommand(
    name = "open",
    group = CommandGroup.Device,
    summary = R.string.shell_open,
    usage = listOf(
        "open lan",
        "open ports 192.168.1.10",
        "open telnet 192.168.1.1 23",
        "open android hotspot",
        "open https://example.com",
    ),
    about = R.string.shell_open_about,
) {
    override suspend fun run(call: ShellCall): Int {
        val arguments = call.arguments()
        arguments.atMost(3)
        val names = (pages.keys + ANDROID).joinToString(", ")
        val name = arguments.rest.firstOrNull() ?: throw misused(R.string.shell_open_what, names)
        val more = arguments.rest.drop(1)
        val place = when {
            WebPage.containsMatchIn(name) -> AppPlace.Link(ToolLink.Web(name))
            name.equals(ANDROID, ignoreCase = true) -> AppPlace.Android(androidPage(more))
            more.isNotEmpty() -> filledIn(name.lowercase(), more[0], more.getOrNull(1))
                ?: throw misused(R.string.shell_too_many, more.last())
            else -> pages[name.lowercase()]?.let { AppPlace.Page(it) }
                ?: throw misused(R.string.shell_open_no_page, name, names)
        }
        call.show(place)
        return ShellStatus.OK
    }

    private fun androidPage(words: List<String>): AndroidPage {
        words.getOrNull(1)?.let { throw misused(R.string.shell_too_many, it) }
        val word = words.firstOrNull() ?: return AndroidPage.App
        return AndroidPage.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
            ?: throw misused(R.string.shell_open_no_page, word, AndroidNames.joinToString(", "))
    }

    /** The tool called [page] with [host] and [port] in its form, or null when it takes none. */
    private fun filledIn(page: String, host: String, port: String?): AppPlace? {
        val number = port?.let(::portOf)
        val link = when (page) {
            "telnet" -> ToolLink.Telnet(host, number ?: TelnetSession.DEFAULT_PORT)
            "ssh" -> ToolLink.Ssh(host, number ?: SSH_PORT)
            "netcat" -> ToolLink.Netcat(host, number ?: throw misused(R.string.shell_nc_no_port), Protocol.Tcp)
            // The others ask for no port.
            else if number != null -> null
            "lan" -> return AppPlace.LanScanner(host)
            "ports" -> ToolLink.Ports(Ipv4.parse(host) ?: throw ShellException(R.string.ports_host_error))
            "ping" -> ToolLink.Ping(host)
            "traceroute" -> ToolLink.Traceroute(host)
            "dns" -> ToolLink.Dns(host)
            "whois" -> ToolLink.Whois(host)
            else -> null
        }
        return link?.let { AppPlace.Link(it) }
    }

    override fun suggest(words: List<String>, known: KnownNames) = when {
        words.size == 1 -> pages.keys.toList() + ANDROID
        words[1] == ANDROID -> AndroidNames
        words.size == 2 -> known.hosts
        else -> emptyList()
    }

    private companion object {
        const val ANDROID = "android"
        val WebPage = Regex("^https?://", RegexOption.IGNORE_CASE)
        val AndroidNames = AndroidPage.entries.map { it.name.lowercase() }
    }
}

/** "copy": the output of the last command, or of the one before it in a pipe, on the clipboard. */
class CopyCommand : ShellCommand(
    name = "copy",
    group = CommandGroup.Device,
    summary = R.string.shell_copy,
    usage = listOf("copy", "ip | copy"),
) {
    override suspend fun run(call: ShellCall): Int {
        call.desk.keepLast()
        call.arguments().atMost(0)
        val (text, isShort) = call.input?.readPlain() ?: call.desk.lastOutput
        if (text.isBlank()) throw ShellException(R.string.shell_copy_nothing)
        val end = if (text.length <= MAX_COPY_LENGTH) text else text.takeLast(MAX_COPY_LENGTH).substringAfter('\n')
        if (!call.desk.copy(end)) throw ShellException(R.string.shell_needs_screen)
        val lines = end.count { it == '\n' } + 1
        call.line(call.resources.getQuantityString(R.plurals.shell_copied, lines, lines))
        if (isShort || end.length < text.length) call.say(call.text(R.string.copy_shortened))
        return ShellStatus.OK
    }
}

/** Shows [place], or says that this needs the terminal to be there. */
internal fun ShellCall.show(place: AppPlace) {
    if (!desk.open(place)) throw ShellException(R.string.shell_needs_screen)
}
