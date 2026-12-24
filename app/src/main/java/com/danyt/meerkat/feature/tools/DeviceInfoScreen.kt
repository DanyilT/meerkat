package com.danyt.meerkat.feature.tools

import android.content.res.Resources
import android.os.BatteryManager
import android.os.PowerManager
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ChoiceChips
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HeaderIconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.device.BatteryInfo
import com.danyt.meerkat.core.device.CameraFacing
import com.danyt.meerkat.core.device.CameraInfo
import com.danyt.meerkat.core.device.DeviceInfo
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.device.LensKind
import com.danyt.meerkat.core.device.LiveInfo
import com.danyt.meerkat.core.device.PowerSource
import com.danyt.meerkat.core.device.ScreenCutout
import com.danyt.meerkat.core.device.ScreenInfo
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.settings.SettingsRepository
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceInfoViewModel(
    private val reader: DeviceInfoReader,
    private val settingsRepository: SettingsRepository,
    reportStore: ReportStore,
) : ReportingViewModel(reportStore) {
    private val _info = MutableStateFlow<DeviceInfo?>(null)

    /** What is known about the device: the quick facts, then cameras and media once they are asked for. */
    val info: StateFlow<DeviceInfo?> = _info.asStateFlow()

    private val basics = viewModelScope.async(Dispatchers.IO) { reader.readBasics() }

    /** The slower parts already asked for, so each is read once. */
    private val asked = mutableSetOf<DeviceDetail>()

    private val _live = MutableStateFlow<LiveInfo?>(null)

    /** Values that change (battery, memory, clock speeds), refreshed while the screen is in front. */
    val live: StateFlow<LiveInfo?> = _live.asStateFlow()

    /** Whether the drawing of the phone is folded away; remembered. */
    val folded: StateFlow<Boolean> = settingsRepository.settings
        .map { VISUAL_SECTION in it.foldedSections }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        viewModelScope.launch {
            val read = basics.await()
            _info.update { it ?: read }
        }
    }

    /** Reads [details] that have not been read yet, in the background, and adds them to [info]. */
    fun need(vararg details: DeviceDetail) {
        details.filter { asked.add(it) }.forEach { detail ->
            viewModelScope.launch {
                val read = basics.await()
                when (detail) {
                    DeviceDetail.Cameras -> {
                        val cameras = withContext(Dispatchers.IO) { reader.readCameras() }
                        _info.update { (it ?: read).copy(cameras = cameras) }
                    }
                    DeviceDetail.Media -> {
                        val media = withContext(Dispatchers.IO) { reader.readMedia() }
                        _info.update { (it ?: read).copy(media = media) }
                    }
                }
            }
        }
    }

    fun setFolded(folded: Boolean) {
        viewModelScope.launch { settingsRepository.setSectionFolded(VISUAL_SECTION, folded) }
    }

    /** Refreshes [live] every few seconds until cancelled. Call while the screen is in front. */
    suspend fun watch() {
        while (true) {
            _live.value = withContext(Dispatchers.IO) { reader.live() }
            delay(REFRESH_MILLIS)
        }
    }

    private companion object {
        const val REFRESH_MILLIS = 2_000L
        const val VISUAL_SECTION = "tools.device.visual"
    }
}

/** The parts of the device info that take a moment to read, read only when wanted. */
enum class DeviceDetail { Cameras, Media }

/** The groups of details, each shown on its own or all together. */
enum class DeviceSection {
    Device, Screen, Cameras, Chip, Memory, Storage, Battery, Mobile, Wireless, Sensors, Audio, Ports, Security,
    Media, Network,
}

/**
 * Device info: a drawn phone the user slides through layer by layer (front, board, battery, back), with the
 * details of the part they tap, and every detail below, filtered by section.
 */
