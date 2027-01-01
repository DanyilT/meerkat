package com.danyt.meerkat.core.links

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.net.DeviceKind
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.ServiceGroup
import com.danyt.meerkat.core.net.serviceGroup

/** A picture for this kind of device. */
val DeviceKind.icon: ImageVector
    get() = when (this) {
        DeviceKind.Router -> AppIcons.Router
        DeviceKind.Computer -> AppIcons.Computer
        DeviceKind.Server -> AppIcons.Server
        DeviceKind.Printer -> AppIcons.Printer
        DeviceKind.Tv -> AppIcons.Screen
        DeviceKind.Camera -> AppIcons.Camera
        DeviceKind.Speaker -> AppIcons.Speaker
        DeviceKind.Phone -> AppIcons.Phone
        DeviceKind.Unknown -> AppIcons.Gadget
    }

/** What the [icon] shows, in one word, or null where it says nothing about the device. */
@get:StringRes
val DeviceKind.label: Int?
    get() = when (this) {
        DeviceKind.Router -> R.string.device_router
        DeviceKind.Computer -> R.string.device_computer
        DeviceKind.Server -> R.string.device_server
        DeviceKind.Printer -> R.string.device_printer
        DeviceKind.Tv -> R.string.device_tv
        DeviceKind.Camera -> R.string.device_camera
        DeviceKind.Speaker -> R.string.device_speaker
        DeviceKind.Phone -> R.string.device_phone
        DeviceKind.Unknown -> null
    }

/** What a device of this kind is said to be, such as "Probably a printer", or null when there is no telling. */
@get:StringRes
val DeviceKind.guess: Int?
    get() = when (this) {
        DeviceKind.Router -> R.string.device_kind_router
        DeviceKind.Computer -> R.string.device_kind_computer
        DeviceKind.Server -> R.string.device_kind_server
        DeviceKind.Printer -> R.string.device_kind_printer
        DeviceKind.Tv -> R.string.device_kind_tv
        DeviceKind.Camera -> R.string.device_kind_camera
        DeviceKind.Speaker -> R.string.device_kind_speaker
        DeviceKind.Phone -> R.string.device_kind_phone
        DeviceKind.Unknown -> null
    }

/** One word for what services of this group are for. */
@get:StringRes
val ServiceGroup.label: Int
    get() = when (this) {
        ServiceGroup.Web -> R.string.service_web
        ServiceGroup.Ssh -> R.string.service_ssh
        ServiceGroup.Files -> R.string.service_files
        ServiceGroup.Screen -> R.string.service_screen
        ServiceGroup.Print -> R.string.service_print
        ServiceGroup.Media -> R.string.service_media
        ServiceGroup.Video -> R.string.service_video
        ServiceGroup.Telnet -> R.string.service_telnet
        ServiceGroup.Mail -> R.string.service_mail
        ServiceGroup.Database -> R.string.service_database
        ServiceGroup.Dns -> R.string.service_dns
    }

/**
 * A picture for what is usually behind an open [port]. Every port that the app knows by name has one that fits. For all
 * others it is the one of the port scanner.
 */
fun portIcon(port: Int, protocol: Protocol): ImageVector =
    (if (protocol == Protocol.Tcp) tcpIcon(port) else udpIcon(port))
        ?: serviceGroup(port, protocol)?.icon
        ?: AppIcons.Ports

private fun tcpIcon(port: Int): ImageVector? = when (port) {
    79, 113, 389, 636 -> AppIcons.IdCard
    88 -> AppIcons.Key
    111, 135, 427, 1025, 5357, 49152, 49153 -> AppIcons.Nearby
    119, 5222, 6667 -> AppIcons.Chat
    179, 1080, 3128 -> AppIcons.Route
    514, 543, 4444 -> AppIcons.Terminal
    1194, 1723 -> AppIcons.Lock
    1883, 8123, 8883 -> AppIcons.House
    2375, 2376 -> AppIcons.Server
    5060, 5061, 5555, 62078 -> AppIcons.Phone
    5666 -> AppIcons.Speed
    5672 -> AppIcons.Send
    5985, 5986, 6000, 7070 -> AppIcons.Computer
    9418 -> AppIcons.Prompt
    9999 -> AppIcons.Settings
    else -> null
}

private fun udpIcon(port: Int): ImageVector? = when (port) {
    67, 68 -> AppIcons.Router
    69 -> AppIcons.Folder
    88 -> AppIcons.Key
    111, 137, 138, 1900, 3702, 5353, 5355 -> AppIcons.Nearby
    123 -> AppIcons.Clock
    161, 162 -> AppIcons.Speed
    500, 1194, 4500, 51820 -> AppIcons.Lock
    514 -> AppIcons.Reports
    520 -> AppIcons.Route
    631 -> AppIcons.Printer
    1434 -> AppIcons.Database
    5060 -> AppIcons.Phone
    else -> null
}

/** A picture for a service of this group. */
val ServiceGroup.icon: ImageVector
    get() = when (this) {
        ServiceGroup.Web, ServiceGroup.Dns -> AppIcons.Dns
        ServiceGroup.Ssh, ServiceGroup.Telnet -> AppIcons.Terminal
        ServiceGroup.Files -> AppIcons.Folder
        ServiceGroup.Database -> AppIcons.Database
        ServiceGroup.Screen -> AppIcons.Computer
        ServiceGroup.Print -> AppIcons.Printer
        ServiceGroup.Media -> AppIcons.Screen
        ServiceGroup.Video -> AppIcons.Camera
        ServiceGroup.Mail -> AppIcons.Mail
    }
