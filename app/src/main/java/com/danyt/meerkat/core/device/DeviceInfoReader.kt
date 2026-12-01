package com.danyt.meerkat.core.device

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorManager
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.MediaDrm
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.os.Vibrator
import android.os.VibratorManager
import android.telephony.TelephonyManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import java.io.File
import java.net.NetworkInterface
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** About the device and its software. */
data class Overview(
    val manufacturer: String,
    val model: String,
    val codename: String,
    val androidVersion: String,
    val sdk: Int,
    val securityPatch: String?,
    val build: String,
    val kernel: String?,
    val uptimeMillis: Long,
)

/** One group of processor cores that share a top speed, such as the "big" cores. Speeds in MHz. */
data class CoreCluster(val count: Int, val maxMhz: Int?)

/** The chip. [currentMhz] has one entry per core, null where Android does not say. */
data class Processor(
    val chip: String?,
    val chipMaker: String?,
    val hardware: String,
    val abis: List<String>,
    val cores: Int,
    val clusters: List<CoreCluster>,
    val currentMhz: List<Int?>,
)

/** Working memory and storage, in bytes. */
data class Memory(val totalRam: Long, val availableRam: Long, val totalStorage: Long, val freeStorage: Long)

/** The screen. Size in inches is estimated from the pixel density Android reports. */
data class ScreenInfo(
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int,
    val diagonalInches: Double?,
    val refreshRates: List<Float>,
    val hdr: Boolean,
    val wideColor: Boolean,
    val cutouts: List<ScreenCutout> = emptyList(),
)

/**
 * A cutout in the screen, usually for the front camera: a punch hole, a pill, or a notch. Measured as fractions of
 * the screen's width and height, held upright (portrait), from the top left.
 */