@Composable
fun DeviceInfoScreen(
    viewModel: DeviceInfoViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
) {
    val info by viewModel.info.collectAsStateWithLifecycle()
    val live by viewModel.live.collectAsStateWithLifecycle()
    val folded by viewModel.folded.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.watch() } }
    val animate = AppTheme.animationsEnabled
    val scope = rememberCoroutineScope()
    // How deep into the phone the view is: 0 front, 1 board, 2 battery, 3 back. Kept as a whole layer when saved.
    var savedLayer by rememberSaveable { mutableStateOf(PhoneLayer.Front.ordinal) }
    val depth = remember { Animatable(savedLayer.toFloat()) }
    var selected by rememberSaveable { mutableStateOf<PhonePart?>(null) }
    // The section shown below the drawing: a section's name, ALL_SECTIONS, or null for none. None is shown at
    // first, so opening the screen does not lay out every detail.
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val goTo = { layer: Int ->
        savedLayer = layer
        scope.launch {
            if (animate) depth.animateTo(layer.toFloat(), tween(SETTLE_MILLIS)) else depth.snapTo(layer.toFloat())
        }
    }

    // The slower parts are read only when wanted: the cameras once the view nears the back of the phone or a camera
    // is picked, the media details for their section, and everything for a report.
    LaunchedEffect(Unit) {
        snapshotFlow { depth.value >= CAMERA_DEPTH }.first { it }
        viewModel.need(DeviceDetail.Cameras)
    }
    LaunchedEffect(selected) {
        if (selected == PhonePart.FrontCamera || selected == PhonePart.BackCameras) {
            viewModel.need(DeviceDetail.Cameras)
        }
    }
    LaunchedEffect(shown) {
        when (shown) {
            ALL_SECTIONS -> viewModel.need(DeviceDetail.Cameras, DeviceDetail.Media)
            DeviceSection.Cameras.name -> viewModel.need(DeviceDetail.Cameras)
            DeviceSection.Media.name -> viewModel.need(DeviceDetail.Media)
        }
    }

    val intro = rememberIntro(intros, IntroKeys.DEVICE)
    var showReport by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    // Every detail, worked out only while the report sheet is open.
    // Built from the values read when the screen opened, not the live ones, so the same device gives the same
    // report (and a second save is spotted as a copy).
    val reportRows = info?.takeIf { showReport && it.complete }?.let { device ->
        DeviceSection.entries.filter { hasDetails(it, device) }.flatMap { section ->
            val title = stringResource(section.title)
            sectionRows(section, device, live = null).map { (label, value) -> listOf(title, label, value) }
        }
    }.orEmpty()
    val reportTitle = info?.overview?.let { "${it.manufacturer} ${it.model}" }.orEmpty()
    AppScaffold(
        title = stringResource(R.string.tool_device_title),
        onTitleClick = onBack,
        actions = {
            ToolActions(
                intro = intro,
                hasReport = info != null,
                onReport = {
                    viewModel.need(DeviceDetail.Cameras, DeviceDetail.Media)
                    showReport = true
                },
            )
        },
    ) {
        val device = info
        if (device == null) {
            item(key = "loading") { LoadingIndicator(Modifier.fillParentMaxWidth().padding(top = 80.dp)) }
            return@AppScaffold
        }
        item(key = "visual-header") {
            Row(ToolInset.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = listOf(device.overview.manufacturer, device.overview.model).joinToString(" "),
                    style = AppTheme.typography.headline,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.colors.label,
                    modifier = Modifier.weight(1f),
                )
                HeaderIconButton(
                    icon = if (folded) AppIcons.ChevronDown else AppIcons.ChevronUp,
                    contentDescription = stringResource(
                        if (folded) R.string.action_expand else R.string.action_collapse,
                    ),
                    onClick = { viewModel.setFolded(!folded) },
                )
            }
        }
        item(key = "visual") {
            AnimatedVisibility(
                visible = !folded,
                enter = if (animate) expandVertically() + fadeIn() else fadeIn(tween(0)),
                exit = if (animate) shrinkVertically() + fadeOut() else fadeOut(tween(0)),
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhoneVisual(
                            depth = { depth.value },
                            model = phoneModel(device, live),
                            selected = selected,
                            aspect = device.screen.heightPx.toFloat() / device.screen.widthPx.coerceAtLeast(1),
                            onSelect = { part -> selected = part },
                            modifier = Modifier.weight(1f),
                        )
                        LayerSlider(
                            labels = PhoneLayer.entries.map { stringResource(it.label) },
                            value = { depth.value },
                            onDrag = { value -> scope.launch { depth.snapTo(value) } },
                            onRelease = { goTo(depth.value.roundToInt()) },
                            onPick = { layer -> goTo(layer) },
                        )
                    }
                    Text(
                        text = stringResource(R.string.device_tap_hint),
                        style = AppTheme.typography.caption,
                        color = AppTheme.colors.secondaryLabel,
                        modifier = ToolInset.padding(top = 8.dp, bottom = 18.dp),
                    )
                    selected?.let { part ->
                        val rows = partRows(part, device, live)
                        GroupedSection(
                            header = stringResource(part.title),
                            headerAction = {
                                HeaderIconButton(
                                    icon = AppIcons.Close,
                                    contentDescription = stringResource(R.string.device_clear_selection),
                                    onClick = { selected = null },
                                )
                            },
                        ) {
                            when {
                                waiting(part, device) -> Waiting()
                                rows.isEmpty() -> GroupedRow(stringResource(R.string.device_part_unknown))
                                else -> DetailRows(rows)
                            }
                        }
                    }
                }
            }
        }
        val sections = DeviceSection.entries.filter { hasDetails(it, device) }
        item(key = "filter") {
            val options = listOf(ALL_SECTIONS) + sections.map { it.name }
            ChoiceChips(
                options = options.map { key ->
                    sections.firstOrNull { it.name == key }?.let { stringResource(it.title) }
                        ?: stringResource(R.string.device_all)
                },
                selectedIndex = options.indexOf(shown),
                // Tapping the chosen pill again hides the details.
                onSelected = { index -> shown = options[index].takeUnless { it == shown } },
                modifier = ToolInset.padding(bottom = 18.dp),
            )
        }
        sections.filter { shown == ALL_SECTIONS || it.name == shown }.forEach { section ->
            item(key = "section-${section.name}") {
                GroupedSection(
                    header = stringResource(section.title),
                    footer = when (section) {
                        DeviceSection.Security -> stringResource(R.string.device_security_footer)
                        DeviceSection.Cameras -> stringResource(R.string.device_cameras_footer)
                        else -> null
                    },
                ) {
                    if (waiting(section, device)) Waiting() else DetailRows(sectionRows(section, device, live))
                }
            }
        }
    }

    ToolReport(
        // After Android closes the app in the background the sheet's state comes back, but not the result.
        visible = showReport && info?.complete == true,
        viewModel = viewModel,
        report = { deviceReport(resources, reportTitle, info?.readAt ?: 0, reportRows) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_device_title)) {
        InfoText(stringResource(R.string.intro_device_what))
        InfoText(stringResource(R.string.intro_device_how))
        InfoText(stringResource(R.string.intro_device_limits))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_device_privacy))
    }
}

