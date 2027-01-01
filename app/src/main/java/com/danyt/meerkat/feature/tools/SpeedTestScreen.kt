package com.danyt.meerkat.feature.tools

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.KeepScreenOn
import com.danyt.meerkat.core.design.LeaveEffect
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.StatRow
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.glidingTo
import com.danyt.meerkat.core.design.towards
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.formatAddressInput
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.settings.SettingsRepository
import com.danyt.meerkat.core.speed.InternetSpeedTest
import com.danyt.meerkat.core.speed.LAN_SPEED_PORT
import com.danyt.meerkat.core.speed.LanServerEvent
import com.danyt.meerkat.core.speed.LanSpeedClient
import com.danyt.meerkat.core.speed.LanSpeedServer
import com.danyt.meerkat.core.speed.SpeedPhase
import com.danyt.meerkat.core.speed.SpeedProgress
import kotlin.math.ln
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which connection the test measures. */
enum class SpeedMode { Internet, Lan }

/** On the LAN: test another device, or wait for one to test this device. */
enum class LanRole { Test, Wait }

/**
 * @property progress the running or last test, or null before the first.
 * @property failed true when the last test could not finish.
 * @property notLocal true when the typed address is not one on the local network.
 * @property listening true while this device waits for a LAN test.
 * @property tests the LAN tests other devices ran against this one, newest first.
 */
@Immutable
data class SpeedUiState(
    val mode: SpeedMode = SpeedMode.Internet,
    val role: LanRole = LanRole.Test,
    val lanAddress: String = "",
    val running: Boolean = false,
    val progress: SpeedProgress? = null,
    val failed: Boolean = false,
    val notLocal: Boolean = false,
    val listening: Boolean = false,
    val tests: List<LanServerEvent.Tested> = emptyList(),
    val ownAddress: String? = null,
    val mobileData: Boolean = false,
    val startedAt: Long? = null,
)

class SpeedTestViewModel(
    private val internet: InternetSpeedTest,
    private val lanClient: LanSpeedClient,
    private val lanServer: LanSpeedServer,
    private val localNetwork: LocalNetwork,
    private val settingsRepository: SettingsRepository,
    reportStore: ReportStore,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(SpeedUiState(mobileData = localNetwork.isOnMobileData()))
    val state: StateFlow<SpeedUiState> = _state.asStateFlow()

    /** Whether the user agreed to the internet test contacting Cloudflare. */
    val consent: StateFlow<Boolean> = settingsRepository.state(viewModelScope) { it.speedTestConsent }

    private var job: Job? = null

    fun setMode(mode: SpeedMode) {
        // A tap on the one that is chosen must not end a test.
        if (mode == _state.value.mode) return
        stop()
        _state.update { it.copy(mode = mode, progress = null, failed = false) }
    }

    /** Looks again whether the internet is reached over mobile data, which the user is warned about. */
    fun refreshNetwork() = _state.update { it.copy(mobileData = localNetwork.isOnMobileData()) }

    fun setRole(role: LanRole) {
        if (role == _state.value.role) return
        stop()
        _state.update { it.copy(role = role, progress = null, failed = false) }
    }

    fun setLanAddress(text: String) = _state.update {
        it.copy(lanAddress = text, failed = false, notLocal = false)
    }

    /** Records the user's answer to the internet test's request; withdrawing stops a running test. */
    fun setConsent(agreed: Boolean) {
        if (!agreed) stop()
        viewModelScope.launch { settingsRepository.setSpeedTestConsent(agreed) }
    }

    /** Runs the internet test, only after the user agreed to it. */
    fun startInternet() {
        if (!consent.value) return
        run(internet.run(), server = null)
    }

    /** Tests the device at the typed address, which must be on the local network (never the internet). */
    fun startLan() {
        val text = _state.value.lanAddress
        val address = parseNumericAddress(text)
        viewModelScope.launch {
            val local = address != null && withContext(Dispatchers.IO) { localNetwork.isLocal(address) }
            if (local) run(lanClient.test(address), server = text) else _state.update { it.copy(notLocal = true) }
        }
    }

    private fun run(test: Flow<SpeedProgress>, server: String?) {
        stop()
        _state.update {
            it.copy(
                running = true,
                failed = false,
                notLocal = false,
                progress = SpeedProgress(SpeedPhase.Latency, server = server),
                startedAt = System.currentTimeMillis(),
            )
        }
        job = viewModelScope.launch {
            test.catch { _state.update { it.copy(failed = true) } }
                .collect { progress -> _state.update { it.copy(progress = progress) } }
            _state.update { it.copy(running = false) }
        }
    }

    /** Waits for another device to test this one, until stopped or the screen closes. */
    fun startWaiting() {
        stop()
        val own = localNetwork.currentSubnet()?.address?.toString()
        _state.update { it.copy(listening = true, ownAddress = own, failed = false) }
        job = viewModelScope.launch {
            lanServer.serve()
                .catch { _state.update { it.copy(failed = true) } }
                .collect { event ->
                    if (event is LanServerEvent.Tested) {
                        _state.update { it.copy(tests = (listOf(event) + it.tests).take(MAX_TESTS)) }
                    }
                }
            _state.update { it.copy(listening = false) }
        }
    }

    /** Called when the screen is no longer seen. Waiting ends then, as nobody would notice who uses the port. */
    fun leaveScreen() {
        if (_state.value.listening) stop()
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.update { it.copy(running = false, listening = false) }
    }

    fun clear() = _state.update { it.copy(progress = null, failed = false, startedAt = null) }

    private companion object {
        const val MAX_TESTS = 10
    }
}