data class ScreenCutout(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** What the battery charges from. */
enum class PowerSource { Charger, Usb, Wireless, Dock }

/** The battery. [health] is a BatteryManager.BATTERY_HEALTH_ value; [cycles] needs Android 14. */
data class BatteryInfo(
    val level: Int?,
    val charging: Boolean,
    val plugged: PowerSource?,
    val health: Int?,
    val temperatureC: Double?,
    val voltageMv: Int?,
    val technology: String?,
    val currentMa: Int?,
    val cycles: Int?,
)

/** Which way a camera looks. */
enum class CameraFacing { Front, Back, External }

/** What a lens is for: judged from its focal length on a 35 mm film scale, or a depth sensor by its own report. */
enum class LensKind { UltraWide, Wide, Telephoto, Depth }

/**
 * One camera lens. Phones with several lenses usually show apps one combined ("logical") camera; the lenses
 * behind it are listed here one by one.
 *
 * @property position where the lens sits relative to the main camera, in millimetres (x to the right and y up,
 *   seen from the front), when the device reports it; null otherwise.
 * @property equivalentMm the focal length on a 35 mm film scale, the usual way to compare lenses.
 * @property aperture the widest f-number, such as 1.8.
 * @property sensorMm the sensor's width and height in millimetres.
 * @property monochrome a black-and-white sensor, as some phones pair with a colour one.
 */
data class CameraInfo(
    val id: String,
    val facing: CameraFacing,
    val megapixels: Double?,
    val focalLengths: List<Float>,
    val flash: Boolean,
    val position: Pair<Float, Float>? = null,
    val equivalentMm: Int? = null,
    val kind: LensKind? = null,
    val aperture: Float? = null,
    val stabilized: Boolean = false,
    val autofocus: Boolean = false,
    val sensorMm: Pair<Float, Float>? = null,
    val monochrome: Boolean = false,
)

/** Speakers, microphones, and the vibration motor. */
data class AudioInfo(
    val speakers: Int,
    val earpiece: Boolean,
    val microphones: Int,
    val vibrator: Boolean,
    val vibrationStrength: Boolean,
)

/** Connectors and slots. */
data class PortsInfo(val usbHost: Boolean, val usbAccessory: Boolean, val simSlots: Int?, val esim: Boolean)

/** One sensor. */
data class SensorInfo(val name: String, val vendor: String, val type: String)

/** The radios and what they can do. Null where Android does not say on this version. */
data class Radios(
    val wifi: Boolean,
    val wifi5Ghz: Boolean?,
    val wifi6Ghz: Boolean?,
    val wifi6: Boolean?,
    val wifi7: Boolean?,
    val wifiDirect: Boolean,
    val wifiAware: Boolean,
    val wifiRtt: Boolean,
    val bluetooth: Boolean,
    val bluetoothLe: Boolean,
    val le2mPhy: Boolean?,
    val leCodedPhy: Boolean?,
    val leExtendedAdvertising: Boolean?,
    val nfc: Boolean,
    val uwb: Boolean,
    val telephony: Boolean,
    val esim: Boolean,
    val usbHost: Boolean,
)

/** How the device protects itself. */
data class SecurityInfo(
    val screenLock: Boolean,
    val encrypted: Boolean?,
    val strongBox: Boolean,
    val fingerprint: Boolean,
    val face: Boolean,
    val developerOptions: Boolean,
    val usbDebugging: Boolean,
)

/** Media abilities: DRM level for streaming, and hardware video decoders. */
data class MediaInfo(val widevineLevel: String?, val hardwareDecoders: List<String>)

/** A network interface and its addresses. */
data class InterfaceInfo(val name: String, val addresses: List<String>)

/** Readings that change while the screen is open. */
data class LiveInfo(
    val availableRam: Long,
    val battery: BatteryInfo?,
    val currentMhz: List<Int?>,
    val thermal: Int?,
    val uptimeMillis: Long,
)

/**
 * Everything the app can tell about this device without special permissions.
 *
 * @property cameras every lens, or null until read with [DeviceInfoReader.readCameras] (it takes a moment).
 * @property media video decoders and DRM, or null until read with [DeviceInfoReader.readMedia] (it takes a moment).
 * @property hasFrontCamera whether Android says there is a front camera, known before [cameras] are read.
 * @property hasCamera whether Android says there is any camera, known before [cameras] are read.
 * @property readAt when the quick facts were read, in milliseconds since 1970 UTC.
 */
data class DeviceInfo(
    val overview: Overview,
    val processor: Processor,
    val memory: Memory,
    val screen: ScreenInfo,
    val battery: BatteryInfo?,
    val sensors: List<SensorInfo>,
    val radios: Radios,
    val security: SecurityInfo,
    val interfaces: List<InterfaceInfo>,
    val thermal: Int?,
    val audio: AudioInfo,
    val ports: PortsInfo,
    val hasFrontCamera: Boolean,
    val hasCamera: Boolean,
    val readAt: Long = 0,
    val cameras: List<CameraInfo>? = null,
    val media: MediaInfo? = null,
) {
    /** True once the slower parts, [cameras] and [media], have been read too. */
    val complete: Boolean get() = cameras != null && media != null
}

/**
 * Reads what Android tells any app about the device: model and software, chip, memory, screen, battery,
 * cameras (their specifications only; no camera is opened), sensors, radios, and security settings. Nothing
 * here needs a permission or leaves the device. Identifiers such as the serial number or IMEI are not readable
 * by apps and are not asked for.
 */
class DeviceInfoReader(context: Context) {
    private val app = context.applicationContext
    private val packages = app.packageManager

    /**
     * Reads what is quick to read. Cameras and media are left out (null): read them with [readCameras] and
     * [readMedia] when they are wanted. Call off the main thread.
     */
    fun readBasics(): DeviceInfo = DeviceInfo(
        overview = overview(),
        processor = processor(),
        memory = memory(),
        screen = screen(),
        battery = battery(),
        sensors = sensors(),
        radios = radios(),
        security = security(),
        interfaces = interfaces(),
        thermal = thermal(),
        audio = audio(),
        ports = ports(),
        hasFrontCamera = packages.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT),
        hasCamera = packages.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        readAt = System.currentTimeMillis(),
    )

    /** Reads every camera lens (specifications only; none is opened). Takes a moment: call off the main thread. */
    fun readCameras(): List<CameraInfo> = cameras()

    /** Reads the hardware video decoders and the DRM level. Takes a moment: call off the main thread. */
    fun readMedia(): MediaInfo = media()

    /** Reads the values that change, for refreshing while the screen is open. Quick. */
    fun live(): LiveInfo = LiveInfo(
        availableRam = memoryInfo()?.availMem ?: 0,
        battery = battery(),
        currentMhz = currentSpeeds(Runtime.getRuntime().availableProcessors()),
        thermal = thermal(),
        uptimeMillis = SystemClock.elapsedRealtime(),
    )

    private fun overview() = Overview(
        manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
        model = Build.MODEL,
        codename = Build.DEVICE,
        androidVersion = Build.VERSION.RELEASE,
        sdk = Build.VERSION.SDK_INT,
        securityPatch = Build.VERSION.SECURITY_PATCH.ifEmpty { null },
        build = Build.DISPLAY,
        kernel = System.getProperty("os.version"),
        uptimeMillis = SystemClock.elapsedRealtime(),
    )

    private fun processor(): Processor {
        val cores = Runtime.getRuntime().availableProcessors()
        val max = (0 until cores).map { readMhz(it, "cpuinfo_max_freq") }
        val clusters = max.groupingBy { it }.eachCount().map { (mhz, count) -> CoreCluster(count, mhz) }
            .sortedByDescending { it.maxMhz ?: 0 }
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        return Processor(
            chip = if (modern) Build.SOC_MODEL.takeIf { it != Build.UNKNOWN } else null,
            chipMaker = if (modern) Build.SOC_MANUFACTURER.takeIf { it != Build.UNKNOWN } else null,
            hardware = Build.HARDWARE,
            abis = Build.SUPPORTED_ABIS.toList(),
            cores = cores,
            clusters = clusters,
            currentMhz = currentSpeeds(cores),
        )
    }

    private fun currentSpeeds(cores: Int): List<Int?> = (0 until cores).map { readMhz(it, "scaling_cur_freq") }

    /** A core's speed from the kernel's files, in MHz. Many devices hide these from apps; then null. */
    private fun readMhz(core: Int, file: String): Int? = try {
        File("/sys/devices/system/cpu/cpu$core/cpufreq/$file").readText().trim().toLongOrNull()
            ?.let { (it / KHZ).toInt() }?.takeIf { it > 0 }
    } catch (_: Exception) {
        null
    }

    private fun memoryInfo(): ActivityManager.MemoryInfo? {
        val manager = app.getSystemService(ActivityManager::class.java) ?: return null
        return ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    }

    private fun memory(): Memory {
        val ram = memoryInfo()
        val data = StatFs(Environment.getDataDirectory().path)
        return Memory(
            totalRam = ram?.totalMem ?: 0,
            availableRam = ram?.availMem ?: 0,
            totalStorage = data.totalBytes,
            freeStorage = data.availableBytes,
        )
    }

    @Suppress("DEPRECATION") // The display's real size and modes: the older calls work on every version.
    private fun screen(): ScreenInfo {
        val window = app.getSystemService(WindowManager::class.java)
        val display = window?.defaultDisplay
        val metrics = DisplayMetrics().also { display?.getRealMetrics(it) }
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val diagonal = if (metrics.xdpi > 0 && metrics.ydpi > 0) {
            hypot(width / metrics.xdpi.toDouble(), height / metrics.ydpi.toDouble())
        } else {
            null
        }
        val rates = display?.supportedModes?.map { it.refreshRate }?.distinct()?.sorted().orEmpty()
        val hdr = display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
        val measured = display != null && width > 0 && height > 0
        val cutouts = if (measured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cutout = display!!.cutout
            // Android widens each cutout's box to the screen's edge; its outline (Android 12) gives the hole itself.
            val outline = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) cutout?.cutoutPath else null
            cutout?.boundingRects.orEmpty().map { box ->
                val rect = holeBounds(box, outline, height)
                upright(
                    left = rect.left.toFloat() / width,
                    top = rect.top.toFloat() / height,
                    right = rect.right.toFloat() / width,
                    bottom = rect.bottom.toFloat() / height,
                    rotation = display.rotation,
                )
            }
        } else {
            emptyList()
        }
        return ScreenInfo(
            widthPx = minOf(width, height),
            heightPx = maxOf(width, height),
            densityDpi = metrics.densityDpi,
            diagonalInches = diagonal?.let { (it * 10).roundToInt() / 10.0 },
            refreshRates = rates,
            hdr = hdr,
            wideColor = app.resources.configuration.wideColorGamut,
            cutouts = cutouts,
        )
    }

    /**
     * The hole inside a cutout's [box]: where the [outline] fills it, when known. Without an outline, a box taller
     * than wide that touches the top or bottom edge is taken as a round hole at its far end (a notch is wider).
     */
    private fun holeBounds(box: Rect, outline: Path?, screenHeight: Int): Rect {
        if (outline != null) {
            val region = Region().apply { setPath(outline, Region(box)) }
            if (!region.isEmpty) return region.bounds
        }
        val side = box.width()
        return when {
            box.height() <= side -> box
            box.top <= 0 -> Rect(box.left, box.bottom - side, box.right, box.bottom)
            box.bottom >= screenHeight -> Rect(box.left, box.top, box.right, box.top + side)
            else -> box
        }
    }

    private fun battery(): BatteryInfo? {
        val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> PowerSource.Charger
            BatteryManager.BATTERY_PLUGGED_USB -> PowerSource.Usb
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> PowerSource.Wireless
            BATTERY_PLUGGED_DOCK -> PowerSource.Dock
            else -> null
        }
        val manager = app.getSystemService(BatteryManager::class.java)
        val microAmps = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 }
        } else {
            null
        }
        return BatteryInfo(
            level = if (level >= 0 && scale > 0) level * PERCENT / scale else null,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            plugged = plugged,
            health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1).takeIf { it > 0 },
            temperatureC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                .takeIf { it != Int.MIN_VALUE }?.let { it / TENTHS },
            voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1).takeIf { it > 0 },
            technology = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.ifEmpty { null },
            // Some devices report the current in milliamps already; real phone currents stay below 20 A.
            currentMa = microAmps?.takeIf { it != Int.MIN_VALUE && it != 0 }
                ?.let { if (kotlin.math.abs(it) > MICRO_THRESHOLD) it / MICRO else it },
            cycles = cycles,
        )
    }

    /**
     * Every camera lens, from its specification only; no camera is opened.
     *
     * Android gives apps a list of cameras, but some makers leave lenses out of it while still describing them
     * when asked by number, so the first numbers are tried as well. A combined ("logical") camera is replaced by
     * the lenses behind it where they can be read (Android 9 and newer; Android 9 itself often refuses), and kept
     * otherwise. The same lens found twice is kept once.
     */
    private fun cameras(): List<CameraInfo> {
        val manager = app.getSystemService(CameraManager::class.java) ?: return emptyList()
        val listed = try {
            manager.cameraIdList.toList()
        } catch (_: Exception) {
            return emptyList()
        }
        val traits = LinkedHashMap<String, CameraCharacteristics>()
        fun read(id: String): CameraCharacteristics? = traits[id] ?: try {
            manager.getCameraCharacteristics(id).also { traits[id] = it }
        } catch (_: Exception) {
            // Not a camera, or one this app may not see.
            null
        }
        val found = (listed + (0 until PROBED_IDS).map(Int::toString)).distinct().filter { read(it) != null }
        val ids = found.flatMap { id ->
            val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                traits.getValue(id).physicalCameraIds.filter { read(it) != null }
            } else {
                emptyList()
            }
            physical.ifEmpty { listOf(id) }
        }.distinct()
        val lenses = ids.map { id -> traits.getValue(id).let { camera(id, it) to it.isLogical() } }
        return lenses.filterNot { (lens, logical) ->
            // A combined camera whose lenses could not be named, while those lenses were found on their own.
            logical && lenses.any { (other, otherLogical) ->
                !otherLogical && other.facing == lens.facing &&
                    other.focalLengths.any { focal -> lens.focalLengths.any { abs(it - focal) < SAME_FOCAL_MM } }
            }
        }.map { it.first }.distinctBy { listOf(it.facing, it.megapixels, it.focalLengths, it.sensorMm) }
    }

    /** Whether a camera combines several lenses: it says so, or it lists several focal lengths. */
    private fun CameraCharacteristics.isLogical(): Boolean {
        val capabilities = get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        val logical = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && capabilities?.contains(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA,
        ) == true
        return logical || (get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.size ?: 0) > 1
    }

    private fun camera(id: String, traits: CameraCharacteristics): CameraInfo {
        val facing = when (traits.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> CameraFacing.Front
            CameraCharacteristics.LENS_FACING_BACK -> CameraFacing.Back
            else -> CameraFacing.External
        }
        val pixels = traits.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val focal = traits.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty()
        val sensor = traits.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        // 35 mm equivalent: the focal length scaled by how much smaller the sensor's diagonal is than film's.
        val equivalent = if (sensor != null && focal.isNotEmpty()) {
            val diagonal = hypot(sensor.width.toDouble(), sensor.height.toDouble())
            if (diagonal > 0) (focal.min() * FILM_DIAGONAL_MM / diagonal).roundToInt() else null
        } else {
            null
        }
        val capabilities = traits.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
        // A depth sensor gives distances, not pictures.
        val depthOnly = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT in capabilities &&
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in capabilities
        val kind = if (depthOnly) {
            LensKind.Depth
        } else {
            equivalent?.let {
                when {
                    it < ULTRA_WIDE_BELOW_MM -> LensKind.UltraWide
                    it > TELEPHOTO_ABOVE_MM -> LensKind.Telephoto
                    else -> LensKind.Wide
                }
            }
        }
        val monochrome = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME in capabilities
        // The lens's offset from the main camera (or from the motion sensor), in metres, as the device reports it.
        // Android 13 can say the offset has no known reference, which makes it useless here.
        val unplaced = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            traits.get(CameraCharacteristics.LENS_POSE_REFERENCE) ==
            CameraCharacteristics.LENS_POSE_REFERENCE_UNDEFINED
        val pose = traits.get(CameraCharacteristics.LENS_POSE_TRANSLATION)?.takeUnless { unplaced }
        val stabilization = traits.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        val minFocus = traits.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
        return CameraInfo(
            id = id,
            facing = facing,
            megapixels = pixels?.let { (it.width.toLong() * it.height / MEGA * 10).roundToInt() / 10.0 },
            focalLengths = focal,
            flash = traits.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            position = pose?.takeIf { it.size >= 2 }?.let { it[0] * MM_PER_M to it[1] * MM_PER_M },
            equivalentMm = equivalent,
            kind = kind,
            aperture = traits.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.minOrNull(),
            stabilized = stabilization?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
            autofocus = minFocus != null && minFocus > 0f,
            sensorMm = sensor?.let { it.width to it.height },
            monochrome = monochrome,
        )
    }

    private fun audio(): AudioInfo {
        val manager = app.getSystemService(AudioManager::class.java)
        val outputs = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val inputs = manager?.getDevices(AudioManager.GET_DEVICES_INPUTS).orEmpty()
        // A device with stereo speakers lists one speaker with two channels.
        val speaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val speakers = when {
            speaker == null -> 0
            speaker.channelCounts.any { it >= 2 } -> 2
            else -> 1
        }
        val microphones = inputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            .sumOf { mic -> (mic.channelCounts.maxOrNull() ?: 1).coerceAtLeast(1) }
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            app.getSystemService(Vibrator::class.java)
        }
        return AudioInfo(
            speakers = speakers,
            earpiece = outputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE },
            microphones = microphones,
            vibrator = vibrator?.hasVibrator() == true,
            vibrationStrength = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                vibrator?.hasAmplitudeControl() == true,
        )
    }

    // Feature names are plain strings, so asking for one an older Android does not know simply answers false.
    @SuppressLint("InlinedApi")
    private fun ports(): PortsInfo {
        val telephony = app.getSystemService(TelephonyManager::class.java)
        val slots = when {
            telephony == null || !packages.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) -> null
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> telephony.activeModemCount
            else -> @Suppress("DEPRECATION") telephony.phoneCount
        }
        return PortsInfo(
            usbHost = packages.hasSystemFeature(PackageManager.FEATURE_USB_HOST),
            usbAccessory = packages.hasSystemFeature(PackageManager.FEATURE_USB_ACCESSORY),
            simSlots = slots,
            esim = packages.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC),
        )
    }

    private fun sensors(): List<SensorInfo> {
        val manager = app.getSystemService(SensorManager::class.java) ?: return emptyList()
        return manager.getSensorList(Sensor.TYPE_ALL).map { sensor ->
            SensorInfo(
                name = sensor.name,
                vendor = sensor.vendor,
                type = sensor.stringType.substringAfterLast('.').replace('_', ' '),
            )
        }
    }

    // Feature names are plain strings, so asking for one an older Android does not know simply answers false.
    @SuppressLint("InlinedApi")
    private fun radios(): Radios {
        fun has(feature: String) = packages.hasSystemFeature(feature)
        val wifi = app.getSystemService(WifiManager::class.java)
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        // Low Energy abilities, asked of the adapter on Android 8 and newer; null where Android cannot say.
        val le: Triple<Boolean, Boolean, Boolean>? = try {
            if (adapter != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Triple(
                    adapter.isLe2MPhySupported,
                    adapter.isLeCodedPhySupported,
                    adapter.isLeExtendedAdvertisingSupported,
                )
            } else {
                null
            }
        } catch (_: SecurityException) {
            null
        }
        return Radios(
            wifi = has(PackageManager.FEATURE_WIFI),
            wifi5Ghz = wifi?.is5GHzBandSupported,
            wifi6Ghz = if (modern) wifi?.is6GHzBandSupported else null,
            wifi6 = if (modern) wifi?.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11AX) else null,
            wifi7 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                wifi?.isWifiStandardSupported(ScanResult.WIFI_STANDARD_11BE)
            } else {
                null
            },
            wifiDirect = has(PackageManager.FEATURE_WIFI_DIRECT),
            wifiAware = has(PackageManager.FEATURE_WIFI_AWARE),
            wifiRtt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && has(PackageManager.FEATURE_WIFI_RTT),
            bluetooth = has(PackageManager.FEATURE_BLUETOOTH),
            bluetoothLe = has(PackageManager.FEATURE_BLUETOOTH_LE),
            le2mPhy = le?.first,
            leCodedPhy = le?.second,
            leExtendedAdvertising = le?.third,
            nfc = has(PackageManager.FEATURE_NFC),
            uwb = has(PackageManager.FEATURE_UWB),
            telephony = has(PackageManager.FEATURE_TELEPHONY),
            esim = has(PackageManager.FEATURE_TELEPHONY_EUICC),
            usbHost = has(PackageManager.FEATURE_USB_HOST),
        )
    }

    private fun security(): SecurityInfo {
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        val policy = app.getSystemService(DevicePolicyManager::class.java)
        val encryption = policy?.storageEncryptionStatus
        val resolver = app.contentResolver
        return SecurityInfo(
            screenLock = keyguard?.isDeviceSecure == true,
            encrypted = encryption?.let {
                it == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
                    it == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER ||
                    it == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY
            },
            strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                packages.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE),
            fingerprint = packages.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT),
            face = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                packages.hasSystemFeature(PackageManager.FEATURE_FACE),
            developerOptions = Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1,
            usbDebugging = Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 0) == 1,
        )
    }

    private fun media(): MediaInfo {
        val widevine = try {
            val drm = MediaDrm(WIDEVINE)
            try {
                drm.getPropertyString("securityLevel")
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    drm.close()
                } else {
                    @Suppress("DEPRECATION")
                    drm.release()
                }
            }
        } catch (_: Exception) {
            null
        }
        val decoders = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && isHardware(it) }
                .flatMap { it.supportedTypes.toList() }
                .filter { it.startsWith("video/") }
                .map { it.removePrefix("video/").uppercase() }
                .distinct()
                .sorted()
        } catch (_: Exception) {
            emptyList()
        }
        return MediaInfo(widevine, decoders)
    }

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
        }

    private fun interfaces(): List<InterfaceInfo> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .map { network ->
                InterfaceInfo(
                    name = network.name,
                    addresses = network.inetAddresses.toList().map { it.hostAddress.orEmpty().substringBefore('%') },
                )
            }
            .filter { it.addresses.isNotEmpty() }
    } catch (_: Exception) {
        emptyList()
    }

    private fun thermal(): Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        app.getSystemService(PowerManager::class.java)?.currentThermalStatus
    } else {
        null
    }

    private companion object {
        val WIDEVINE: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
        const val KHZ = 1_000
        const val PERCENT = 100
        const val TENTHS = 10.0
        const val MICRO = 1_000
        const val MICRO_THRESHOLD = 20_000
        const val MEGA = 1_000_000.0

        // BatteryManager.BATTERY_PLUGGED_DOCK, added in Android 14.
        const val BATTERY_PLUGGED_DOCK = 8
        const val FILM_DIAGONAL_MM = 43.27
        const val ULTRA_WIDE_BELOW_MM = 20
        const val TELEPHOTO_ABOVE_MM = 40
        const val MM_PER_M = 1_000f

        /** Camera numbers tried beyond Android's list. Makers that hide lenses use small numbers. */
        const val PROBED_IDS = 64
        const val SAME_FOCAL_MM = 0.05f
    }
}

/** Whether the screen shows a wide colour range. Versions before Android 8 cannot say, and answer false. */
private val Configuration.wideColorGamut: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isScreenWideColorGamut

/**
 * A cutout measured on the screen as it is turned now, as fractions, turned back to the upright (portrait)
 * screen. [rotation] is a Surface.ROTATION_ value.
 */
internal fun upright(left: Float, top: Float, right: Float, bottom: Float, rotation: Int): ScreenCutout =
    when (rotation) {
        // Turned a quarter anticlockwise: the upright top is now on the left.
        Surface.ROTATION_90 -> ScreenCutout(1 - bottom, left, 1 - top, right)
        Surface.ROTATION_180 -> ScreenCutout(1 - right, 1 - bottom, 1 - left, 1 - top)
        // Turned a quarter clockwise: the upright top is now on the right.
        Surface.ROTATION_270 -> ScreenCutout(top, 1 - right, bottom, 1 - left)
        else -> ScreenCutout(left, top, right, bottom)
    }
