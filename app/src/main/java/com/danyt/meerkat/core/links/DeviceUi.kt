package com.danyt.meerkat.core.links

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.net.DeviceKind
import com.danyt.meerkat.core.net.ServiceGroup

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

/** A picture for a service of this group. */
val ServiceGroup.icon: ImageVector
    get() = when (this) {
        ServiceGroup.Web, ServiceGroup.Dns -> AppIcons.Dns
        ServiceGroup.Ssh, ServiceGroup.Telnet -> AppIcons.Terminal
        ServiceGroup.Files, ServiceGroup.Database -> AppIcons.Server
        ServiceGroup.Screen -> AppIcons.Computer
        ServiceGroup.Print -> AppIcons.Printer
        ServiceGroup.Media -> AppIcons.Screen
        ServiceGroup.Video -> AppIcons.Camera
        ServiceGroup.Mail -> AppIcons.Send
    }
