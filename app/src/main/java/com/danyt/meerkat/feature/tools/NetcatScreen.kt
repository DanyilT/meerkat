package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.Corners
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HeaderButton
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoItem
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.KeepScreenOn
import com.danyt.meerkat.core.design.LeaveEffect
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PickPill
import com.danyt.meerkat.core.design.PickRow
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.comingItems
import com.danyt.meerkat.core.design.onHold
import com.danyt.meerkat.core.design.rememberComingRows
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.net.NetcatData
import com.danyt.meerkat.core.net.NetcatEntry
import com.danyt.meerkat.core.net.NetcatNote
import com.danyt.meerkat.core.net.NetcatSession
import com.danyt.meerkat.core.net.NetcatStatus
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.text.bytes
import com.danyt.meerkat.core.text.describe
import com.danyt.meerkat.core.text.formatHexInput
import com.danyt.meerkat.core.text.hexListing
import com.danyt.meerkat.core.text.message
import com.danyt.meerkat.core.text.readableText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Netcat: a raw TCP or UDP connection, opened from here or waited for, with everything that passes through it. */
@Composable
fun NetcatScreen(viewModel: NetcatViewModel, intros: Intros, onBack: () -> Unit, onOpenReport: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val askLocalAccess = rememberLocalAccess { viewModel.start(localAccess = true) }
    LaunchedEffect(state.problem) {
        if (state.problem == NetcatProblem.NeedsLocalAccess) {
            viewModel.clearProblem()
            askLocalAccess()
        }
    }
    // Android ends the connections of an app soon after the display goes dark, and waiting takes a while.
    KeepScreenOn(state.running)
    LeaveEffect(viewModel::leaveScreen)
    val intro = rememberIntro(intros, IntroKeys.NETCAT)
    var showReport by remember { mutableStateOf(false) }
    val copy = rememberCopyText()
    val clock = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val entries = state.record.entries
    val log = rememberComingRows(remember(entries) { entries.asReversed() }) { it.id }
    AppScaffold(
        title = stringResource(R.string.tool_netcat_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
    ) {
        item(key = "top") {
            Swap(state, key = { it.running }) { shown ->
                if (shown.running) {
                    Column {
                        SessionPanel(shown, viewModel)
                        Unfolds(shown.status.phase == NetcatStatus.Phase.Open && !shown.status.weFinished) {
                            SendPanel(shown, viewModel)
                        }
                    }
                } else {
                    NetcatForm(shown, viewModel) { viewModel.start(hasLocalNetworkAccess(context)) }
                }
            }
        }
        item(key = "log") { UnfoldsWith(state.takeIf { entries.isNotEmpty() }) { LogHeader(it, viewModel) } }
        // Newest first, right under what is typed.
        comingItems(key = "entries", rows = log) { entry -> LogEntry(entry, state.showHex, clock, onCopy = copy) }
        item(key = "shortened") {
            Unfolds(state.record.shortened) {
                Note(stringResource(R.string.tool_netcat_shortened), ToolInset.padding(top = 8.dp))
            }
        }
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { netcatReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_netcat_title)) {
        InfoText(stringResource(R.string.intro_netcat_what))
        InfoHeading(stringResource(R.string.intro_modes))
        InfoItem(stringResource(R.string.tool_netcat_connect), stringResource(R.string.intro_netcat_connect))
        InfoItem(stringResource(R.string.tool_netcat_listen), stringResource(R.string.intro_netcat_listen))
        InfoItem(stringResource(R.string.tool_netcat_finish), stringResource(R.string.intro_netcat_finish))
        InfoHeading(stringResource(R.string.intro_netcat_uses_heading))
        InfoText(stringResource(R.string.intro_netcat_uses))
        InfoHeading(stringResource(R.string.intro_header_heading))
        InfoText(stringResource(R.string.intro_netcat_header))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_netcat_privacy))
    }
}