/** Speed test: the internet connection (with Cloudflare, once agreed) or Wi-Fi between two devices. */
@Composable
fun SpeedTestScreen(
    viewModel: SpeedTestViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val consent by viewModel.consent.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LeaveEffect(viewModel::leaveScreen)
    // Wi-Fi can be switched from the quick settings without leaving the app, so look again every few seconds.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refreshNetwork()
                delay(NETWORK_REFRESH_MILLIS)
            }
        }
    }
    // Waiting ends with the display, and the other device may be a walk away.
    KeepScreenOn(state.listening)
    // Local tests need Android's local network permission; the action runs once it is given.
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val askLocalAccess = rememberLocalAccess {
        pending?.invoke()
        pending = null
    }
    val local = { action: () -> Unit ->
        if (hasLocalNetworkAccess(context)) {
            action()
        } else {
            pending = action
            askLocalAccess()
        }
    }
    val intro = rememberIntro(intros, IntroKeys.SPEED)
    val resources = LocalResources.current
    var showReport by remember { mutableStateOf(false) }
    AppScaffold(
        title = stringResource(R.string.tool_speed_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
        outcome = RunOutcome.Found.takeIf { state.hasReport() },
    ) {
        item(key = "mode") {
            SegmentedControl(
                options = listOf(stringResource(R.string.tool_speed_internet), stringResource(R.string.tool_speed_lan)),
                selectedIndex = state.mode.ordinal,
                onSelected = { viewModel.setMode(SpeedMode.entries[it]) },
                modifier = ToolInset.padding(bottom = 18.dp),
            )
        }
        item(key = "panel") {
            Swap(state.mode to consent, key = { (mode, isAgreed) -> mode to (isAgreed || mode == SpeedMode.Lan) }) {
                (mode, isAgreed) ->
                when {
                    mode == SpeedMode.Lan -> LanPanel(state, viewModel, local)
                    isAgreed -> InternetPanel(state, viewModel)
                    else -> Column { ConsentCard(onAgree = { viewModel.setConsent(true) }) }
                }
            }
        }
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { speedReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_speed_title)) {
        InfoHeading(stringResource(R.string.tool_speed_internet))
        InfoText(stringResource(R.string.intro_speed_internet))
        InfoHeading(stringResource(R.string.tool_speed_lan))
        InfoText(stringResource(R.string.intro_speed_lan))
        InfoText(stringResource(R.string.intro_speed_tips))
    }
}

@Composable
private fun InternetPanel(state: SpeedUiState, viewModel: SpeedTestViewModel) = FormColumn(ToolInset, gap = 14.dp) {
    SpeedResults(state.progress, state.running)
    RunButton(
        text = stringResource(R.string.tool_speed_start),
        isRunning = state.running,
        onStart = viewModel::startInternet,
        onStop = viewModel::stop,
    )
    Unfolds(state.failed) { Note(stringResource(R.string.tool_speed_failed)) }
    Text(
        text = stringResource(R.string.tool_speed_cloudflare_footer),
        style = AppTheme.typography.caption,
        color = AppTheme.colors.secondaryLabel,
    )
    Unfolds(state.mobileData) { Note(stringResource(R.string.tool_speed_mobile_data)) }
    TextButton(stringResource(R.string.tool_speed_withdraw), { viewModel.setConsent(false) })
}

/** @param local runs something that needs the permission for the local network, once that is given. */
@Composable
private fun LanPanel(state: SpeedUiState, viewModel: SpeedTestViewModel, local: (() -> Unit) -> Unit) =
    FormColumn(gap = 14.dp) {
        SegmentedControl(
            options = listOf(
                stringResource(R.string.tool_speed_role_test),
                stringResource(R.string.tool_speed_role_wait),
            ),
            selectedIndex = state.role.ordinal,
            onSelected = { viewModel.setRole(LanRole.entries[it]) },
            modifier = ToolInset,
        )
        Swap(state.role) { role ->
            if (role == LanRole.Test) {
                TestPanel(
                    state = state,
                    onAddress = viewModel::setLanAddress,
                    onStart = { local(viewModel::startLan) },
                    onStop = viewModel::stop,
                )
            } else {
                WaitPanel(state, onStart = { local(viewModel::startWaiting) }, onStop = viewModel::stop)
            }
        }
    }