/** Label and value rows; a long press copies the value. */
@Composable
private fun DetailRows(rows: List<Pair<String, String>>) {
    val copy = rememberCopyText()
    rows.forEach { (label, value) ->
        GroupedRow(title = label, subtitle = value, onLongClick = { copy(value) })
    }
}

private val PhoneLayer.label: Int
    get() = when (this) {
        PhoneLayer.Front -> R.string.device_layer_front
        PhoneLayer.Board -> R.string.device_layer_board
        PhoneLayer.Battery -> R.string.device_layer_battery
        PhoneLayer.Back -> R.string.device_layer_back
    }

private val PhonePart.title: Int
    get() = when (this) {
        PhonePart.Screen -> R.string.device_part_screen
        PhonePart.FrontCamera -> R.string.device_part_front_camera
        PhonePart.BackCameras -> R.string.device_part_cameras
        PhonePart.Earpiece -> R.string.device_part_earpiece
        PhonePart.Chip -> R.string.device_part_chip
        PhonePart.Memory -> R.string.device_part_memory
        PhonePart.Storage -> R.string.device_part_storage
        PhonePart.Modem -> R.string.device_part_modem
        PhonePart.Wireless -> R.string.device_part_wireless
        PhonePart.Sensors -> R.string.device_part_sensors
        PhonePart.Vibration -> R.string.device_part_vibration
        PhonePart.Speaker -> R.string.device_part_speaker
        PhonePart.Usb -> R.string.device_part_usb
        PhonePart.SimTray -> R.string.device_part_sim
        PhonePart.Battery -> R.string.device_part_battery
        PhonePart.Nfc -> R.string.device_nfc
        PhonePart.Network -> R.string.device_section_network
    }