@Composable
private fun NetcatForm(state: NetcatUiState, viewModel: NetcatViewModel, onStart: () -> Unit) {
    FormColumn(ToolInset.padding(bottom = 22.dp)) {
        SegmentedControl(
            options = listOf(stringResource(R.string.tool_netcat_connect), stringResource(R.string.tool_netcat_listen)),
            selectedIndex = state.role.ordinal,
            onSelected = { viewModel.setRole(NetcatRole.entries[it]) },
        )
        SegmentedControl(
            options = listOf(stringResource(R.string.ports_tcp), stringResource(R.string.ports_udp)),
            selectedIndex = state.protocol.ordinal,
            onSelected = { viewModel.setProtocol(Protocol.entries[it]) },
        )
        Swap(state.role) { role ->
            FormColumn {
                if (role == NetcatRole.Connect) {
                    ConnectFields(state, viewModel, onStart)
                } else {
                    ListenField(state, viewModel, onStart)
                }
            }
        }
        PrimaryButton(
            text = stringResource(
                if (state.role == NetcatRole.Connect) R.string.tool_connect else R.string.tool_netcat_start_listening,
            ),
            onClick = onStart,
            enabled = state.canStart,
            modifier = Modifier.fillMaxWidth(),
        )
        UnfoldsWith(state.connectProblem) { Note(stringResource(it.message)) }
        val problem = when (state.problem) {
            NetcatProblem.PortInUse -> R.string.tool_netcat_port_in_use
            NetcatProblem.NoNetwork -> R.string.tool_netcat_no_network
            NetcatProblem.NeedsLocalAccess, null -> null
        }
        UnfoldsWith(problem) { Note(stringResource(it)) }
        Unfolds(state.role == NetcatRole.Listen) {
            Note(stringResource(R.string.tool_netcat_listen_about), icon = AppIcons.Shield)
        }
    }
}

/** Where to connect to. */
@Composable
private fun ConnectFields(state: NetcatUiState, viewModel: NetcatViewModel, onStart: () -> Unit) {
    WithHostsUsedLast(viewModel.memory, state.host, viewModel::setHost, fits = { it is ToolLink.Ping }) {
        TextField(
            value = state.host,
            onValueChange = viewModel::setHost,
            label = stringResource(R.string.tool_host),
            placeholder = stringResource(R.string.tool_host_placeholder),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
            clearable = true,
        )
    }
    TextField(
        value = state.port,
        onValueChange = viewModel::setPort,
        label = stringResource(R.string.tool_port),
        placeholder = stringResource(R.string.tool_netcat_port_placeholder),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onStart() }),
    )
}

/** Where to wait for others. */
@Composable
private fun ListenField(state: NetcatUiState, viewModel: NetcatViewModel, onStart: () -> Unit) {
    val tooLow = (state.listenPort.toIntOrNull() ?: 0) in 1 until NetcatSession.MIN_LISTEN_PORT
    TextField(
        value = state.listenPort,
        onValueChange = viewModel::setListenPort,
        label = stringResource(R.string.tool_port),
        // Not while the first digits of a longer number are typed.
        error = stringResource(R.string.tool_netcat_low_port).takeIf { tooLow && state.listenPort.length > 2 },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onStart() }),
    )
}

/**
 * What is open right now, and the way to close it. Kept low, like everything above the log: with the keyboard open
 * there has to be room for the answer to what was just sent.
 */
