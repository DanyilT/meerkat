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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.FieldButton
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.MenuItem
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PickRow
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.DnsServerField
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.links.HostRow
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.links.recordLinks
import com.danyt.meerkat.core.net.DnsAnswer
import com.danyt.meerkat.core.net.DnsLookup
import com.danyt.meerkat.core.net.DnsRecord
import com.danyt.meerkat.core.net.DnsServers
import com.danyt.meerkat.core.net.DnsType
import com.danyt.meerkat.core.net.LocalNetwork
import com.danyt.meerkat.core.net.dnsServerAt
import com.danyt.meerkat.core.net.holds
import com.danyt.meerkat.core.net.isOnLinkOnly
import com.danyt.meerkat.core.net.parseNumericAddress
import com.danyt.meerkat.core.net.withPublic
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.settings.DnsServer
import com.danyt.meerkat.core.text.dnsCodeName
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which DNS server to ask: the network's own, one of a list, or one that is typed. */
@Immutable
sealed interface DnsServerChoice {
    data object Network : DnsServerChoice
    data class Listed(val server: DnsServer) : DnsServerChoice
    data object Custom : DnsServerChoice
}

/**
 * The same choice after the user's list of servers has changed from [old] to [new]. One that was edited there is asked
 * at its new address, and the network's own takes the place of one that was removed.
 */
internal fun DnsServerChoice.follow(old: List<DnsServer>, new: List<DnsServer>): DnsServerChoice {
    if (this !is DnsServerChoice.Listed) return this
    val same = new.withPublic().firstOrNull { it.address == server.address }
    val place = old.indexOf(server)
    val edited = if (place >= 0 && old.size == new.size) new[place] else null
    return (same ?: edited)?.let(DnsServerChoice::Listed) ?: DnsServerChoice.Network
}

/** Why a lookup gave no answer. */
enum class DnsProblem { BadName, NoServer, BadServer, LinkLocalServer, NoAnswer, NeedsLocalAccess }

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
) {
    companion object {
        /**
         * The form for a question about [name], where that is given, to the server at [server], or else to the
         * network's own. An address is asked for its name.
         *
         * @param saved the user's own servers, one of which this can be.
         */
        fun of(name: String?, server: String?, saved: List<DnsServer> = emptyList()): DnsUiState {
            val choice = when (server) {
                null -> DnsServerChoice.Network
                else -> saved.withPublic().firstOrNull { it.address == server }
                    ?.let(DnsServerChoice::Listed) ?: DnsServerChoice.Custom
            }
            return DnsUiState(
                name = name.orEmpty(),
                type = if (name != null && parseNumericAddress(name) != null) DnsType.PTR else DnsType.A,
                server = choice,
                customServer = server.takeIf { choice == DnsServerChoice.Custom }.orEmpty(),
            )
        }
    }
}

