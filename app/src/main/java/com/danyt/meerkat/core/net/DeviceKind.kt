package com.danyt.meerkat.core.net

/** What a device on the network probably is. */
enum class DeviceKind { Router, Computer, Server, Printer, Tv, Camera, Speaker, Phone, Unknown }

/** What the services of a device are for, the ones one asks for most often first. */
enum class ServiceGroup { Web, Ssh, Files, Screen, Print, Media, Video, Telnet, Mail, Database, Dns }

/** Words in a device's name that say what it is. Checked in this order. */
private val NamesOfKinds = listOf(
    DeviceKind.Printer to setOf(
        "printer", "print", "epson", "brother", "canon", "laserjet", "officejet", "deskjet", "kyocera", "lexmark",
        "xerox",
    ),
    DeviceKind.Camera to setOf(
        "camera", "cam", "ipcam", "webcam", "doorbell", "reolink", "hikvision", "dahua", "wyze", "arlo", "amcrest",
    ),
    DeviceKind.Tv to setOf(
        "tv", "chromecast", "roku", "firetv", "appletv", "googletv", "androidtv", "bravia", "webos", "lgwebostv",
        "projector",
    ),
    DeviceKind.Speaker to setOf("speaker", "sonos", "echo", "homepod", "soundbar", "alexa"),
    DeviceKind.Phone to setOf("iphone", "ipad", "phone", "android", "pixel", "galaxy", "oneplus", "redmi", "tablet"),
    DeviceKind.Server to setOf(
        "nas", "server", "synology", "diskstation", "qnap", "truenas", "unraid", "proxmox", "raspberrypi", "raspberry",
        "homeassistant",
    ),
    DeviceKind.Router to setOf(
        "router", "gateway", "fritz", "speedport", "openwrt", "modem", "unifi", "accesspoint", "mikrotik", "repeater",
    ),
    DeviceKind.Computer to setOf(
        "macbook", "imac", "macmini", "mac", "laptop", "desktop", "pc", "thinkpad", "workstation", "notebook",
    ),
)

/**
 * What printers are called when nobody has named them: some letters for the maker, and the MAC address or the end of
 * it. That can begin with letters as well, so it is not told apart like the words are.
 */
private val UnnamedPrinter =
    Regex("(?:(?:npi|epson|canon|km)[0-9a-f]{6}|(?:hp|brn|brw|rnp|xrx|sec)[0-9a-f]{12})(?:-\\d+)?")

private val NotLetters = Regex("[^a-z]+")
private val WordStart = Regex("(?<=[a-z])(?=[A-Z])")

/** The words that [hostname] is made of: "Front-Door-Cam2.lan" gives "front", "door", and "cam". */
private fun wordsOf(hostname: String): Set<String> {
    // Only the device's own part. What comes behind it is the same for the whole network, and can be the router's name.
    val name = hostname.substringBefore('.')
    // "LivingRoomTV" is three words, but "iPhone" and "DiskStation" are one.
    return (name.lowercase().split(NotLetters) + name.replace(WordStart, "-").lowercase().split(NotLetters)).toSet()
}

/**
 * What [device] probably is, going by its name and its open ports. A guess, not a detection.
 *
 * @param isGateway whether it is the device that leads out of the network.
 */
fun guessKind(device: Device, isGateway: Boolean = false): DeviceKind {
    if (isGateway) return DeviceKind.Router
    val name = device.hostname.orEmpty()
    if (UnnamedPrinter.matches(name.substringBefore('.').lowercase())) return DeviceKind.Printer
    val words = wordsOf(name)
    NamesOfKinds.firstOrNull { (_, names) -> words.any(names::contains) }?.let { return it.first }
    val open = device.ports.filter { it.protocol == Protocol.Tcp }.mapTo(HashSet()) { it.port }
    fun has(vararg ports: Int) = ports.any(open::contains)
    return when {
        has(62078) -> DeviceKind.Phone
        has(515, 9100) || (has(631) && !has(22)) -> DeviceKind.Printer
        has(1400) -> DeviceKind.Speaker
        has(8008, 8009) -> DeviceKind.Tv
        has(554) -> DeviceKind.Camera
        has(3389) -> DeviceKind.Computer
        has(548, 2049, 5001, 8123, 32400) -> DeviceKind.Server
        // Shared folders: a storage device has a web page for its settings, a computer has none.
        has(139, 445) -> if (has(80, 443)) DeviceKind.Server else DeviceKind.Computer
        has(53) && has(80, 443) -> DeviceKind.Router
        has(5900) -> DeviceKind.Computer
        else -> DeviceKind.Unknown
    }
}

/**
 * What the service on [port] is for, or null when it is not known or nothing one would look for, such as a port that
 * only tells other devices a name.
 */
fun serviceGroup(port: Int, protocol: Protocol): ServiceGroup? = when {
    protocol == Protocol.Udp -> ServiceGroup.Dns.takeIf { port == 53 }
    port == 631 || port == 515 || port == 9100 -> ServiceGroup.Print
    port == 22 || port == 2222 -> ServiceGroup.Ssh
    port == 23 -> ServiceGroup.Telnet
    port == 53 -> ServiceGroup.Dns
    port in setOf(20, 21, 139, 445, 548, 873, 990, 2049, 2121) -> ServiceGroup.Files
    port in setOf(3389, 5800, 5900, 5901, 5631) -> ServiceGroup.Screen
    port == 554 -> ServiceGroup.Video
    port in setOf(3689, 7000, 7100, 8008, 8009, 8200, 32400) -> ServiceGroup.Media
    port in setOf(25, 110, 143, 465, 587, 993, 995) -> ServiceGroup.Mail
    port in setOf(1433, 1521, 3306, 5432, 6379, 8086, 9200, 11211, 27017) -> ServiceGroup.Database
    webPageAt("", port) != null -> ServiceGroup.Web
    else -> null
}

/** What the open ports of [device] are for, each once, the ones one asks for most often first. */
fun serviceGroups(device: Device): List<ServiceGroup> =
    device.ports.mapNotNull { serviceGroup(it.port, it.protocol) }.distinct().sorted()