@Composable
private fun SessionPanel(state: NetcatUiState, viewModel: NetcatViewModel) {
    val run = state.run ?: return
    val status = state.status
    val protocol = stringResource(run.protocol.label)
    val listening = run.role == NetcatRole.Listen
    val connected = status.phase == NetcatStatus.Phase.Open
    GroupedSection(
        header = if (listening) stringResource(R.string.tool_netcat_listening, protocol, run.port) else protocol,
        headerAction = {
            // Both are about a connection. UDP has none.
            if (run.protocol == Protocol.Tcp && status.canSend) {
                if (listening) {
                    HeaderButton(stringResource(R.string.tool_netcat_let_go), viewModel::letGo)
                } else {
                    HeaderButton(stringResource(R.string.tool_netcat_finish), viewModel::finishSending)
                }
            }
        },
        footer = when {
            status.theyFinished && !status.weFinished -> stringResource(R.string.tool_netcat_they_finished)
            listening && !connected -> stringResource(R.string.tool_netcat_listening_footer)
            else -> null
        },
    ) {
        Swap(status, key = { Triple(it.peers.size > 1, it.phase == NetcatStatus.Phase.Open, listening) }) { shown ->
            when {
                shown.peers.size > 1 -> PickRow(
                    title = stringResource(R.string.tool_netcat_answer_to),
                    options = shown.peers,
                    selected = shown.peer.orEmpty(),
                    label = { it },
                    onPick = viewModel::answer,
                )
                shown.phase == NetcatStatus.Phase.Open ->
                    GroupedRow(stringResource(R.string.tool_netcat_connected), value = shown.peer)
                listening -> Column {
                    state.ownAddresses.forEach { address ->
                        val command = if (run.protocol == Protocol.Udp) "nc -u" else "nc"
                        GroupedRow(
                            title = address,
                            subtitle = stringResource(R.string.tool_netcat_from_there, "$command $address ${run.port}"),
                        )
                    }
                }
                else -> GroupedRow(
                    title = stringResource(R.string.tool_netcat_connecting),
                    value = stringResource(R.string.report_host_port, run.host.orEmpty(), run.port),
                )
            }
        }
    }
    PrimaryButton(
        text = stringResource(if (listening) R.string.tool_netcat_stop_listening else R.string.tool_disconnect),
        onClick = viewModel::stop,
        modifier = ToolInset.fillMaxWidth().padding(bottom = 12.dp),
    )
}

/** The field for what to send, and how it is meant: as text with a line ending, or as bytes in hex. */
@Composable
private fun SendPanel(state: NetcatUiState, viewModel: NetcatViewModel) {
    val ready = state.draftBytes != null && state.status.canSend && !state.sending
    Column(ToolInset.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextField(
            value = state.draft,
            onValueChange = viewModel::setDraft,
            placeholder = stringResource(
                if (state.draftHex) R.string.tool_netcat_hex_placeholder else R.string.tool_netcat_text_placeholder,
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (state.draftHex) KeyboardType.Ascii else KeyboardType.Text,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { viewModel.send() }),
            // Always there: with and without one are two different fields, and switching would close the keyboard.
            transformInput = if (state.draftHex) ::formatHexInput else { _, text -> text },
            trailing = {
                IconButton(
                    icon = AppIcons.Send,
                    contentDescription = stringResource(R.string.tool_netcat_send),
                    onClick = viewModel::send,
                    enabled = ready,
                )
            },
        )
        Row {
            TextOrHex(state.draftHex, viewModel::setDraftHex, Modifier.weight(1f))
            Unfolds(!state.draftHex, Modifier.padding(start = 10.dp), sideways = true) {
                PickPill(
                    text = if (state.ending == LineEnding.None) {
                        stringResource(R.string.tool_netcat_no_ending)
                    } else {
                        stringResource(R.string.tool_netcat_ending, stringResource(state.ending.label))
                    },
                    options = LineEnding.entries,
                    selected = state.ending,
                    label = { stringResource(it.label) },
                    onPick = viewModel::setEnding,
                )
            }
        }
    }
}

@Composable
private fun TextOrHex(hex: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SegmentedControl(
        options = listOf(stringResource(R.string.data_as_text), stringResource(R.string.data_as_hex)),
        selectedIndex = if (hex) 1 else 0,
        onSelected = { onChange(it == 1) },
        modifier = modifier,
    )
}

