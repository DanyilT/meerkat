package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.RunButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.StatRow
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.glidingTo
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.NoRouteException
import com.danyt.meerkat.core.net.PingFailure
import com.danyt.meerkat.core.net.PingMode
import com.danyt.meerkat.core.net.PingReply
import com.danyt.meerkat.core.net.PingStats
import com.danyt.meerkat.core.net.PingTally
import com.danyt.meerkat.core.net.Pinger
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.text.millis
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How many pings a run sends; [count] null keeps going until stopped. */
enum class PingCount(val count: Int?) { Four(4), Ten(10), Nonstop(null) }

/** Why a ping run could not start or stopped early. */
enum class PingProblem { UnknownHost, IcmpBlocked, NoRoute, NeedsLocalAccess, Failed }

/**
 * @property address the address the host name resolved to, once known.
 * @property replies the latest replies (up to [MAX_PING_REPLIES]), oldest first.
 * @property tally totals over every reply of the run, for the statistics.
 * @property ranMode the mode the run used; the form's [mode] can change after it.
 * @property ranPort the TCP port the run used, or null for ICMP.
 * @property isFinished whether the run has come to its end, and was not stopped.
 */
@Immutable
data class PingUiState(
    val host: String = "",
    val mode: PingMode = PingMode.Icmp,
    val port: String = Pinger.DEFAULT_TCP_PORT.toString(),
    val count: PingCount = PingCount.Ten,
    val running: Boolean = false,
    val target: String? = null,
    val address: String? = null,
    val replies: List<PingReply> = emptyList(),
    val problem: PingProblem? = null,
    val startedAt: Long? = null,
    val tally: PingTally = PingTally(),
    val ranMode: PingMode = PingMode.Icmp,
    val ranPort: Int? = null,
    val isFinished: Boolean = false,
) {
    val stats: PingStats get() = tally.stats
}

/** How many replies a run keeps for the list, chart, and report; the statistics count every reply. */
const val MAX_PING_REPLIES = 1_000

/** @param host filled in from the start, as by a link from another tool. */
class PingViewModel(
    private val pinger: Pinger,
    private val localNetwork: LocalNetwork,
    reportStore: ReportStore,
    val memory: HostMemory,
    host: String? = null,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(PingUiState(host = host.orEmpty()))
    val state: StateFlow<PingUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun setHost(host: String) = _state.update { it.copy(host = host, problem = null) }
    fun setMode(mode: PingMode) = _state.update { it.copy(mode = mode) }
    fun setPort(port: String) = _state.update { it.copy(port = port.filter(Char::isDigit).take(5)) }
    fun setCount(count: PingCount) = _state.update { it.copy(count = count) }

    /** Clears the last problem, once the screen has acted on it. */
    fun clearProblem() = _state.update { it.copy(problem = null) }

    /** Whether the form can start a run. */
    val PingUiState.canStart: Boolean
        get() = host.isNotBlank() && (mode == PingMode.Icmp || port.toIntOrNull() in 1..MAX_PORT)

    /**
     * Resolves the host and pings it. [localAccess] says whether the app may reach the local network; without it
     * a local target stops with [PingProblem.NeedsLocalAccess], so the screen can ask.
     */
    fun start(localAccess: Boolean) {
        val form = _state.value
        if (!form.canStart || form.running) return
        job = viewModelScope.launch {
            _state.update {
                it.copy(
                    running = true,
                    problem = null,
                    replies = emptyList(),
                    tally = PingTally(),
                    target = form.host.trim(),
                    startedAt = System.currentTimeMillis(),
                    ranMode = form.mode,
                    ranPort = if (form.mode == PingMode.Tcp) form.tcpPort else null,
                    isFinished = false,
                )
            }
            val address = try {
                localNetwork.lookUpFirst(form.host, localAccess)
            } catch (_: UnknownHostException) {
                _state.update { it.copy(running = false, problem = PingProblem.UnknownHost) }
                return@launch
            } catch (_: IOException) {
                _state.update { it.copy(running = false, problem = PingProblem.Failed) }
                return@launch
            }
            if (address == null) {
                _state.update { it.copy(running = false, problem = PingProblem.NeedsLocalAccess) }
                return@launch
            }
            _state.update { it.copy(address = address.hostAddress) }
            memory.used(form.host)
            pinger.ping(address, form.mode, form.tcpPort, form.count.count)
                .catch { error ->
                    val problem = when {
                        error is NoRouteException -> PingProblem.NoRoute
                        form.mode == PingMode.Icmp -> PingProblem.IcmpBlocked
                        else -> PingProblem.Failed
                    }
                    _state.update { it.copy(problem = problem) }
                }
                .collect { reply ->
                    _state.update {
                        it.copy(replies = (it.replies + reply).takeLast(MAX_PING_REPLIES), tally = it.tally + reply)
                    }
                }
            _state.update { it.copy(running = false, isFinished = true) }
        }
    }

    fun stop() {
        job?.cancel()
        _state.update { it.copy(running = false) }
    }

    fun clear() = _state.update { PingUiState(it.host, it.mode, it.port, it.count) }

    private val PingUiState.tcpPort: Int get() = port.toIntOrNull() ?: Pinger.DEFAULT_TCP_PORT

    private companion object {
        const val MAX_PORT = 65_535
    }
}

