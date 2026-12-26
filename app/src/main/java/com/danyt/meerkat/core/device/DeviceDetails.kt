package com.danyt.meerkat.core.device

import android.content.Context
import android.content.res.Resources
import android.os.BatteryManager
import android.os.PowerManager
import android.text.format.Formatter
import androidx.annotation.StringRes
import com.danyt.meerkat.R
import kotlin.math.roundToInt

/** The groups that the details of a device are shown in. */
enum class DeviceSection(@get:StringRes val title: Int) {
    Device(R.string.device_section_overview),
    Screen(R.string.device_part_screen),
    Cameras(R.string.device_part_cameras),
    Chip(R.string.device_part_chip),
    Memory(R.string.device_part_memory),
    Storage(R.string.device_part_storage),
    Battery(R.string.device_part_battery),
    Mobile(R.string.device_section_mobile),
    Wireless(R.string.device_part_wireless),
    Sensors(R.string.device_part_sensors),
    Audio(R.string.device_section_audio),
    Ports(R.string.device_section_ports),
    Security(R.string.device_section_security),
    Media(R.string.device_section_media),
    Network(R.string.device_section_network),
    ;

    /** Whether the device has anything to show here. What is read later counts as long as it may have. */
    fun isKnown(info: DeviceInfo): Boolean = when (this) {
        Cameras -> info.cameras?.isNotEmpty() ?: info.hasCamera
        Battery -> info.battery != null
        Mobile -> info.radios.telephony
        Sensors -> info.sensors.isNotEmpty()
        Media -> info.media?.let { it.widevineLevel != null || it.hardwareDecoders.isNotEmpty() } ?: true
        Network -> info.interfaces.isNotEmpty()
        else -> true
    }
}

/** Puts what is known about a device into words, for the screen, for reports, and for the terminal. */
class DeviceDetails(private val context: Context, private val resources: Resources) {
    /**
     * The labels and values of [section]. Empty when the device has nothing to show there.
     *
     * @param live newer readings, for those that change.
     */
    fun rows(
        section: DeviceSection,
        info: DeviceInfo,
        live: LiveInfo? = null,
    ): List<Pair<String, String>> = when (section) {
        DeviceSection.Device -> overviewRows(info, live)
        DeviceSection.Screen -> listOfNotNull(
            row(
                R.string.device_resolution_label,
                resources.getString(R.string.device_resolution, info.screen.widthPx, info.screen.heightPx),
            ),
            info.screen.diagonalInches?.let {
                row(R.string.device_size, resources.getString(R.string.device_inches, it.toString()))
            },
            row(R.string.device_density, resources.getString(R.string.device_dpi, info.screen.densityDpi)),
            refreshText(info.screen.refreshRates)?.let { row(R.string.device_refresh, it) },
            cutoutText(info.screen)?.let { row(R.string.device_cutout, it) },
            row(R.string.device_hdr, yesNo(info.screen.hdr)),
            row(R.string.device_wide_color, yesNo(info.screen.wideColor)),
        )
        DeviceSection.Cameras -> cameraRows(info.cameras.orEmpty())
        DeviceSection.Chip -> chipRows(info, live)
        DeviceSection.Memory -> {
            val available = live?.availableRam ?: info.memory.availableRam
            listOf(
                row(R.string.device_total, size(info.memory.totalRam)),
                row(R.string.device_available, size(available)),
                row(
                    R.string.device_in_use,
                    resources.getString(R.string.tool_percent, usedPercent(info.memory.totalRam, available)),
                ),
            )
        }
        DeviceSection.Storage -> listOf(
            row(R.string.device_total, size(info.memory.totalStorage)),
            row(R.string.device_free, size(info.memory.freeStorage)),
            row(
                R.string.device_in_use,
                resources.getString(
                    R.string.tool_percent,
                    usedPercent(info.memory.totalStorage, info.memory.freeStorage),
                ),
            ),
        )
        DeviceSection.Battery -> batteryRows(live?.battery ?: info.battery)
        DeviceSection.Mobile -> if (info.radios.telephony) {
            listOfNotNull(
                row(R.string.device_mobile, yesNo(true)),
                info.ports.simSlots?.let { row(R.string.device_sim_slots, it.toString()) },
                row(R.string.device_esim_label, yesNo(info.ports.esim)),
            )
        } else {
            emptyList()
        }
        DeviceSection.Wireless -> wirelessRows(info)
        DeviceSection.Sensors -> info.sensors.map { it.type.replaceFirstChar(Char::uppercase) to it.name }
        DeviceSection.Audio -> listOfNotNull(
            row(
                R.string.device_speakers,
                when (info.audio.speakers) {
                    0 -> yesNo(false)
                    1 -> resources.getString(R.string.device_mono)
                    else -> resources.getString(R.string.device_stereo)
                },
            ),
            row(R.string.device_part_earpiece, yesNo(info.audio.earpiece)),
            info.audio.microphones.takeIf { it > 0 }?.let { row(R.string.device_microphones, it.toString()) },
            row(R.string.device_part_vibration, yesNo(info.audio.vibrator)),
            row(R.string.device_vibration_strength, yesNo(info.audio.vibrationStrength))
                .takeIf { info.audio.vibrator },
        )
        DeviceSection.Ports -> listOf(
            row(R.string.device_usb_host, yesNo(info.ports.usbHost)),
            row(R.string.device_usb_accessory, yesNo(info.ports.usbAccessory)),
        )
        DeviceSection.Security -> securityRows(info)
        DeviceSection.Media -> listOfNotNull(
            info.media?.widevineLevel?.let { row(R.string.device_widevine, it) },
            info.media?.hardwareDecoders?.takeIf { it.isNotEmpty() }
                ?.let { row(R.string.device_decoders, it.joinToString(", ")) },
        )
        DeviceSection.Network -> info.interfaces.map { it.name to it.addresses.joinToString("\n") }
    }

