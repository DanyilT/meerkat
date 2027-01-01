package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.links.HostRow
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.TraceHop
import com.danyt.meerkat.core.net.Tracer
import com.danyt.meerkat.core.net.nameOf
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.text.millis
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * @property hops the hops found so far, in order.
 * @property names the routers' names from reverse DNS, by address, as they arrive.
 * @property finished true once the trace ended by itself (reached the host, or gave up).
 */
@Immutable
data class TraceUiState(
    val host: String = "",
    val running: Boolean = false,
    val target: String? = null,
    val address: String? = null,
    val hops: List<TraceHop> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val finished: Boolean = false,
    val problem: PingProblem? = null,
    val startedAt: Long? = null,
)

/** @param host filled in from the start, as by a link from another tool. */
class TracerouteViewModel(
    private val tracer: Tracer,
    private val localNetwork: LocalNetwork,
    reportStore: ReportStore,
    val memory: HostMemory,
    host: String? = null,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(TraceUiState(host = host.orEmpty()))
    val state: StateFlow<TraceUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun setHost(host: String) = _state.update { it.copy(host = host, problem = null) }

    /** Clears the last problem, once the screen has acted on it. */
    fun clearProblem() = _state.update { it.copy(problem = null) }

    /** Resolves the host and traces the way to it. See [PingViewModel.start] for [localAccess]. */
    fun start(localAccess: Boolean) {
        val form = _state.value
        if (form.host.isBlank() || form.running) return
        job = viewModelScope.launch {
            _state.update {
                it.copy(
                    running = true,
                    finished = false,
                    problem = null,
                    hops = emptyList(),
                    target = form.host.trim(),
                    address = null,
                    startedAt = System.currentTimeMillis(),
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
            tracer.trace(address).collect { hop ->
                _state.update { it.copy(hops = it.hops + hop) }
                hop.address?.let(::lookUpName)
            }
            _state.update { it.copy(running = false, finished = true) }
        }
    }

    /** Names a router by reverse DNS, in the background, so the trace does not wait for it. */
    private fun lookUpName(address: InetAddress) {
        val key = address.hostAddress ?: return
        if (key in _state.value.names) return
        viewModelScope.launch {
            val name = withTimeoutOrNull(NAME_TIMEOUT_MILLIS) { nameOf(address) }
            if (name != null) _state.update { it.copy(names = it.names + (key to name)) }
        }
    }

    fun stop() {
        job?.cancel()
        _state.update { it.copy(running = false) }
    }

    fun clear() = _state.update { TraceUiState(it.host) }

    private companion object {
        const val NAME_TIMEOUT_MILLIS = 3_000L
    }
}

/** Where to go on with a router or the host itself. Another trace to them would only show the same way again. */
private fun traceLinks(host: String, address: String? = null) =
    hostLinks(host, address).filterNot { it is ToolLink.Traceroute }

/** Traceroute: the routers between this device and a host, hop by hop, with their response times. */
@Composable
fun TracerouteScreen(
    viewModel: TracerouteViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val askLocalAccess = rememberLocalAccess { viewModel.start(localAccess = true) }
    LaunchedEffect(state.problem) {
        if (state.problem == PingProblem.NeedsLocalAccess) {
            viewModel.clearProblem()
            askLocalAccess()
        }
    }
    val start = { viewModel.start(hasLocalNetworkAccess(context)) }
    val intro = rememberIntro(intros, IntroKeys.TRACEROUTE)
    var showReport by remember { mutableStateOf(false) }
    AppScaffold(
        title = stringResource(R.string.tool_traceroute_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
        outcome = RunOutcome.Found.takeIf { state.hasReport() && state.finished },
    ) {
        item(key = "form") {
            Column(ToolInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WithHostsUsedLast(
                    memory = viewModel.memory,
                    value = state.host,
                    onPick = viewModel::setHost,
                    fits = { it is ToolLink.Traceroute },
                ) {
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
                if (state.running) {
                    PrimaryButton(
                        text = stringResource(R.string.action_stop),
                        onClick = viewModel::stop,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    PrimaryButton(
                        text = stringResource(R.string.tool_traceroute_start),
                        onClick = start,
                        enabled = state.host.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                state.problem?.takeIf { it != PingProblem.NeedsLocalAccess }?.let { problem ->
                    val message = if (problem == PingProblem.UnknownHost) {
                        R.string.tool_unknown_host
                    } else {
                        R.string.tool_failed
                    }
                    Note(stringResource(message))
                }
            }
        }
        if (state.hops.isNotEmpty() || state.running) {
            item(key = "hops") {
                val last = state.hops.lastOrNull()
                val footer = when {
                    state.running -> stringResource(R.string.tool_traceroute_running)
                    last?.reached == true -> pluralStringResource(R.plurals.tool_traceroute_reached, last.ttl, last.ttl)
                    last?.unreachable == true -> stringResource(R.string.tool_traceroute_unreachable)
                    state.finished ->
                        pluralStringResource(R.plurals.tool_traceroute_gave_up, state.hops.size, state.hops.size)
                    else -> stringResource(R.string.tool_traceroute_stopped)
                }
                GroupedSection(
                    header = listOfNotNull(state.target, state.address?.takeIf { it != state.target })
                        .joinToString(" · "),
                    headerAction = { OpenInButton(traceLinks(state.target.orEmpty(), state.address), onOpenLink) },
                    footer = footer,
                ) {
                    state.hops.forEach { hop ->
                        val address = hop.address?.hostAddress
                        val times = hop.millis.joinToString("  ") { millis ->
                            millis?.let(resources::millis) ?: resources.getString(R.string.tool_no_answer)
                        }
                        val title = stringResource(
                            R.string.tool_traceroute_hop,
                            hop.ttl,
                            address ?: stringResource(R.string.tool_traceroute_silent),
                        )
                        val about = listOfNotNull(address?.let { state.names[it] }, times).joinToString("\n")
                        if (address == null) {
                            GroupedRow(title, subtitle = about)
                        } else {
                            HostRow(title, traceLinks(address), onOpenLink, subtitle = about, copyText = address)
                        }
                    }
                }
            }
        }
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { traceReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_traceroute_title)) {
        InfoText(stringResource(R.string.intro_traceroute_what))
        InfoText(stringResource(R.string.intro_traceroute_silent))
        InfoText(stringResource(R.string.intro_traceroute_versions))
    }
}