/** Ping: checks that a host answers and how fast, with statistics and a chart of round-trip times. */
@Composable
fun PingScreen(
    viewModel: PingViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val askLocalAccess = rememberLocalAccess { viewModel.start(localAccess = true) }
    val start = { viewModel.start(hasLocalNetworkAccess(context)) }
    // A local target needs Android's local network permission: ask, then start again once it is given.
    LaunchedEffect(state.problem) {
        if (state.problem == PingProblem.NeedsLocalAccess) {
            viewModel.clearProblem()
            askLocalAccess()
        }
    }
    val intro = rememberIntro(intros, IntroKeys.PING)
    var showReport by remember { mutableStateOf(false) }
    val animate = AppTheme.animationsEnabled
    AppScaffold(
        title = stringResource(R.string.tool_ping_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
        outcome = RunOutcome.Found.takeIf { state.hasReport() && state.isFinished },
    ) {
        item(key = "form") {
            FormColumn(ToolInset.padding(bottom = 22.dp)) {
                WithHostsUsedLast(viewModel.memory, state.host, viewModel::setHost, fits = { it is ToolLink.Ping }) {
                    TextField(
                        value = state.host,
                        onValueChange = viewModel::setHost,
                        label = stringResource(R.string.tool_host),
                        placeholder = stringResource(R.string.tool_host_placeholder),
                        enabled = !state.running,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { start() }),
                        clearable = true,
                    )
                }
                SegmentedControl(
                    options = listOf(stringResource(R.string.tool_ping_icmp), stringResource(R.string.tool_ping_tcp)),
                    selectedIndex = state.mode.ordinal,
                    onSelected = { if (!state.running) viewModel.setMode(PingMode.entries[it]) },
                )
                Unfolds(state.mode == PingMode.Tcp) {
                    TextField(
                        value = state.port,
                        onValueChange = viewModel::setPort,
                        label = stringResource(R.string.tool_port),
                        enabled = !state.running,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { start() }),
                    )
                }
                SegmentedControl(
                    options = PingCount.entries.map { count ->
                        count.count?.let { stringResource(R.string.tool_ping_times, it) }
                            ?: stringResource(R.string.tool_ping_nonstop)
                    },
                    selectedIndex = state.count.ordinal,
                    onSelected = { if (!state.running) viewModel.setCount(PingCount.entries[it]) },
                )
                RunButton(
                    text = stringResource(R.string.tool_ping_start),
                    isRunning = state.running,
                    onStart = start,
                    onStop = viewModel::stop,
                    enabled = with(viewModel) { state.canStart },
                )
                UnfoldsWith(state.problem?.takeIf { it != PingProblem.NeedsLocalAccess }) { problem ->
                    Note(stringResource(problem.message))
                }
                Unfolds(state.mode == PingMode.Tcp) { Note(stringResource(R.string.tool_ping_tcp_note)) }
            }
        }
        if (state.replies.isNotEmpty()) {
            item(key = "stats") {
                val stats = state.stats
                val none = stringResource(R.string.tool_none)
                val timeOrNone = { millis: Double? -> millis?.let(resources::millis) ?: none }
                val links = hostLinks(state.target.orEmpty(), state.address).filterNot { it is ToolLink.Ping }
                GroupedSection(
                    modifier = Modifier.fades(this, animate),
                    header = listOfNotNull(state.target, state.address?.takeIf { it != state.target })
                        .joinToString(" · "),
                    headerAction = { OpenInButton(links, onOpenLink) },
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatRow(
                            listOf(
                                stringResource(R.string.tool_ping_sent) to stats.sent.toString(),
                                stringResource(R.string.tool_ping_received) to stats.received.toString(),
                                stringResource(R.string.tool_ping_loss) to
                                    stringResource(R.string.tool_percent, "%.0f".format(stats.lossPercent)),
                            ),
                        )
                        StatRow(
                            listOf(
                                stringResource(R.string.tool_ping_min) to timeOrNone(stats.min),
                                stringResource(R.string.tool_ping_avg) to timeOrNone(stats.average),
                                stringResource(R.string.tool_ping_max) to timeOrNone(stats.max),
                            ),
                        )
                        StatRow(
                            listOf(
                                stringResource(R.string.tool_ping_jitter) to timeOrNone(stats.jitter),
                            ),
                        )
                        PingChart(state.replies)
                    }
                }
            }
            item(key = "replies") {
                GroupedSection(Modifier.fades(this, animate), header = stringResource(R.string.tool_ping_replies)) {
                    // Newest first; a long run shows its latest replies.
                    val replies = state.replies.asReversed().take(SHOWN_REPLIES)
                    MovingRows(replies, rowKey = { it.sequence }) { reply ->
                        GroupedRow(
                            title = stringResource(R.string.tool_ping_sequence, reply.sequence),
                            value = when {
                                reply.millis != null && reply.refused ->
                                    stringResource(R.string.tool_ping_refused, resources.millis(reply.millis))
                                reply.millis != null -> resources.millis(reply.millis)
                                reply.failure == PingFailure.Unreachable ->
                                    stringResource(R.string.tool_ping_unreachable)
                                else -> stringResource(R.string.tool_ping_timeout)
                            },
                        )
                    }
                }
            }
        }
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { pingReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_ping_title)) {
        InfoText(stringResource(R.string.intro_ping_what))
        InfoHeading(stringResource(R.string.intro_modes))
        InfoItem(stringResource(R.string.tool_ping_icmp), stringResource(R.string.intro_ping_icmp))
        InfoItem(stringResource(R.string.tool_ping_tcp), stringResource(R.string.intro_ping_tcp))
        InfoHeading(stringResource(R.string.intro_results_heading))
        InfoText(stringResource(R.string.intro_ping_stats))
    }
}