private val DeviceSection.title: Int
    get() = when (this) {
        DeviceSection.Device -> R.string.device_section_overview
        DeviceSection.Screen -> R.string.device_part_screen
        DeviceSection.Cameras -> R.string.device_part_cameras
        DeviceSection.Chip -> R.string.device_part_chip
        DeviceSection.Memory -> R.string.device_part_memory
        DeviceSection.Storage -> R.string.device_part_storage
        DeviceSection.Battery -> R.string.device_part_battery
        DeviceSection.Mobile -> R.string.device_section_mobile
        DeviceSection.Wireless -> R.string.device_part_wireless
        DeviceSection.Sensors -> R.string.device_part_sensors
        DeviceSection.Audio -> R.string.device_section_audio
        DeviceSection.Ports -> R.string.device_section_ports
        DeviceSection.Security -> R.string.device_section_security
        DeviceSection.Media -> R.string.device_section_media
        DeviceSection.Network -> R.string.device_section_network
    }

/** The drawing's labels and parts, from what is known about the device. */
@Composable
private fun phoneModel(info: DeviceInfo, live: LiveInfo?): PhoneModel {
    val context = LocalContext.current
    val battery = live?.battery ?: info.battery
    val back = info.cameras.orEmpty().filter { it.facing == CameraFacing.Back }
    val radios = info.radios
    val labels = buildMap {
        put(
            PhonePart.Screen,
            listOfNotNull(
                info.screen.diagonalInches?.let { stringResource(R.string.device_inches, it.toString()) },
                stringResource(R.string.device_resolution, info.screen.widthPx, info.screen.heightPx),
                refreshText(info.screen.refreshRates),
            ).joinToString("\n"),
        )
        if (back.isNotEmpty()) {
            val best = back.mapNotNull { it.megapixels }.maxOrNull()
            put(
                PhonePart.BackCameras,
                listOfNotNull(
                    pluralStringResource(R.plurals.device_lenses, back.size, back.size),
                    best?.let { stringResource(R.string.device_megapixels, formatOne(it)) },
                ).joinToString(" · "),
            )
        }
        put(
            PhonePart.Chip,
            listOfNotNull(
                info.processor.chip ?: info.processor.hardware,
                pluralStringResource(R.plurals.device_cores, info.processor.cores, info.processor.cores),
            ).joinToString("\n"),
        )
        put(PhonePart.Memory, stringResource(R.string.device_ram_short, size(context, info.memory.totalRam)))
        put(PhonePart.Storage, stringResource(R.string.device_storage_short, size(context, info.memory.totalStorage)))
        val level = battery?.level
        put(
            PhonePart.Battery,
            if (level != null) {
                listOfNotNull(
                    stringResource(R.string.tool_percent, level.toString()),
                    battery.temperatureC?.let { stringResource(R.string.device_celsius, formatOne(it)) },
                ).joinToString("\n")
            } else {
                stringResource(R.string.device_part_battery)
            },
        )
        if (radios.telephony) {
            put(
                PhonePart.Modem,
                listOfNotNull(
                    stringResource(R.string.device_part_modem),
                    stringResource(R.string.device_esim).takeIf { radios.esim },
                ).joinToString("\n"),
            )
        }
        put(
            PhonePart.Wireless,
            listOfNotNull(
                wifiGeneration(info)?.let { stringResource(it) }
                    ?: stringResource(R.string.device_wifi).takeIf { radios.wifi },
                stringResource(R.string.device_bluetooth_short).takeIf { radios.bluetooth },
                stringResource(R.string.device_uwb).takeIf { radios.uwb },
            ).joinToString(" · "),
        )
        put(
            PhonePart.Sensors,
            pluralStringResource(R.plurals.device_sensors, info.sensors.size, info.sensors.size),
        )
        if (radios.nfc) put(PhonePart.Nfc, stringResource(R.string.device_nfc))
        if (info.interfaces.isNotEmpty()) {
            put(
                PhonePart.Network,
                pluralStringResource(R.plurals.device_interfaces, info.interfaces.size, info.interfaces.size),
            )
        }
        if (info.audio.vibrator) put(PhonePart.Vibration, stringResource(R.string.device_part_vibration))
        if (info.audio.speakers > 0) {
            put(
                PhonePart.Speaker,
                stringResource(if (info.audio.speakers > 1) R.string.device_stereo else R.string.device_part_speaker),
            )
        }
    }
    return PhoneModel(
        labels = labels,
        batteryLevel = battery?.level?.let { it / PERCENT },
        lenses = lensSpots(back),
        hasFrontCamera = info.cameras?.any { it.facing == CameraFacing.Front } ?: info.hasFrontCamera,
        frontCameras = info.screen.cutouts.map { drawnCutout(it, info.screen) },
        flash = back.any { it.flash },
        hasEarpiece = info.audio.earpiece,
        hasSpeaker = info.audio.speakers > 0,
        hasSimTray = info.ports.simSlots?.let { it > 0 } == true,
        hasUsb = true,
        hasVibration = info.audio.vibrator,
        hasNfc = radios.nfc,
        description = stringResource(R.string.device_phone_description),
    )
}