/** @param name and [server] filled in from the start, as by a link from another tool. */
class DnsViewModel(
    private val lookup: DnsLookup,
    private val localNetwork: LocalNetwork,
    reportStore: ReportStore,
    val memory: HostMemory,
    private val servers: DnsServers,
    name: String? = null,
    server: String? = null,
) : ReportingViewModel(reportStore) {
    /** The user's own servers. */
    val saved: StateFlow<List<DnsServer>> = servers.saved

    private val _state = MutableStateFlow(
        DnsUiState.of(name, server, servers.saved.value).copy(networkServer = networkServer()?.hostAddress),
    )
    val state: StateFlow<DnsUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            var old = servers.saved.value
            servers.saved.collect { new ->
                _state.update { it.copy(server = it.server.follow(old, new)) }
                old = new
            }
        }
    }

    fun setName(name: String) = _state.update { it.copy(name = name, problem = null) }

    fun setType(type: DnsType) = _state.update { it.copy(type = type) }

    fun setServer(server: DnsServerChoice) =
        _state.update { it.copy(server = server, networkServer = networkServer()?.hostAddress, problem = null) }

    fun setCustomServer(text: String) = _state.update { it.copy(customServer = text.trim(), problem = null) }

    /** Puts the typed server into the user's list. It is still the one to be asked. */
    fun saveCustomServer() {
        val server = dnsServerAt(_state.value.customServer) ?: return
        if (!servers.save(server)) return
        _state.update { it.copy(server = DnsServerChoice.Listed(server), customServer = "") }
    }

    fun clearProblem() = _state.update { it.copy(problem = null) }

    fun clear() = _state.update { it.copy(question = null, answer = null, problem = null, answeredAt = null) }

    private fun networkServer(): InetAddress? = localNetwork.dnsServers().firstOrNull()

    /** Asks the chosen server. See [PingViewModel.start] for [localAccess]. */
    fun look(localAccess: Boolean) {
        val form = _state.value
        if (form.name.isBlank() || job?.isActive == true) return
        job = viewModelScope.launch {
            val server = when (form.server) {
                DnsServerChoice.Network -> networkServer()
                DnsServerChoice.Custom ->
                    literalAddress(form.customServer).takeUnless { isOnLinkOnly(form.customServer) }
                is DnsServerChoice.Listed -> literalAddress(form.server.server.address)
            }
            if (server == null) {
                val problem = when {
                    form.server != DnsServerChoice.Custom -> DnsProblem.NoServer
                    isOnLinkOnly(form.customServer) -> DnsProblem.LinkLocalServer
                    else -> DnsProblem.BadServer
                }
                _state.update { it.copy(problem = problem) }
                return@launch
            }
            // A DNS server on the local network, such as the router, needs the local network permission.
            if (!localAccess && withContext(Dispatchers.IO) { localNetwork.isLocal(server) }) {
                _state.update { it.copy(problem = DnsProblem.NeedsLocalAccess) }
                return@launch
            }
            // The network's own server can be another one than when the screen was opened.
            val asked = server.hostAddress.takeIf { form.server == DnsServerChoice.Network }
            _state.update {
                it.copy(
                    running = true,
                    problem = null,
                    answer = null,
                    question = form.name.trim(),
                    questionType = form.type,
                    networkServer = asked ?: it.networkServer,
                )
            }
            var problem: DnsProblem? = null
            val answer = try {
                lookup.lookup(form.name, form.type, server)
            } catch (_: UnknownHostException) {
                problem = DnsProblem.BadName
                null
            } catch (_: IOException) {
                problem = DnsProblem.NoAnswer
                null
            }
            // Not one that does not exist, as after a slip of the finger.
            if (answer?.answers?.isNotEmpty() == true) memory.used(form.name)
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
fun DnsScreen(
    viewModel: DnsViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
    onEditServers: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val context = LocalContext.current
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
    var showReport by remember { mutableStateOf(false) }
    val animate = AppTheme.animationsEnabled
    AppScaffold(
        title = stringResource(R.string.tool_dns_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
        outcome = RunOutcome.Found.takeIf { state.hasReport() },
    ) {
        item(key = "form") {
            Column(ToolInset, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WithHostsUsedLast(viewModel.memory, state.name, viewModel::setName, fits = { it is ToolLink.Dns }) {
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
                    options = listOf(DnsServerChoice.Network) +
                        saved.withPublic().map(DnsServerChoice::Listed) + DnsServerChoice.Custom,
                    selected = state.server,
                    label = { choice -> serverLabel(choice, state.networkServer) },
                    onPick = viewModel::setServer,
                    more = { close ->
                        MenuItem(
                            text = stringResource(R.string.dns_servers_edit_list),
                            icon = AppIcons.Edit,
                            onClick = {
                                close()
                                onEditServers()
                            },
                        )
                    },
                )
            }
        }
        item(key = "action") {
            FormColumn(ToolInset.padding(bottom = 22.dp)) {
                Unfolds(state.server == DnsServerChoice.Custom) {
                    DnsServerField(
                        value = state.customServer,
                        onValueChange = viewModel::setCustomServer,
                        label = stringResource(R.string.tool_dns_custom_server),
                        // The note below says so once somebody has tried.
                        isWrong = false,
                        imeAction = ImeAction.Search,
                        keyboardActions = KeyboardActions(onSearch = { look() }),
                        trailing = {
                            Unfolds(state.canSaveServer(saved), sideways = true) {
                                FieldButton(
                                    icon = AppIcons.ServerAdd,
                                    contentDescription = stringResource(R.string.dns_server_save),
                                    onClick = viewModel::saveCustomServer,
                                )
                            }
                        },
                    )
                }
                PrimaryButton(
                    text = stringResource(if (state.running) R.string.tool_dns_asking else R.string.tool_dns_look_up),
                    onClick = look,
                    enabled = canLook,
                    modifier = Modifier.fillMaxWidth(),
                )
                UnfoldsWith(state.problem?.takeIf { it != DnsProblem.NeedsLocalAccess }) { problem ->
                    Note(stringResource(problem.message))
                }
            }
        }
        state.answer?.let { answer ->
            // The next question goes to the server that gave this answer.
            val asked = answer.server.hostAddress.takeIf { it != state.networkServer }
            val follow = { link: ToolLink -> onOpenLink(if (link is ToolLink.Dns) link.copy(server = asked) else link) }
            item(key = "answer") {
                GroupedSection(
                    modifier = Modifier.fades(this, animate),
                    header = stringResource(
                        R.string.tool_dns_answer_header,
                        state.question.orEmpty(),
                        answer.server.hostAddress.orEmpty(),
                        answer.millis,
                    ),
                    headerAction = {
                        val question = state.question.orEmpty()
                        // A name that does not exist leads nowhere. An address without a name still does.
                        val leads = answer.code == 0 || parseNumericAddress(question) != null
                        val links = if (leads) hostLinks(question).filterNot { it is ToolLink.Dns } else emptyList()
                        OpenInButton(links, onOpenLink)
                    },
                    footer = answer.code.takeIf { it != 0 }
                        ?.let { stringResource(R.string.tool_dns_code, dnsCodeName(it)) }
                        ?: stringResource(R.string.tool_dns_tcp).takeIf { answer.overTcp },
                ) {
                    if (answer.answers.isEmpty()) GroupedRow(stringResource(answer.emptyMessage))
                    answer.answers.forEach { record -> RecordRow(record, follow) }
                }
            }
            if (answer.answers.isEmpty() && answer.authority.isNotEmpty()) {
                item(key = "authority") {
                    GroupedSection(
                        modifier = Modifier.fades(this, animate),
                        header = stringResource(R.string.tool_dns_authority),
                    ) {
                        answer.authority.forEach { record -> RecordRow(record, follow) }
                    }
                }
            }
        }
    }

    ToolReport(
        visible = showReport,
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
private fun RecordRow(record: DnsRecord, onOpenLink: (ToolLink) -> Unit) {
    val type = DnsType.of(record.type)
    HostRow(
        title = record.value,
        links = recordLinks(type, record.value),
        onOpen = onOpenLink,
        subtitle = stringResource(
            R.string.tool_dns_record_info,
            type?.name ?: record.type.toString(),
            record.name,
            record.ttl,
        ),
    )
}

@Composable
private fun serverLabel(choice: DnsServerChoice, network: String?): String = when (choice) {
    DnsServerChoice.Network -> network?.let { stringResource(R.string.tool_dns_server_network_at, it) }
        ?: stringResource(R.string.tool_dns_server_network)
    DnsServerChoice.Custom -> stringResource(R.string.tool_dns_server_custom)
    is DnsServerChoice.Listed -> choice.server.run {
        if (name.isBlank()) address else stringResource(R.string.tool_dns_server_named, name, address)
    }
}

/** Whether the typed server can be saved, and is not on the list already. */
private fun DnsUiState.canSaveServer(saved: List<DnsServer>) =
    dnsServerAt(customServer) != null && !saved.withPublic().holds(customServer)

/** Why there are no records in this answer. Its code is named below them. */
private val DnsAnswer.emptyMessage: Int
    get() = when (code) {
        0 -> R.string.tool_dns_none
        3 -> R.string.tool_dns_no_name
        else -> R.string.tool_dns_no_records
    }

private val DnsProblem.message: Int
    get() = when (this) {
        DnsProblem.BadName -> R.string.tool_dns_bad_name
        DnsProblem.NoServer -> R.string.tool_dns_no_server
        DnsProblem.BadServer -> R.string.tool_dns_bad_server
        DnsProblem.LinkLocalServer -> R.string.dns_server_link_local
        DnsProblem.NoAnswer, DnsProblem.NeedsLocalAccess -> R.string.tool_dns_no_answer
    }