private val PingProblem.message: Int
    get() = when (this) {
        PingProblem.UnknownHost -> R.string.tool_unknown_host
        PingProblem.IcmpBlocked -> R.string.tool_ping_icmp_blocked
        PingProblem.NoRoute -> R.string.tool_ping_no_route
        PingProblem.NeedsLocalAccess, PingProblem.Failed -> R.string.tool_failed
    }

/** Round-trip times as bars, the latest on the right; a missed reply is a short mark in the warning color. */
@Composable
private fun PingChart(replies: List<PingReply>) {
    val colors = AppTheme.colors
    // One more than there is room for, as that is only on its way out at first.
    val shown = replies.takeLast(CHART_BARS + 1)
    val longest = (shown.takeLast(CHART_BARS).mapNotNull { it.millis }.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    // A new bar pushes the others on, and one that is longer than all of them makes them shorter.
    val latest = shown.lastOrNull()?.sequence ?: 0
    val seen by glidingTo(latest.toFloat())
    val top by glidingTo(longest.toFloat())
    val description = stringResource(R.string.tool_ping_chart)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp)
            .clipToBounds()
            .semantics { contentDescription = description },
    ) {
        val slot = size.width / CHART_BARS
        val bar = (slot * 0.7f).coerceAtLeast(1f)
        shown.forEachIndexed { index, reply ->
            val x = size.width - (shown.size - index - (latest - seen)) * slot + (slot - bar) / 2
            val millis = reply.millis
            if (millis == null) {
                drawRoundRect(colors.destructive, Offset(x, size.height - 6f), Size(bar, 6f), CornerRadius(2f))
            } else {
                val height = (millis / top * size.height).toFloat().coerceAtLeast(3f)
                drawRoundRect(colors.accent, Offset(x, size.height - height), Size(bar, height), CornerRadius(3f))
            }
        }
    }
}

private const val CHART_BARS = 40
private const val SHOWN_REPLIES = 100