    /** Whether there is NFC, for the coil on the drawing. */
    fun nfcRows(info: DeviceInfo): List<Pair<String, String>> = listOf(row(R.string.device_nfc, yesNo(info.radios.nfc)))

    /** The cutout row of the screen's details: its shape and where it is, such as "Punch hole, top centre". */
    private fun cutoutText(screen: ScreenInfo): String? {
        if (screen.cutouts.isEmpty()) return null
        return screen.cutouts.map { cutout ->
            val heightPerWidth = if (screen.widthPx > 0) screen.heightPx.toFloat() / screen.widthPx else 2f
            val width = cutout.right - cutout.left
            val height = (cutout.bottom - cutout.top) * heightPerWidth
            val shape = when {
                cutout.top <= EDGE || cutout.bottom >= 1f - EDGE -> R.string.device_cutout_notch
                width > height * PILL_RATIO -> R.string.device_cutout_pill
                else -> R.string.device_cutout_hole
            }
            val centreX = (cutout.left + cutout.right) / 2
            val across = when {
                centreX < 1f / 3 -> R.string.device_cutout_left
                centreX > 2f / 3 -> R.string.device_cutout_right
                else -> R.string.device_cutout_centre
            }
            val edge = if ((cutout.top + cutout.bottom) / 2 < HALF) {
                R.string.device_cutout_top
            } else {
                R.string.device_cutout_bottom
            }
            resources.getString(
                R.string.device_cutout_value,
                resources.getString(shape),
                resources.getString(edge),
                resources.getString(across),
            )
        }.joinToString("\n")
    }