/**
 * A screen cutout as drawn on the phone: in its real place, but at least a tappable size (a real punch hole is
 * only a few pixels across on the drawing). Fractions of the screen.
 */
private fun drawnCutout(cutout: ScreenCutout, screen: ScreenInfo): Rect {
    val heightPerWidth = if (screen.widthPx > 0) screen.heightPx.toFloat() / screen.widthPx else 2f
    val width = cutout.right - cutout.left
    val height = cutout.bottom - cutout.top
    // Measured in screen widths, so both sides compare.
    val smallest = minOf(width, height * heightPerWidth).coerceAtLeast(0.001f)
    val grow = (MIN_DRAWN_CUTOUT / smallest).coerceAtLeast(1f)
    val drawnWidth = (width * grow).coerceAtMost(1f)
    val drawnHeight = (height * grow).coerceAtMost(1f)
    val centreX = (cutout.left + cutout.right) / 2
    val centreY = (cutout.top + cutout.bottom) / 2
    val left = (centreX - drawnWidth / 2).coerceIn(0f, 1f - drawnWidth)
    // A notch keeps touching the edge it hangs from.
    val top = (centreY - drawnHeight / 2).coerceIn(0f, 1f - drawnHeight)
    return Rect(left, top, left + drawnWidth, top + drawnHeight)
}

/** The cutout row of the screen's details: its shape and where it is, such as "Punch hole, top centre". */
@Composable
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
        stringResource(
            R.string.device_cutout_value,
            stringResource(shape),
            stringResource(edge),
            stringResource(across),
        )
    }.joinToString("\n")
}

/**
 * Where the back lenses go on the drawn camera module. When the device reports where each lens sits, they are
 * placed that way, seen from the back (left and right swap); otherwise in a plain grid, two to a row.
 */
private fun lensSpots(lenses: List<CameraInfo>): List<LensSpot> {
    val positions = lenses.map { it.position }
    if (lenses.size > 1 && positions.all { it != null }) {
        // Seen from the back, a lens on the right (from the front) is on the left; y grows downwards.
        val points = positions.map { -it!!.first to -it.second }
        val (minX, maxX) = points.minOf { it.first } to points.maxOf { it.first }
        val (minY, maxY) = points.minOf { it.second } to points.maxOf { it.second }
        val spread = maxOf(maxX - minX, maxY - minY)
        if (spread > MIN_LENS_SPREAD_MM) {
            return points.map { (x, y) ->
                LensSpot(
                    x = if (maxX - minX > MIN_LENS_SPREAD_MM) (x - minX) / (maxX - minX) else 0.5f,
                    y = if (maxY - minY > MIN_LENS_SPREAD_MM) (y - minY) / (maxY - minY) else 0.5f,
                )
            }
        }
    }
    val rows = (lenses.size + 1) / 2
    return lenses.indices.map { index ->
        val inRow = if (index / 2 == rows - 1 && lenses.size % 2 == 1) 1 else 2
        LensSpot(
            x = if (inRow == 1) 0.5f else (index % 2).toFloat(),
            y = if (rows == 1) 0.5f else (index / 2).toFloat() / (rows - 1),
        )
    }
}

