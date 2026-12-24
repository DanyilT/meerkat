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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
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
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PickRow
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.net.DnsAnswer
import com.danyt.meerkat.core.net.DnsLookup
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.isOnLocalNetwork
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which DNS server to ask. [address] is null for the network's own and for a custom one. */
enum class DnsServerChoice(val address: String?) {
    Network(null), Cloudflare("1.1.1.1"), Google("8.8.8.8"), Quad9("9.9.9.9"), Custom(null)
}

/** Why a lookup gave no answer. */
enum class DnsProblem { NoServer, BadServer, NoAnswer, NeedsLocalAccess }

@Immutable
data class DnsUiState(
    val name: String = "",
    val type: DnsType = DnsType.A,
    val server: DnsServerChoice = DnsServerChoice.Network,
    val customServer: String = "",
    val networkServer: String? = null,
    val running: Boolean = false,
    val question: String? = null,
    val questionType: DnsType = DnsType.A,
    val answer: DnsAnswer? = null,
    val problem: DnsProblem? = null,
    val answeredAt: Long? = null,
)

class DnsViewModel(
    private val lookup: DnsLookup,
    private val localNetwork: LocalNetwork,
    reportStore: ReportStore,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(DnsUiState(networkServer = networkServer()?.hostAddress))
    val state: StateFlow<DnsUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun setName(name: String) = _state.update { it.copy(name = name, problem = null) }

    fun setType(type: DnsType) = _state.update { it.copy(type = type) }

    fun setServer(server: DnsServerChoice) =
        _state.update { it.copy(server = server, networkServer = networkServer()?.hostAddress, problem = null) }

    fun setCustomServer(text: String) = _state.update { it.copy(customServer = text.trim(), problem = null) }

    fun clearProblem() = _state.update { it.copy(problem = null) }

    private fun networkServer(): InetAddress? = localNetwork.dnsServers().firstOrNull()

    /** Asks the chosen server. See [PingViewModel.start] for [localAccess]. */
    fun look(localAccess: Boolean) {
        val form = _state.value
        if (form.name.isBlank() || form.running) return
        job = viewModelScope.launch {
            val server = when (form.server) {
                DnsServerChoice.Network -> networkServer()
                DnsServerChoice.Custom -> literalAddress(form.customServer)
                else -> form.server.address?.let { literalAddress(it) }
            }
            if (server == null) {
                val problem = if (form.server == DnsServerChoice.Custom) DnsProblem.BadServer else DnsProblem.NoServer
                _state.update { it.copy(problem = problem) }
                return@launch
            }
            // A DNS server on the local network, such as the router, needs the local network permission.
            if (server.isOnLocalNetwork() && !localAccess) {
                _state.update { it.copy(problem = DnsProblem.NeedsLocalAccess) }
                return@launch
            }
            _state.update {
                it.copy(
                    running = true,
                    problem = null,
                    answer = null,
                    question = form.name.trim(),
                    questionType = form.type,
                )
            }
            val answer = try {
                lookup.lookup(form.name, form.type, server)
            } catch (_: IOException) {
                null
            }
            val problem = if (answer == null) DnsProblem.NoAnswer else null
            _state.update {
                it.copy(running = false, answer = answer, problem = problem, answeredAt = System.currentTimeMillis())
            }
        }
    }

    /** An address typed as digits, never a name: looking up the server's name would need DNS itself. */
    private fun literalAddress(text: String): InetAddress? = parseNumericAddress(text)
}