    private fun overviewRows(info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> {
        val overview = info.overview
        return listOfNotNull(
            row(R.string.device_maker, overview.manufacturer),
            row(R.string.device_model, overview.model),
            row(R.string.device_codename, overview.codename),
            row(
                R.string.device_android,
                resources.getString(R.string.device_android_value, overview.androidVersion, overview.sdk),
            ),
            overview.securityPatch?.let { row(R.string.device_patch, it) },
            row(R.string.device_build, overview.build),
            overview.kernel?.let { row(R.string.device_kernel, it) },
            row(R.string.device_uptime, uptime(live?.uptimeMillis ?: overview.uptimeMillis)),
        )
    }

    private fun securityRows(info: DeviceInfo): List<Pair<String, String>> {
        val security = info.security
        return listOfNotNull(
            row(R.string.device_screen_lock, yesNo(security.screenLock)),
            security.encrypted?.let { row(R.string.device_encrypted, yesNo(it)) },
            row(R.string.device_strongbox, yesNo(security.strongBox)),
            row(R.string.device_fingerprint, yesNo(security.fingerprint)),
            row(R.string.device_face, yesNo(security.face)),
            row(R.string.device_developer, yesNo(security.developerOptions)),
            row(R.string.device_usb_debugging, yesNo(security.usbDebugging)),
        )
    }

    private fun row(label: Int, value: String): Pair<String, String> = resources.getString(label) to value

    private fun yesNo(value: Boolean): String =
        resources.getString(if (value) R.string.device_yes else R.string.device_no)

    /**
     * One row per lens: which way it faces and what it is for, then its figures. Zoom factors are worked out
     * against the main (wide) back lens, like a camera app's 0.5x, 1x, 3x.
     */
    fun cameraRows(cameras: List<CameraInfo>): List<Pair<String, String>> {
        val main = cameras.filter { it.facing == CameraFacing.Back && it.kind == LensKind.Wide }
            .maxByOrNull { it.megapixels ?: 0.0 }?.equivalentMm
        return cameras.map { camera ->
            val facing = resources.getString(
                when (camera.facing) {
                    CameraFacing.Front -> R.string.device_camera_front
                    CameraFacing.Back -> R.string.device_camera_back
                    CameraFacing.External -> R.string.device_camera_external
                },
            )
            val kind = camera.kind?.takeIf { camera.facing == CameraFacing.Back }
                ?.let { resources.getString(it.label) }
            val zoom = camera.equivalentMm
                ?.takeIf { camera.facing == CameraFacing.Back && camera.kind != LensKind.Depth && main != null }
                ?.let { resources.getString(R.string.device_zoom, oneDecimal((it.toDouble() / main!!).roundTo(1))) }
            val details = listOfNotNull(
                camera.megapixels?.let { resources.getString(R.string.device_megapixels, oneDecimal(it)) },
                zoom,
                camera.equivalentMm?.let { resources.getString(R.string.device_equivalent, it) },
                camera.aperture?.let { resources.getString(R.string.device_aperture, oneDecimal(it.toDouble())) },
                resources.getString(R.string.device_monochrome).takeIf { camera.monochrome },
                resources.getString(R.string.device_ois).takeIf { camera.stabilized },
                resources.getString(R.string.device_autofocus).takeIf { camera.autofocus },
                resources.getString(R.string.device_flash).takeIf { camera.flash },
            ).joinToString(" · ")
            listOfNotNull(facing, kind).joinToString(" · ") to details
        }
    }

    private fun chipRows(info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> {
        val processor = info.processor
        val speeds = (live?.currentMhz ?: processor.currentMhz).filterNotNull()
        return listOfNotNull(
            processor.chip?.let { row(R.string.device_chip, it) },
            processor.chipMaker?.let { row(R.string.device_chip_maker, it) },
            row(R.string.device_hardware, processor.hardware),
            row(R.string.device_cores, processor.cores.toString()),
            processor.clusters.takeIf { clusters -> clusters.any { it.maxMhz != null } }?.let { clusters ->
                row(
                    R.string.device_clusters,
                    clusters.joinToString(" · ") { cluster ->
                        resources.getString(R.string.device_cluster, cluster.count, gigahertz(cluster.maxMhz))
                    },
                )
            },
            speeds.takeIf { it.isNotEmpty() }?.let { now ->
                row(R.string.device_speed_now, now.joinToString(" · ") { gigahertz(it) })
            },
            row(R.string.device_abis, processor.abis.joinToString(", ")),
            (live?.thermal ?: info.thermal)?.let {
                row(R.string.device_thermal, resources.getString(thermalLabel(it)))
            },
        )
    }

    private fun batteryRows(battery: BatteryInfo?): List<Pair<String, String>> {
        if (battery == null) return emptyList()
        return listOfNotNull(
            battery.level?.let {
                row(R.string.device_level, resources.getString(R.string.tool_percent, it.toString()))
            },
            row(
                R.string.device_charging,
                if (battery.charging) {
                    battery.plugged?.let {
                        resources.getString(R.string.device_charging_from, resources.getString(it.label))
                    } ?: yesNo(true)
                } else {
                    yesNo(false)
                },
            ),
            battery.health?.let { row(R.string.device_health, resources.getString(healthLabel(it))) },
            battery.temperatureC?.let {
                row(R.string.device_temperature, resources.getString(R.string.device_celsius, oneDecimal(it)))
            },
            battery.voltageMv?.let {
                row(R.string.device_voltage, resources.getString(R.string.device_volts, "%.2f".format(it / MILLI)))
            },
            battery.currentMa?.let { row(R.string.device_current, resources.getString(R.string.device_milliamps, it)) },
            battery.technology?.let { row(R.string.device_technology, it) },
            battery.cycles?.let { row(R.string.device_cycles, it.toString()) },
        )
    }

    private fun wirelessRows(info: DeviceInfo): List<Pair<String, String>> {
        val radios = info.radios
        return listOfNotNull(
            row(R.string.device_wifi, yesNo(radios.wifi)),
            radios.wifi5Ghz?.let { row(R.string.device_wifi_5, yesNo(it)) },
            radios.wifi6Ghz?.let { row(R.string.device_wifi_6ghz, yesNo(it)) },
            radios.wifi6?.let { row(R.string.device_wifi_6, yesNo(it)) },
            radios.wifi7?.let { row(R.string.device_wifi_7, yesNo(it)) },
            row(R.string.device_wifi_direct, yesNo(radios.wifiDirect)),
            row(R.string.device_wifi_aware, yesNo(radios.wifiAware)),
            row(R.string.device_wifi_rtt, yesNo(radios.wifiRtt)),
            row(R.string.device_bluetooth, yesNo(radios.bluetooth)),
            row(R.string.device_bluetooth_le, yesNo(radios.bluetoothLe)),
            radios.le2mPhy?.let { row(R.string.device_le_2m, yesNo(it)) },
            radios.leCodedPhy?.let { row(R.string.device_le_coded, yesNo(it)) },
            radios.leExtendedAdvertising?.let { row(R.string.device_le_extended, yesNo(it)) },
            row(R.string.device_nfc, yesNo(radios.nfc)),
            row(R.string.device_uwb, yesNo(radios.uwb)),
        )
    }

    /** The refresh rates of a screen, such as "1–120 Hz". Null when Android names none. */
    fun refreshText(rates: List<Float>): String? {
        if (rates.isEmpty()) return null
        val low = rates.min().toInt()
        val high = rates.max().toInt()
        return if (low == high) {
            resources.getString(R.string.device_hertz, high)
        } else {
            resources.getString(R.string.device_hertz_range, low, high)
        }
    }

    private fun gigahertz(mhz: Int?): String = if (mhz == null) {
        resources.getString(R.string.tool_none)
    } else {
        resources.getString(R.string.device_ghz, "%.2f".format(mhz / MHZ_PER_GHZ))
    }

    private fun uptime(millis: Long): String {
        val minutes = millis / MILLIS_PER_MINUTE
        val days = minutes / MINUTES_PER_DAY
        val hours = minutes % MINUTES_PER_DAY / MINUTES_PER_HOUR
        return if (days > 0) {
            resources.getString(R.string.device_uptime_days, days, hours)
        } else {
            resources.getString(R.string.device_uptime_hours, hours, minutes % MINUTES_PER_HOUR)
        }
    }

    /** A size such as "12 GB". */
    fun size(bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

    private fun usedPercent(total: Long, free: Long): String =
        if (total <= 0) "0" else ((total - free) * PERCENT / total).toInt().toString()
}

private val LensKind.label: Int
    get() = when (this) {
        LensKind.UltraWide -> R.string.device_lens_ultrawide
        LensKind.Wide -> R.string.device_lens_wide
        LensKind.Telephoto -> R.string.device_lens_telephoto
        LensKind.Depth -> R.string.device_lens_depth
    }

/** The highest Wi-Fi generation the device supports, as a label, or null when Android does not say. */
@StringRes
fun wifiGeneration(info: DeviceInfo): Int? = when {
    info.radios.wifi7 == true -> R.string.device_wifi_gen_7
    info.radios.wifi6Ghz == true -> R.string.device_wifi_gen_6e
    info.radios.wifi6 == true -> R.string.device_wifi_gen_6
    else -> null
}

private val PowerSource.label: Int
    get() = when (this) {
        PowerSource.Charger -> R.string.device_power_charger
        PowerSource.Usb -> R.string.device_power_usb
        PowerSource.Wireless -> R.string.device_power_wireless
        PowerSource.Dock -> R.string.device_power_dock
    }

private fun healthLabel(health: Int): Int = when (health) {
    BatteryManager.BATTERY_HEALTH_GOOD -> R.string.device_health_good
    BatteryManager.BATTERY_HEALTH_OVERHEAT -> R.string.device_health_overheat
    BatteryManager.BATTERY_HEALTH_DEAD -> R.string.device_health_dead
    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> R.string.device_health_over_voltage
    BatteryManager.BATTERY_HEALTH_COLD -> R.string.device_health_cold
    else -> R.string.device_health_unknown
}

private fun thermalLabel(status: Int): Int = when (status) {
    PowerManager.THERMAL_STATUS_NONE -> R.string.device_thermal_none
    PowerManager.THERMAL_STATUS_LIGHT -> R.string.device_thermal_light
    PowerManager.THERMAL_STATUS_MODERATE -> R.string.device_thermal_moderate
    PowerManager.THERMAL_STATUS_SEVERE -> R.string.device_thermal_severe
    else -> R.string.device_thermal_critical
}

/** [value] with one decimal, or none where that would be a zero. */
fun oneDecimal(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(value)

private fun Double.roundTo(decimals: Int): Double {
    var factor = 1.0
    repeat(decimals) { factor *= 10 }
    return (this * factor).roundToInt() / factor
}

private const val PERCENT = 100

/** How close to the screen's edge a cutout must reach to count as a notch. */
private const val EDGE = 0.002f

/** How much wider than tall a hole is to count as a pill (two lenses side by side). */
private const val PILL_RATIO = 1.5f
private const val HALF = 0.5f
private const val MILLI = 1_000.0
private const val MHZ_PER_GHZ = 1_000.0
private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 1_440L
