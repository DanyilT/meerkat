package com.danyt.meerkat.feature.tools

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.FoldButton
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.LocalWindowSize
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.onlyForTheEye
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.design.rememberNeighbors
import com.danyt.meerkat.core.device.CameraFacing
import com.danyt.meerkat.core.device.CameraInfo
import com.danyt.meerkat.core.device.DeviceDetails
import com.danyt.meerkat.core.device.DeviceInfo
import com.danyt.meerkat.core.device.DeviceInfoReader
import com.danyt.meerkat.core.device.DeviceSection
import com.danyt.meerkat.core.device.LiveInfo
import com.danyt.meerkat.core.device.ScreenCutout
import com.danyt.meerkat.core.device.ScreenInfo
import com.danyt.meerkat.core.device.oneDecimal
import com.danyt.meerkat.core.device.wifiGeneration
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.results.deviceReport
import com.danyt.meerkat.core.settings.SettingsRepository
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    val folded: StateFlow<Boolean> = settingsRepository.state(viewModelScope) { VISUAL_SECTION in it.foldedSections }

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
    var savedLayer by rememberSaveable { mutableIntStateOf(PhoneLayer.Front.ordinal) }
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
        if (selected?.isCamera == true) viewModel.need(DeviceDetail.Cameras)
    }
    LaunchedEffect(shown) {
        when (shown) {
            ALL_SECTIONS -> viewModel.need(DeviceDetail.Cameras, DeviceDetail.Media)
            DeviceSection.Cameras.name -> viewModel.need(DeviceDetail.Cameras)
            DeviceSection.Media.name -> viewModel.need(DeviceDetail.Media)
        }
    }

    val intro = rememberIntro(intros, IntroKeys.DEVICE)
    var showReport by remember { mutableStateOf(false) }
    val resources = LocalResources.current
    val context = LocalContext.current
    val details = remember(context, resources) { DeviceDetails(context, resources) }
    // Every detail, worked out only while the report sheet is open.
    // Built from the values read when the screen opened, not the live ones, so the same device gives the same
    // report (and a second save is spotted as a copy).
    val reportRows = info?.takeIf { showReport && it.complete }?.let { device ->
        DeviceSection.entries.filter { it.isKnown(device) }.flatMap { section ->
            val title = resources.getString(section.title)
            details.rows(section, device).map { (label, value) -> listOf(title, label, value) }
        }
    }.orEmpty()
    val reportTitle = info?.overview?.let { "${it.manufacturer} ${it.model}" }.orEmpty()
    val list = rememberLazyListState()
    // How far down the drawing the chosen part is. Null while there is none, and no sheet over the screen.
    val place = info?.let { device ->
        selected?.let { placeOf(it, PhoneLayer.entries[savedLayer], phoneModel(device, live = null, details)) ?: 0.5f }
    }
    val room = roomAboveSheet(list, place)
    AppScaffold(
        title = stringResource(R.string.tool_device_title),
        onTitleClick = onBack,
        listState = list,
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
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                FoldButton(folded, stringResource(R.string.device_drawing)) { viewModel.setFolded(!folded) }
            }
        }
        item(key = DRAWING) {
            Unfolds(!folded) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhoneVisual(
                            depth = { depth.value },
                            model = phoneModel(device, live, details),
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
                            // It only changes the drawing.
                            modifier = Modifier.onlyForTheEye(),
                        )
                    }
                    Text(
                        text = stringResource(R.string.device_tap_hint),
                        style = AppTheme.typography.caption,
                        color = AppTheme.colors.secondaryLabel,
                        modifier = ToolInset.padding(top = 8.dp, bottom = 18.dp).onlyForTheEye(),
                    )
                }
            }
        }
        val sections = DeviceSection.entries.filter { it.isKnown(device) }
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
                    modifier = Modifier.fades(this, animate),
                    header = stringResource(section.title),
                    footer = when (section) {
                        DeviceSection.Security -> stringResource(R.string.device_security_footer)
                        DeviceSection.Cameras -> stringResource(R.string.device_cameras_footer)
                        else -> null
                    },
                ) {
                    Swap(waiting(section, device)) { isWaiting ->
                        if (isWaiting) Waiting() else Column { DetailRows(details.rows(section, device, live)) }
                    }
                }
            }
        }
        item(key = "room") { Spacer(Modifier.height(room)) }
    }

    val device = info
    val part = selected
    if (device != null && part != null) {
        PartSheet(
            part = part,
            device = device,
            live = { live },
            details = details,
            onSelect = { next, layer ->
                selected = next
                // The drawing above the sheet goes along.
                if (layer != null) goTo(layer.ordinal)
            },
            onDismiss = { selected = null },
        )
    }

    ToolReport(
        // It opens once everything has been read.
        visible = showReport && info?.complete == true,
        viewModel = viewModel,
        report = { resources.deviceReport(reportTitle, info?.readAt ?: 0, reportRows) },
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

/**
 * What there is to know about one [part] of the drawing. A swipe goes on to the next part, with the layer on which that
 * is best seen.
 */
@Composable
private fun PartSheet(
    part: PhonePart,
    device: DeviceInfo,
    live: () -> LiveInfo?,
    details: DeviceDetails,
    onSelect: (PhonePart, PhoneLayer?) -> Unit,
    onDismiss: () -> Unit,
) {
    val now = live()
    val model = phoneModel(device, now, details)
    val parts = partsOf(model)
    val title = stringResource(part.title)
    val rows = details.partRows(part, device, now)
    DetailSheet(
        about = part,
        title = title,
        icon = part.icon,
        onDismiss = onDismiss,
        neighbors = rememberNeighbors(parts.keys.toList(), part) { onSelect(it, parts[it]) },
        // What the drawing says about it, but for its name, which stands right above.
        subtitle = model.labels[part]?.lines()?.filterNot(title::startsWith)?.joinToString(" · ")?.ifEmpty { null },
    ) {
        Swap(waiting(part, device)) { isWaiting ->
            when {
                isWaiting -> Waiting()
                rows.isEmpty() -> Note(stringResource(R.string.device_part_unknown), ToolInset.padding(bottom = 22.dp))
                else -> FactSection(
                    header = null,
                    facts = rows,
                    footer = stringResource(R.string.device_cameras_footer).takeIf { part.isCamera },
                )
            }
        }
    }
}

/**
 * Moves the drawing in [list] as far as it takes to have the chosen part in sight above the sheet, which covers the
 * lower half of the screen, and back again. Returns how much room the list needs at its end for that.
 *
 * @param place how far down the drawing that part is, from 0 to 1, or null when none is chosen.
 */
@Composable
private fun roomAboveSheet(list: LazyListState, place: Float?): Dp {
    val window = LocalWindowSize.current
    val density = LocalDensity.current
    val animates = AppTheme.animationsEnabled
    // How far the list was scrolled for it, in pixels. It goes back by that, also when the device was turned meanwhile.
    var moved by remember { mutableFloatStateOf(0f) }
    val isMoved by remember { derivedStateOf { moved != 0f } }
    LaunchedEffect(window, place) {
        // With the room that there is now.
        withFrameNanos { }
        val drawing = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == DRAWING }
        val way = when {
            place == null -> -moved
            // A panel at the side leaves the drawing where it is.
            drawing == null || window.width > window.height -> return@LaunchedEffect
            else -> with(density) {
                val home = drawing.offset + moved
                val part = place * PhoneHeight.toPx()
                val lowest = window.height / 2 - PartMargin.toPx() + list.layoutInfo.viewportStartOffset
                // Above the sheet, but not behind the title either.
                val goal = home.coerceAtMost(lowest - part).coerceAtLeast(minOf(PartMargin.toPx() - part, 0f))
                drawing.offset - goal
            }
        }
        // A scroll by nothing would still hold the list, which takes the next tap for the end of it.
        if (way != 0f) try {
            list.scroll {
                if (animates) {
                    var done = 0f
                    animate(0f, way, animationSpec = tween(SETTLE_MILLIS)) { value, _ ->
                        moved += scrollBy(value - done)
                        done = value
                    }
                } else {
                    moved += scrollBy(way)
                }
            }
        } catch (stopped: CancellationException) {
            // By a finger on the list, or because another part was chosen, which goes on from here.
            currentCoroutineContext().ensureActive()
        }
        if (place == null) moved = 0f
    }
    return if (place != null || isMoved) with(density) { (window.height / 2).toDp() } else 0.dp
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

private val PhonePart.icon: ImageVector
    get() = when (this) {
        PhonePart.Screen -> AppIcons.Phone
        PhonePart.FrontCamera, PhonePart.BackCameras -> AppIcons.Camera
        PhonePart.Earpiece, PhonePart.Speaker -> AppIcons.Speaker
        PhonePart.Chip -> AppIcons.Chip
        PhonePart.Memory -> AppIcons.Memory
        PhonePart.Storage -> AppIcons.Server
        PhonePart.Modem -> AppIcons.Cell
        PhonePart.Wireless -> AppIcons.Wifi
        PhonePart.Sensors -> AppIcons.Compass
        PhonePart.Vibration -> AppIcons.Vibration
        PhonePart.Usb -> AppIcons.Plug
        PhonePart.SimTray -> AppIcons.Sim
        PhonePart.Battery -> AppIcons.Battery
        PhonePart.Nfc -> AppIcons.Nfc
        PhonePart.Network -> AppIcons.Ethernet
    }

private val PhonePart.isCamera: Boolean get() = this == PhonePart.FrontCamera || this == PhonePart.BackCameras

/** The drawing's labels and parts, from what is known about the device. */
@Composable
private fun phoneModel(info: DeviceInfo, live: LiveInfo?, details: DeviceDetails): PhoneModel {
    val battery = live?.battery ?: info.battery
    val back = info.cameras.orEmpty().filter { it.facing == CameraFacing.Back }
    val radios = info.radios
    val labels = buildMap {
        put(
            PhonePart.Screen,
            listOfNotNull(
                info.screen.diagonalInches?.let { stringResource(R.string.device_inches, it.toString()) },
                stringResource(R.string.device_resolution, info.screen.widthPx, info.screen.heightPx),
                details.refreshText(info.screen.refreshRates),
            ).joinToString("\n"),
        )
        if (back.isNotEmpty()) {
            val best = back.mapNotNull { it.megapixels }.maxOrNull()
            put(
                PhonePart.BackCameras,
                listOfNotNull(
                    pluralStringResource(R.plurals.device_lenses, back.size, back.size),
                    best?.let { stringResource(R.string.device_megapixels, oneDecimal(it)) },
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
        put(PhonePart.Memory, stringResource(R.string.device_ram_short, details.size(info.memory.totalRam)))
        put(PhonePart.Storage, stringResource(R.string.device_storage_short, details.size(info.memory.totalStorage)))
        val level = battery?.level
        put(
            PhonePart.Battery,
            if (level != null) {
                listOfNotNull(
                    stringResource(R.string.tool_percent, level.toString()),
                    battery.temperatureC?.let { stringResource(R.string.device_celsius, oneDecimal(it)) },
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
    part.isCamera && info.cameras == null

/** The details of one tapped part. */
private fun DeviceDetails.partRows(part: PhonePart, info: DeviceInfo, live: LiveInfo?) = when (part) {
    PhonePart.Screen -> rows(DeviceSection.Screen, info, live)
    PhonePart.FrontCamera -> cameraRows(info.cameras.orEmpty().filter { it.facing == CameraFacing.Front })
    PhonePart.BackCameras -> cameraRows(info.cameras.orEmpty().filter { it.facing != CameraFacing.Front })
    PhonePart.Earpiece, PhonePart.Speaker, PhonePart.Vibration -> rows(DeviceSection.Audio, info, live)
    PhonePart.Chip -> rows(DeviceSection.Chip, info, live)
    PhonePart.Memory -> rows(DeviceSection.Memory, info, live)
    PhonePart.Storage -> rows(DeviceSection.Storage, info, live)
    PhonePart.Modem, PhonePart.SimTray -> rows(DeviceSection.Mobile, info, live)
    PhonePart.Wireless -> rows(DeviceSection.Wireless, info, live)
    PhonePart.Nfc -> nfcRows(info)
    PhonePart.Network -> rows(DeviceSection.Network, info, live)
    PhonePart.Sensors -> rows(DeviceSection.Sensors, info, live)
    PhonePart.Usb -> rows(DeviceSection.Ports, info, live)
    PhonePart.Battery -> rows(DeviceSection.Battery, info, live)
}

/** The key of the drawing in the list. */
private const val DRAWING = "visual"

/** How far above the sheet the middle of a chosen part is at least. */
private val PartMargin = 56.dp

private const val PERCENT = 100f
private const val SETTLE_MILLIS = 280
private const val MIN_LENS_SPREAD_MM = 2f

/** The key of the "All" pill, which shows every section. */
private const val ALL_SECTIONS = "all"

/** How deep the view goes (past the middle of the battery layer) before the cameras are read for the back. */
private const val CAMERA_DEPTH = 1.5f

/** The smallest cutout drawn, as a share of the screen's width. */
private const val MIN_DRAWN_CUTOUT = 0.07f