/** DNS lookup: asks a DNS server for a name's records and shows exactly what it answered. */
@Composable
fun DnsScreen(viewModel: DnsViewModel, intros: Intros, onBack: () -> Unit, onOpenReport: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val copy = rememberCopyText()
    val askLocalAccess = rememberLocalAccess { viewModel.look(localAccess = true) }
    LaunchedEffect(state.problem) {
        if (state.problem == DnsProblem.NeedsLocalAccess) {
            viewModel.clearProblem()
            askLocalAccess()
        }
    }
    val focus = LocalFocusManager.current
    val canLook = state.name.isNotBlank() && !state.running
    val look = {
        if (canLook) {
            // The answer comes below the form, where the keyboard is.
            focus.clearFocus()
            viewModel.look(hasLocalNetworkAccess(context))
        }
    }
    val intro = rememberIntro(intros, IntroKeys.DNS)
    val resources = LocalResources.current
    var showReport by rememberSaveable { mutableStateOf(false) }
    AppScaffold(
        title = stringResource(R.string.tool_dns_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
    ) {
        item(key = "form") {
            Column(ToolInset, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = state.name,
                    onValueChange = viewModel::setName,
                    label = stringResource(R.string.tool_dns_name),
                    placeholder = stringResource(R.string.tool_dns_name_placeholder),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { look() }),
                    clearable = true,
                )
            }
        }
        item(key = "options") {
            GroupedSection(modifier = Modifier.padding(top = 12.dp)) {
                PickRow(
                    title = stringResource(R.string.tool_dns_type),
                    options = DnsType.entries,
                    selected = state.type,
                    label = { it.name },
                    onPick = viewModel::setType,
                )
                PickRow(
                    title = stringResource(R.string.tool_dns_server),
                    options = DnsServerChoice.entries,
                    selected = state.server,
                    label = { choice -> serverLabel(choice, state.networkServer) },
                    onPick = viewModel::setServer,
                )
            }
        }
        item(key = "action") {
            Column(ToolInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.server == DnsServerChoice.Custom) {
                    TextField(
                        value = state.customServer,
                        onValueChange = viewModel::setCustomServer,
                        label = stringResource(R.string.tool_dns_custom_server),
                        placeholder = stringResource(R.string.tool_dns_custom_placeholder),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(onSearch = { look() }),
                        clearable = true,
                    )
                }
                PrimaryButton(
                    text = stringResource(if (state.running) R.string.tool_dns_asking else R.string.tool_dns_look_up),
                    onClick = look,
                    enabled = canLook,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.problem?.takeIf { it != DnsProblem.NeedsLocalAccess }?.let { problem ->
                    Note(stringResource(problem.message))
                }
            }
        }
        state.answer?.let { answer ->
            item(key = "answer") {
                GroupedSection(
                    header = stringResource(
                        R.string.tool_dns_answer_header,
                        state.question.orEmpty(),
                        answer.server.hostAddress.orEmpty(),
                        answer.millis,
                    ),
                    footer = answer.code.takeIf { it != 0 }
                        ?.let { stringResource(R.string.tool_dns_code, dnsCodeName(it)) }
                        ?: stringResource(R.string.tool_dns_tcp).takeIf { answer.overTcp },
                ) {
                    if (answer.answers.isEmpty()) GroupedRow(stringResource(answer.emptyMessage))
                    answer.answers.forEach { record -> RecordRow(record, copy) }
                }
            }
            if (answer.answers.isEmpty() && answer.authority.isNotEmpty()) {
                item(key = "authority") {
                    GroupedSection(header = stringResource(R.string.tool_dns_authority)) {
                        answer.authority.forEach { record -> RecordRow(record, copy) }
                    }
                }
            }
        }
    }

    ToolReport(
        // After Android closes the app in the background the sheet's state comes back, but not the result.
        visible = showReport && state.hasReport(),
        viewModel = viewModel,
        report = { dnsReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_dns_title)) {
        InfoText(stringResource(R.string.intro_dns_what))
        InfoHeading(stringResource(R.string.intro_dns_types_heading))
        InfoItem("A, AAAA", stringResource(R.string.intro_dns_a), labelWidth = 70.dp)
        InfoItem("CNAME", stringResource(R.string.intro_dns_cname), labelWidth = 70.dp)
        InfoItem("MX", stringResource(R.string.intro_dns_mx), labelWidth = 70.dp)
        InfoItem("TXT", stringResource(R.string.intro_dns_txt), labelWidth = 70.dp)
        InfoItem("NS", stringResource(R.string.intro_dns_ns), labelWidth = 70.dp)
        InfoItem("SOA", stringResource(R.string.intro_dns_soa), labelWidth = 70.dp)
        InfoItem("PTR", stringResource(R.string.intro_dns_ptr), labelWidth = 70.dp)
        InfoItem("SRV", stringResource(R.string.intro_dns_srv), labelWidth = 70.dp)
        InfoItem("CAA", stringResource(R.string.intro_dns_caa), labelWidth = 70.dp)
        InfoHeading(stringResource(R.string.tool_dns_server))
        InfoText(stringResource(R.string.intro_dns_servers))
    }
}

@Composable
private fun RecordRow(record: DnsRecord, copy: (String) -> Unit) {
    val type = DnsType.of(record.type)?.name ?: record.type.toString()
    GroupedRow(
        title = record.value,
        subtitle = stringResource(R.string.tool_dns_record_info, type, record.name, record.ttl),
        onLongClick = { copy(record.value) },
    )
}

@Composable
private fun serverLabel(choice: DnsServerChoice, network: String?): String = when (choice) {
    DnsServerChoice.Network -> network?.let { stringResource(R.string.tool_dns_server_network_at, it) }
        ?: stringResource(R.string.tool_dns_server_network)
    DnsServerChoice.Custom -> stringResource(R.string.tool_dns_server_custom)
    else -> stringResource(R.string.tool_dns_server_named, choice.name, choice.address.orEmpty())
}

/** Why there are no records in this answer. Its code is named below them. */
private val DnsAnswer.emptyMessage: Int
    get() = when (code) {
        0 -> R.string.tool_dns_none
        3 -> R.string.tool_dns_no_name
        else -> R.string.tool_dns_no_records
    }

private val DnsProblem.message: Int
    get() = when (this) {
        DnsProblem.NoServer -> R.string.tool_dns_no_server
        DnsProblem.BadServer -> R.string.tool_dns_bad_server
        DnsProblem.NoAnswer, DnsProblem.NeedsLocalAccess -> R.string.tool_dns_no_answer
    }