/** A part or section whose details are still being read. */
@Composable
private fun Waiting() {
    LoadingIndicator(Modifier.fillMaxWidth().padding(vertical = 20.dp))
}

/** Whether [section] waits for details that are still being read. */
private fun waiting(section: DeviceSection, info: DeviceInfo): Boolean = when (section) {
    DeviceSection.Cameras -> info.cameras == null
    DeviceSection.Media -> info.media == null
    else -> false
}

/** Whether [part] waits for details that are still being read. */
private fun waiting(part: PhonePart, info: DeviceInfo): Boolean =
    (part == PhonePart.FrontCamera || part == PhonePart.BackCameras) && info.cameras == null

/** Whether the device has anything to show in [section]. Sections read later count as long as they may. */
private fun hasDetails(section: DeviceSection, info: DeviceInfo): Boolean = when (section) {
    DeviceSection.Cameras -> info.cameras?.isNotEmpty() ?: info.hasCamera
    DeviceSection.Battery -> info.battery != null
    DeviceSection.Mobile -> info.radios.telephony
    DeviceSection.Sensors -> info.sensors.isNotEmpty()
    DeviceSection.Media -> info.media?.let { it.widevineLevel != null || it.hardwareDecoders.isNotEmpty() } ?: true
    DeviceSection.Network -> info.interfaces.isNotEmpty()
    else -> true
}

