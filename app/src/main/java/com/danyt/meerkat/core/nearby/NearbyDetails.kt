package com.danyt.meerkat.core.nearby

import android.content.res.Resources
import androidx.annotation.StringRes
import com.danyt.meerkat.R

// Everything there is to know about one network, device, or cell, for its window in the Nearby tool and the terminal.

/** What is known about one side of something, under the heading [title]. The [facts] are labels and values. */
internal class FactGroup(@param:StringRes val title: Int, val facts: List<Pair<String, String>>)

/**
 * What an access point tells about itself, in groups. Those that would be empty are left out.
 *
 * @param connection this device's own Wi-Fi connection, which may be with another network.
 * @param maker who registered the access point's address, from the downloaded list.
 */
internal fun Resources.wifiDetails(
    network: WifiNetwork,
    connection: WifiConnection?,
    maker: String?,
): List<FactGroup> {
    val extras = network.extras
    val own = connection?.takeIf { it.isOn(network) }
    fun fact(@StringRes label: Int, value: String?) = value?.ifEmpty { null }?.let { getString(label) to it }
    fun speed(mbps: Int?) = mbps?.let { getString(R.string.nearby_mbps, it) }
    val model = listOfNotNull(extras?.model, extras?.modelNumber).distinct().joinToString(" ")
    val device = listOfNotNull(
        // From the downloaded IEEE list: who registered the access point's address block.
        fact(R.string.maker_registered_to, maker),
        fact(R.string.nearby_wifi_brand, extras?.manufacturer),
        fact(R.string.nearby_wifi_model, model),
        fact(R.string.nearby_wifi_device_name, extras?.deviceName),
        fact(R.string.nearby_wifi_chip, extras?.chipVendors.orEmpty().joinToString(", ")),
    )
    // Only once something is known. The device may still be getting an address.
    val ownConnection = listOfNotNull(
        fact(R.string.nearby_wifi_ip, own?.ipAddress),
        fact(R.string.nearby_wifi_link_speed, speed(own?.linkSpeed)),
        fact(R.string.nearby_wifi_tx_speed, speed(own?.txSpeed)),
        fact(R.string.nearby_wifi_rx_speed, speed(own?.rxSpeed)),
    )
    val random = if (isRandomMac(network.bssid)) " " + getString(R.string.nearby_private_address) else ""
    val meters = wifiDistanceMeters(network.dbm, network.frequency)
    val radio = listOfNotNull(
        fact(R.string.nearby_bssid, network.bssid + random),
        fact(R.string.nearby_signal, getString(R.string.nearby_dbm, network.dbm)),
        fact(R.string.nearby_distance, if (meters > 0f) approxDistance(meters) else null),
        fact(R.string.nearby_frequency, getString(R.string.nearby_mhz, network.frequency)),
        fact(R.string.nearby_channel, network.channel?.toString()),
        fact(R.string.nearby_band, band(network.band)),
        fact(R.string.nearby_width, network.channelWidth?.let { getString(R.string.nearby_mhz, it) }),
        fact(R.string.nearby_standard, standard(network)),
        fact(R.string.nearby_wifi_streams, extras?.spatialStreams?.toString()),
        fact(R.string.nearby_wifi_bss_color, extras?.bssColor?.toString()),
        fact(R.string.nearby_wifi_stations, extras?.stations?.toString()),
        fact(R.string.nearby_wifi_load, extras?.channelLoad?.let { getString(R.string.nearby_percent, it) }),
        fact(R.string.nearby_wifi_country, extras?.country),
    )
    val features = listOfNotNull(
        R.string.nearby_wifi_fast_roaming.takeIf { extras?.fastRoaming == true },
        R.string.nearby_wifi_neighbors.takeIf { extras?.neighborReports == true },
        R.string.nearby_wifi_steering.takeIf { extras?.steering == true },
        R.string.nearby_wifi_multi_link.takeIf { extras?.multiLink == true },
        R.string.nearby_passpoint.takeIf { network.passpoint },
    ).joinToString("\n") { getString(it) }
    val security = listOfNotNull(
        // A network often accepts several, so older devices can still join: one per line.
        fact(R.string.nearby_wifi_protocol, securityFull(network.security, separator = "\n")),
        fact(R.string.nearby_wifi_pmf, extras?.frameProtection?.let { frameProtection(it) }),
        fact(R.string.nearby_wifi_features, features),
    )
    return listOf(
        FactGroup(R.string.nearby_wifi_device, device),
        FactGroup(R.string.nearby_wifi_connection, ownConnection),
        FactGroup(R.string.nearby_wifi_radio, radio),
        FactGroup(R.string.nearby_security, security),
    ).filter { it.facts.isNotEmpty() }
}