/** Above the log: how much went through and how to show it, and once it is over, which session it belongs to. */
@Composable
private fun LogHeader(state: NetcatUiState, viewModel: NetcatViewModel) {
    val run = state.run ?: return
    val resources = LocalResources.current
    val colors = AppTheme.colors
    FormColumn(ToolInset.padding(bottom = 8.dp), gap = 8.dp) {
        // The form above may say something else by now.
        Unfolds(!state.running) {
            Text(
                text = resources.netcatTitle(run),
                style = AppTheme.typography.headline,
                fontWeight = FontWeight.SemiBold,
                color = colors.label,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                listOf(
                    R.string.tool_netcat_sent to state.record.sent,
                    R.string.tool_netcat_received to state.record.received,
                ).forEach { (text, count) ->
                    Text(
                        text = stringResource(text, resources.bytes(count)),
                        style = AppTheme.typography.caption,
                        color = colors.secondaryLabel,
                        maxLines = 1,
                    )
                }
            }
            TextOrHex(state.showHex, viewModel::setShowHex, Modifier.weight(1f))
        }
    }
}

/** One entry of the log: data in a card, or a short note between the cards. Holding it copies the text. */
@Composable
private fun LogEntry(entry: NetcatEntry, showHex: Boolean, clock: SimpleDateFormat, onCopy: (String) -> Unit) {
    val colors = AppTheme.colors
    val resources = LocalResources.current
    val time = remember(entry.id) { clock.format(Date(entry.time)) }
    when (entry) {
        is NetcatNote -> Text(
            text = "$time · ${resources.describe(entry)}",
            style = AppTheme.typography.caption,
            color = colors.secondaryLabel,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
        )
        is NetcatData -> {
            val shape = RoundedCornerShape(Corners.Menu)
            // The rest of a very long packet is counted here and is whole in the report.
            val hidden = entry.bytes.size - SHOWN_BYTES
            fun textOf(bytes: ByteArray) = if (showHex) hexListing(bytes) else readableText(bytes).trimEnd('\n')
            val text = remember(entry, showHex) {
                textOf(if (hidden > 0) entry.bytes.copyOf(SHOWN_BYTES) else entry.bytes)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(shape)
                    .background(if (entry.sent) colors.accent.copy(alpha = SENT_FILL) else colors.card)
                    .border(1.dp, colors.outline, shape)
                    // All of it, also what is not shown.
                    .onHold { onCopy(textOf(entry.bytes)) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(if (entry.sent) R.string.tool_ping_sent else R.string.tool_ping_received),
                        style = AppTheme.typography.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = if (entry.sent) colors.accent else colors.secondaryLabel,
                    )
                    Text(
                        text = listOfNotNull(resources.bytes(entry.bytes.size.toLong()), entry.peer, time)
                            .joinToString(" · "),
                        style = AppTheme.typography.caption,
                        color = colors.secondaryLabel,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                }
                if (text.isNotEmpty()) {
                    Text(
                        text = text,
                        style = AppTheme.typography.raw,
                        color = colors.label,
                    )
                }
                if (hidden > 0) {
                    Text(
                        text = stringResource(R.string.tool_netcat_more, resources.bytes(hidden.toLong())),
                        style = AppTheme.typography.caption,
                        color = colors.secondaryLabel,
                    )
                }
            }
        }
    }
}

internal val Protocol.label: Int
    get() = when (this) {
        Protocol.Tcp -> R.string.ports_tcp
        Protocol.Udp -> R.string.ports_udp
    }

internal val LineEnding.label: Int
    get() = when (this) {
        LineEnding.None -> R.string.line_end_none
        LineEnding.Lf -> R.string.line_end_lf
        LineEnding.CrLf -> R.string.line_end_crlf
        LineEnding.Cr -> R.string.line_end_cr
    }

private const val SHOWN_BYTES = 4 * 1024
private const val SENT_FILL = 0.1f