/** The details of one tapped part. */
@Composable
private fun partRows(part: PhonePart, info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> = when (part) {
    PhonePart.Screen -> sectionRows(DeviceSection.Screen, info, live)
    PhonePart.FrontCamera -> cameraRows(info.cameras.orEmpty().filter { it.facing == CameraFacing.Front })
    PhonePart.BackCameras -> cameraRows(info.cameras.orEmpty().filter { it.facing != CameraFacing.Front })
    PhonePart.Earpiece, PhonePart.Speaker, PhonePart.Vibration -> sectionRows(DeviceSection.Audio, info, live)
    PhonePart.Chip -> sectionRows(DeviceSection.Chip, info, live)
    PhonePart.Memory -> sectionRows(DeviceSection.Memory, info, live)
    PhonePart.Storage -> sectionRows(DeviceSection.Storage, info, live)
    PhonePart.Modem, PhonePart.SimTray -> sectionRows(DeviceSection.Mobile, info, live)
    PhonePart.Wireless -> sectionRows(DeviceSection.Wireless, info, live)
    PhonePart.Nfc -> listOf(row(R.string.device_nfc, yesNo(info.radios.nfc)))
    PhonePart.Network -> sectionRows(DeviceSection.Network, info, live)
    PhonePart.Sensors -> sectionRows(DeviceSection.Sensors, info, live)
    PhonePart.Usb -> sectionRows(DeviceSection.Ports, info, live)
    PhonePart.Battery -> sectionRows(DeviceSection.Battery, info, live)
}

/** The rows of one section of details. Empty when the device has nothing to show there. */
@Composable
private fun sectionRows(section: DeviceSection, info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> {
    val context = LocalContext.current
    return when (section) {
        DeviceSection.Device -> overviewRows(info, live)
        DeviceSection.Screen -> listOfNotNull(
            row(
                R.string.device_resolution_label,
                stringResource(R.string.device_resolution, info.screen.widthPx, info.screen.heightPx),
            ),
            info.screen.diagonalInches?.let {
                row(R.string.device_size, stringResource(R.string.device_inches, it.toString()))
            },
            row(R.string.device_density, stringResource(R.string.device_dpi, info.screen.densityDpi)),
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
                row(R.string.device_total, size(context, info.memory.totalRam)),
                row(R.string.device_available, size(context, available)),
                row(
                    R.string.device_in_use,
                    stringResource(R.string.tool_percent, usedPercent(info.memory.totalRam, available)),
                ),
            )
        }
        DeviceSection.Storage -> listOf(
            row(R.string.device_total, size(context, info.memory.totalStorage)),
            row(R.string.device_free, size(context, info.memory.freeStorage)),
            row(
                R.string.device_in_use,
                stringResource(R.string.tool_percent, usedPercent(info.memory.totalStorage, info.memory.freeStorage)),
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
                    1 -> stringResource(R.string.device_mono)
                    else -> stringResource(R.string.device_stereo)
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
}

@Composable
private fun overviewRows(info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> {
    val overview = info.overview
    return listOfNotNull(
        row(R.string.device_maker, overview.manufacturer),
        row(R.string.device_model, overview.model),
        row(R.string.device_codename, overview.codename),
        row(
            R.string.device_android,
            stringResource(R.string.device_android_value, overview.androidVersion, overview.sdk),
        ),
        overview.securityPatch?.let { row(R.string.device_patch, it) },
        row(R.string.device_build, overview.build),
        overview.kernel?.let { row(R.string.device_kernel, it) },
        row(R.string.device_uptime, uptime(live?.uptimeMillis ?: overview.uptimeMillis)),
    )
}

@Composable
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

@Composable
private fun row(label: Int, value: String): Pair<String, String> = stringResource(label) to value

@Composable
private fun yesNo(value: Boolean): String = stringResource(if (value) R.string.device_yes else R.string.device_no)

/**
 * One row per lens: which way it faces and what it is for, then its figures. Zoom factors are worked out
 * against the main (wide) back lens, like a camera app's 0.5x, 1x, 3x.
 */
@Composable
private fun cameraRows(cameras: List<CameraInfo>): List<Pair<String, String>> {
    val resources = LocalResources.current
    val main = cameras.filter { it.facing == CameraFacing.Back && it.kind == LensKind.Wide }
        .maxByOrNull { it.megapixels ?: 0.0 }?.equivalentMm
    return cameras.map { camera ->
        val facing = stringResource(
            when (camera.facing) {
                CameraFacing.Front -> R.string.device_camera_front
                CameraFacing.Back -> R.string.device_camera_back
                CameraFacing.External -> R.string.device_camera_external
            },
        )
        val kind = camera.kind?.takeIf { camera.facing == CameraFacing.Back }?.let { stringResource(it.label) }
        val zoom = camera.equivalentMm
            ?.takeIf { camera.facing == CameraFacing.Back && camera.kind != LensKind.Depth && main != null }
            ?.let { resources.getString(R.string.device_zoom, formatOne((it.toDouble() / main!!).roundTo(1))) }
        val details = listOfNotNull(
            camera.megapixels?.let { stringResource(R.string.device_megapixels, formatOne(it)) },
            zoom,
            camera.equivalentMm?.let { stringResource(R.string.device_equivalent, it) },
            camera.aperture?.let { stringResource(R.string.device_aperture, formatOne(it.toDouble())) },
            stringResource(R.string.device_monochrome).takeIf { camera.monochrome },
            stringResource(R.string.device_ois).takeIf { camera.stabilized },
            stringResource(R.string.device_autofocus).takeIf { camera.autofocus },
            stringResource(R.string.device_flash).takeIf { camera.flash },
        ).joinToString(" · ")
        listOfNotNull(facing, kind).joinToString(" · ") to details
    }
}

private val LensKind.label: Int
    get() = when (this) {
        LensKind.UltraWide -> R.string.device_lens_ultrawide
        LensKind.Wide -> R.string.device_lens_wide
        LensKind.Telephoto -> R.string.device_lens_telephoto
        LensKind.Depth -> R.string.device_lens_depth
    }

private fun Double.roundTo(decimals: Int): Double {
    var factor = 1.0
    repeat(decimals) { factor *= 10 }
    return (this * factor).roundToInt() / factor
}

@Composable
private fun chipRows(info: DeviceInfo, live: LiveInfo?): List<Pair<String, String>> {
    val processor = info.processor
    val speeds = (live?.currentMhz ?: processor.currentMhz).filterNotNull()
    val resources = LocalResources.current
    return listOfNotNull(
        processor.chip?.let { row(R.string.device_chip, it) },
        processor.chipMaker?.let { row(R.string.device_chip_maker, it) },
        row(R.string.device_hardware, processor.hardware),
        row(R.string.device_cores, processor.cores.toString()),
        processor.clusters.takeIf { clusters -> clusters.any { it.maxMhz != null } }?.let { clusters ->
            row(
                R.string.device_clusters,
                clusters.joinToString(" · ") { cluster ->
                    resources.getString(R.string.device_cluster, cluster.count, resources.gigahertz(cluster.maxMhz))
                },
            )
        },
        speeds.takeIf { it.isNotEmpty() }?.let { now ->
            row(R.string.device_speed_now, now.joinToString(" · ") { resources.gigahertz(it) })
        },
        row(R.string.device_abis, processor.abis.joinToString(", ")),
        (live?.thermal ?: info.thermal)?.let { row(R.string.device_thermal, stringResource(thermalLabel(it))) },
    )
}

@Composable
private fun batteryRows(battery: BatteryInfo?): List<Pair<String, String>> {
    if (battery == null) return emptyList()
    return listOfNotNull(
        battery.level?.let { row(R.string.device_level, stringResource(R.string.tool_percent, it.toString())) },
        row(
            R.string.device_charging,
            if (battery.charging) {
                battery.plugged?.let { stringResource(R.string.device_charging_from, stringResource(it.label)) }
                    ?: yesNo(true)
            } else {
                yesNo(false)
            },
        ),
        battery.health?.let { row(R.string.device_health, stringResource(healthLabel(it))) },
        battery.temperatureC?.let {
            row(R.string.device_temperature, stringResource(R.string.device_celsius, formatOne(it)))
        },
        battery.voltageMv?.let {
            row(R.string.device_voltage, stringResource(R.string.device_volts, "%.2f".format(it / MILLI)))
        },
        battery.currentMa?.let { row(R.string.device_current, stringResource(R.string.device_milliamps, it)) },
        battery.technology?.let { row(R.string.device_technology, it) },
        battery.cycles?.let { row(R.string.device_cycles, it.toString()) },
    )
}

@Composable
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

private val PowerSource.label: Int
    get() = when (this) {
        PowerSource.Charger -> R.string.device_power_charger
        PowerSource.Usb -> R.string.device_power_usb
        PowerSource.Wireless -> R.string.device_power_wireless
        PowerSource.Dock -> R.string.device_power_dock
    }

/** The highest Wi-Fi generation the device supports, as a label, or null when Android does not say. */
private fun wifiGeneration(info: DeviceInfo): Int? = when {
    info.radios.wifi7 == true -> R.string.device_wifi_gen_7
    info.radios.wifi6Ghz == true -> R.string.device_wifi_gen_6e
    info.radios.wifi6 == true -> R.string.device_wifi_gen_6
    else -> null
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

@Composable
private fun refreshText(rates: List<Float>): String? {
    if (rates.isEmpty()) return null
    val low = rates.min().toInt()
    val high = rates.max().toInt()
    return if (low == high) {
        stringResource(R.string.device_hertz, high)
    } else {
        stringResource(R.string.device_hertz_range, low, high)
    }
}

private fun Resources.gigahertz(mhz: Int?): String =
    mhz?.let { getString(R.string.device_ghz, "%.2f".format(it / MHZ_PER_GHZ)) } ?: getString(R.string.tool_none)

@Composable
private fun uptime(millis: Long): String {
    val minutes = millis / MILLIS_PER_MINUTE
    val days = minutes / MINUTES_PER_DAY
    val hours = minutes % MINUTES_PER_DAY / MINUTES_PER_HOUR
    return if (days > 0) {
        stringResource(R.string.device_uptime_days, days, hours)
    } else {
        stringResource(R.string.device_uptime_hours, hours, minutes % MINUTES_PER_HOUR)
    }
}

private fun size(context: android.content.Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

private fun usedPercent(total: Long, free: Long): String =
    if (total <= 0) "0" else ((total - free) * PERCENT / total).toInt().toString()

private fun formatOne(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".format(value)

private const val PERCENT = 100f
private const val SETTLE_MILLIS = 280
private const val MIN_LENS_SPREAD_MM = 2f

/** The key of the "All" pill, which shows every section. */
private const val ALL_SECTIONS = "all"

/** How deep the view goes (past the middle of the battery layer) before the cameras are read for the back. */
private const val CAMERA_DEPTH = 1.5f

/** The smallest cutout drawn, as a share of the screen's width. */
private const val MIN_DRAWN_CUTOUT = 0.07f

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