/**
 * What a Bluetooth device tells about itself, as labels and values.
 *
 * @param maker who registered its address, from the downloaded list.
 * @param lastSeen when it was heard last, in words, where that is worth saying.
 */
internal fun Resources.bluetoothDetails(
    device: BluetoothSighting,
    maker: String?,
    lastSeen: String? = null,
): List<Pair<String, String>> {
    fun fact(@StringRes label: Int, value: String?) = value?.ifEmpty { null }?.let { getString(label) to it }
    val addressType = when (device.addressType) {
        BluetoothAddressType.Public -> R.string.nearby_bt_address_public
        BluetoothAddressType.Random -> R.string.nearby_bt_address_random
        null -> null
    }
    val battery = device.apple?.let { earbudBattery(it) }
        ?: device.battery?.let { getString(R.string.nearby_percent, it) }
    return listOfNotNull(
        fact(R.string.nearby_address, device.address),
        fact(R.string.nearby_bt_address_type, addressType?.let(::getString)),
        fact(R.string.nearby_signal, getString(R.string.nearby_dbm, device.dbm)),
        // Estimated like the distance map: from the signal and, when the device says it, its transmit power.
        fact(R.string.nearby_distance, approxDistance(bluetoothDistanceMeters(device.dbm, device.txPower))),
        fact(R.string.nearby_bt_kind, deviceKind(device)),
        fact(R.string.nearby_bt_type, bluetoothKind(device.kind)),
        fact(R.string.nearby_bt_maker, device.manufacturers.joinToString(", ") { companyName(it) }),
        fact(R.string.maker_registered_to, maker),
        fact(R.string.nearby_bt_battery, battery),
        fact(R.string.nearby_bt_services, device.services.joinToString(", ") { serviceName(it) }),
        fact(
            R.string.nearby_bt_connectable,
            device.connectable?.let { getString(if (it) R.string.nearby_yes else R.string.nearby_no) },
        ),
        fact(R.string.nearby_bt_tx_power, device.txPower?.let { getString(R.string.nearby_dbm, it) }),
        fact(R.string.nearby_last_seen, lastSeen),
        fact(R.string.nearby_bt_apple, device.apple?.let { appleMessages(it) }),
    )
}

/** What the modem tells about a cell, as labels and values. */
internal fun Resources.cellDetails(cell: CellTower): List<Pair<String, String>> {
    val labels = cellLabels(cell.tech)
    fun fact(label: String?, value: String?) = if (label != null && value != null) label to value else null
    fun fact(@StringRes label: Int, value: String?) = fact(getString(label), value)
    val role = if (cell.registered) R.string.nearby_cell_serving_one else R.string.nearby_cell_neighbour_one
    // Measured by the network for the cell in use (GSM, LTE, 5G); other cells have no distance to show.
    val away = cell.distanceMeters()?.let { meters ->
        if (meters == 0) {
            getString(R.string.nearby_under, distance(cell.distanceStepMeters() ?: 0))
        } else {
            approxDistance(meters.toFloat())
        }
    }
    return listOfNotNull(
        fact(R.string.nearby_cell_role, getString(role)),
        fact(R.string.nearby_cell_operator, cell.operator),
        fact(R.string.nearby_cell_plmn, cell.plmn()),
        fact(labels.area, cell.area?.toString()),
        fact(labels.cell, cell.cellId?.toString()),
        fact(labels.code, cell.code?.toString()),
        fact(labels.channel, cell.channel?.toString()),
        fact(R.string.nearby_cell_bands, cell.bands.takeIf { it.isNotEmpty() }?.joinToString(", ")),
        fact(R.string.nearby_width, cell.bandwidthKhz?.let { getString(R.string.nearby_mhz, it / 1000) }),
        fact(R.string.nearby_signal, cell.dbm?.let { getString(R.string.nearby_dbm, it) }),
        fact(
            if (cell.tech == CellTech.Wcdma) "Ec/No" else "RSRQ",
            cell.quality?.let { getString(R.string.nearby_db, it) },
        ),
        fact(if (cell.tech == CellTech.Nr) "SINR" else "RSSNR", cell.snr?.let { getString(R.string.nearby_db, it) }),
        fact(
            R.string.nearby_cell_timing_advance,
            // 5G gives it in microseconds; the others in steps of their own.
            cell.timingAdvance?.let {
                if (cell.tech == CellTech.Nr) getString(R.string.nearby_microseconds, it) else it.toString()
            },
        ),
        fact(R.string.nearby_distance, away),
    )
}