/** The request shown before the first internet test: what it does, and a box to tick before agreeing. */
@Composable
private fun ConsentCard(onAgree: () -> Unit) {
    val colors = AppTheme.colors
    // Not saved: whoever takes the agreement back and is asked again has to tick it again.
    var ticked by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    GroupedSection(header = stringResource(R.string.tool_speed_consent_header)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                R.string.tool_speed_consent_what,
                R.string.tool_speed_consent_ip,
                R.string.tool_speed_consent_results,
                R.string.tool_speed_consent_data,
            ).forEach { line ->
                Row {
                    Box(
                        Modifier
                            .padding(top = 8.dp, end = 10.dp)
                            .size(5.dp)
                            .background(colors.secondaryLabel, RoundedCornerShape(50)),
                    )
                    Text(stringResource(line), style = AppTheme.typography.subhead, color = colors.label)
                }
            }
        }
    }
    Column(ToolInset, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(
            text = stringResource(R.string.tool_speed_cloudflare_policy),
            // No browser (some work profiles) would throw; then the tap does nothing.
            onClick = { runCatching { uriHandler.openUri(CLOUDFLARE_PRIVACY) } },
        )
        CheckRow(
            text = stringResource(R.string.tool_speed_consent_check),
            checked = ticked,
            onChange = { ticked = it },
        )
        PrimaryButton(
            text = stringResource(R.string.tool_speed_consent_agree),
            onClick = onAgree,
            enabled = ticked,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A tick box with its label; the whole row toggles it. */
@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = AppTheme.colors
    val shape = RoundedCornerShape(7.dp)
    val filling by glidingTo(if (checked) 1f else 0f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .background(colors.card.towards(colors.accent, filling), shape)
                .border(1.5.dp, colors.secondaryLabel.towards(colors.accent, filling), shape),
            contentAlignment = Alignment.Center,
        ) {
            val tint = colors.onAccent.copy(alpha = filling)
            Icon(AppIcons.Check, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
        Text(
            text = text,
            style = AppTheme.typography.body,
            color = colors.label,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/** The gauge while a test runs, and the results once it is done. */
@Composable
private fun SpeedResults(progress: SpeedProgress?, running: Boolean) {
    val none = stringResource(R.string.tool_none)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SpeedGauge(progress?.current, progress?.phase?.takeIf { running })
        StatRow(
            listOf(
                stringResource(R.string.tool_speed_download) to (progress?.download?.let { mbps(it) } ?: none),
                stringResource(R.string.tool_speed_upload) to (progress?.upload?.let { mbps(it) } ?: none),
            ),
        )
        StatRow(
            listOf(
                stringResource(R.string.tool_speed_latency) to
                    (progress?.latency?.let { stringResource(R.string.tool_millis, "%.0f".format(it)) } ?: none),
                stringResource(R.string.tool_ping_jitter) to
                    (progress?.jitter?.let { stringResource(R.string.tool_millis, "%.1f".format(it)) } ?: none),
            ),
        )
        progress?.let { done ->
            val parts = listOfNotNull(
                done.server?.let { stringResource(R.string.tool_speed_server, it) },
                stringResource(R.string.tool_speed_used, done.bytes / BYTES_PER_MB),
            )
            Text(
                text = parts.joinToString(" · "),
                style = AppTheme.typography.caption,
                color = AppTheme.colors.secondaryLabel,
            )
        }
    }
}

@Composable
private fun mbps(value: Double): String =
    stringResource(R.string.tool_speed_mbps, if (value < 10) "%.1f".format(value) else "%.0f".format(value))

/**
 * A half-ring gauge of the current speed. The scale is logarithmic (1 to 1,000 Mbit/s), so slow and fast
 * connections both move it visibly.
 */
@Composable
private fun SpeedGauge(current: Double?, phase: SpeedPhase?) {
    val colors = AppTheme.colors
    val part = current?.let { (ln(it.coerceAtLeast(1.0)) / ln(GAUGE_MAX)).coerceIn(0.0, 1.0).toFloat() } ?: 0f
    // Glides from one measurement to the next one, five of which come in a second.
    val fraction by animateFloatAsState(
        targetValue = part,
        animationSpec = if (AppTheme.animationsEnabled) spring(stiffness = Spring.StiffnessLow) else snap(),
        label = "gauge",
    )
    val phaseText = when (phase) {
        SpeedPhase.Latency -> stringResource(R.string.tool_speed_phase_latency)
        SpeedPhase.Download -> stringResource(R.string.tool_speed_download)
        SpeedPhase.Upload -> stringResource(R.string.tool_speed_upload)
        else -> null
    }
    val value = current?.let { mbps(it) } ?: stringResource(R.string.tool_none)
    Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .size(width = 220.dp, height = 130.dp)
                .semantics { contentDescription = listOfNotNull(phaseText, value).joinToString(": ") },
        ) {
            val stroke = 14.dp.toPx()
            val diameter = size.width - stroke
            val topLeft = Offset(stroke / 2, stroke / 2)
            val arc = Size(diameter, diameter)
            drawArc(colors.fill, 180f, 180f, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            if (fraction > 0f) {
                val line = Stroke(stroke, cap = StrokeCap.Round)
                drawArc(colors.accent, 180f, 180f * fraction, false, topLeft, arc, style = line)
            }
        }
        Column(Modifier.padding(top = 46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = value,
                style = AppTheme.typography.title,
                fontWeight = FontWeight.Bold,
                color = colors.label,
                fontSize = AppTheme.typography.title.fontSize * 1.27f,
                textAlign = TextAlign.Center,
            )
            phaseText?.let { Text(it, style = AppTheme.typography.caption, color = colors.secondaryLabel) }
        }
    }
}

/** The side of a test between two devices that measures: the other device's address, and the results. */
@Composable
private fun TestPanel(state: SpeedUiState, onAddress: (String) -> Unit, onStart: () -> Unit, onStop: () -> Unit) {
    FormColumn(ToolInset, gap = 14.dp) {
        val complete = state.lanAddress.count { it == '.' } == 3
        TextField(
            value = state.lanAddress,
            onValueChange = onAddress,
            transformInput = { old, new -> formatAddressInput(old, new, allowRange = false) },
            label = stringResource(R.string.tool_speed_other_device),
            placeholder = stringResource(R.string.tool_speed_other_placeholder),
            enabled = !state.running,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { if (complete) onStart() }),
            clearable = true,
        )
        SpeedResults(state.progress, state.running)
        RunButton(
            text = stringResource(R.string.tool_speed_start),
            isRunning = state.running,
            onStart = onStart,
            onStop = onStop,
            enabled = complete,
        )
        Unfolds(state.failed) { Note(stringResource(R.string.tool_speed_lan_failed)) }
        Unfolds(state.notLocal) { Note(stringResource(R.string.tool_speed_lan_not_local)) }
        Note(stringResource(R.string.tool_speed_lan_hint))
    }
}

/** Waiting for another device to test this one: the address to type over there, and the tests so far. */
@Composable
private fun WaitPanel(state: SpeedUiState, onStart: () -> Unit, onStop: () -> Unit) {
    FormColumn(gap = 14.dp) {
        Swap(state.listening) { isListening ->
            if (isListening) {
                GroupedSection(header = stringResource(R.string.tool_speed_waiting)) {
                    GroupedRow(
                        title = state.ownAddress ?: stringResource(R.string.tool_speed_no_wifi),
                        subtitle = stringResource(R.string.tool_speed_waiting_hint, LAN_SPEED_PORT),
                    )
                }
            } else {
                Note(stringResource(R.string.tool_speed_wait_about), ToolInset)
            }
        }
        PrimaryButton(
            text = stringResource(
                if (state.listening) R.string.tool_speed_stop_waiting else R.string.tool_speed_start_waiting,
            ),
            onClick = if (state.listening) onStop else onStart,
            modifier = ToolInset.fillMaxWidth(),
        )
        Unfolds(state.failed) { Note(stringResource(R.string.tool_speed_wait_failed), ToolInset) }
        Unfolds(state.tests.isNotEmpty()) {
            GroupedSection(header = stringResource(R.string.tool_speed_tests_here)) {
                val none = stringResource(R.string.tool_none)
                MovingRows(state.tests, rowKey = { it }) { test ->
                    GroupedRow(
                        title = test.client,
                        // From the other device's side: what it downloaded is what this one sent.
                        subtitle = stringResource(
                            R.string.tool_speed_test_result,
                            test.download?.let { mbps(it) } ?: none,
                            test.upload?.let { mbps(it) } ?: none,
                        ),
                    )
                }
            }
        }
    }
}

private const val NETWORK_REFRESH_MILLIS = 3_000L
private const val GAUGE_MAX = 1_000.0
private const val BYTES_PER_MB = 1_000_000
private const val CLOUDFLARE_PRIVACY = "https://www.cloudflare.com/privacypolicy/"
