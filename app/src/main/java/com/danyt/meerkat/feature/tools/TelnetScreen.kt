package com.danyt.meerkat.feature.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppPane
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HideFromScreenshots
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.KeepScreenOn
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PickRow
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroHandle
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.net.BackspaceKey
import com.danyt.meerkat.core.net.EnterKey
import com.danyt.meerkat.core.net.TelnetCommand
import com.danyt.meerkat.core.net.TelnetOptions
import com.danyt.meerkat.core.net.TypingMode
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.rememberLocalAccess
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.terminal.LiveTerminal
import com.danyt.meerkat.core.terminal.SavedCommands
import com.danyt.meerkat.core.terminal.TerminalPane
import com.danyt.meerkat.core.terminal.TerminalViewState
import com.danyt.meerkat.core.text.message
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop

/** Telnet: a form for the host, then a terminal connected to it. */
@Composable
fun TelnetScreen(
    viewModel: TelnetViewModel,
    intros: Intros,
    savedCommands: SavedCommands,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val askLocalAccess = rememberLocalAccess { viewModel.connect(localAccess = true) }
    LaunchedEffect(state.needsLocalAccess) {
        if (state.needsLocalAccess) {
            viewModel.askedForLocalAccess()
            askLocalAccess()
        }
    }
    val connect = { viewModel.connect(hasLocalNetworkAccess(context)) }
    val intro = rememberIntro(intros, IntroKeys.TELNET)
    var showReport by remember { mutableStateOf(false) }
    val terminal = state.terminal
    val view = state.view
    if (terminal != null && view != null) {
        TelnetTerminal(
            state = state,
            terminal = terminal,
            view = view,
            viewModel = viewModel,
            savedCommands = savedCommands,
            onConnect = connect,
            onReport = { showReport = true },
            onOpenLink = onOpenLink,
        )
    } else {
        TelnetForm(state, viewModel, intro, onBack, connect)
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { telnetReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_telnet_title)) {
        InfoText(stringResource(R.string.intro_telnet_what))
        InfoText(stringResource(R.string.intro_telnet_plain))
        InfoHeading(stringResource(R.string.intro_telnet_terminal_heading))
        InfoText(stringResource(R.string.intro_telnet_touch))
        InfoText(stringResource(R.string.intro_telnet_keys))
        InfoHeading(stringResource(R.string.intro_header_heading))
        InfoText(stringResource(R.string.intro_telnet_header))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_telnet_privacy))
    }
}

@Composable
private fun TelnetForm(
    state: TelnetUiState,
    viewModel: TelnetViewModel,
    intro: IntroHandle,
    onBack: () -> Unit,
    onConnect: () -> Unit,
) {
    val connecting = state.phase == TelnetPhase.Connecting
    AppScaffold(
        title = stringResource(R.string.tool_telnet_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = false, onReport = {}) },
    ) {
        item(key = "form") {
            Column(ToolInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WithHostsUsedLast(viewModel.memory, state.host, viewModel::setHost, fits = { it is ToolLink.Ping }) {
                    TextField(
                        value = state.host,
                        onValueChange = viewModel::setHost,
                        label = stringResource(R.string.tool_host),
                        placeholder = stringResource(R.string.tool_host_placeholder),
                        enabled = !connecting,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Go,
                        ),
                        keyboardActions = KeyboardActions(onGo = { onConnect() }),
                        clearable = true,
                    )
                }
                TextField(
                    value = state.port,
                    onValueChange = viewModel::setPort,
                    label = stringResource(R.string.tool_port),
                    enabled = !connecting,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onConnect() }),
                )
            }
        }
        item(key = "options") { TypingOptions(state.options, viewModel::setOptions, enabled = !connecting) }
        item(key = "connect") {
            FormColumn(ToolInset) {
                RunButton(
                    text = stringResource(R.string.tool_connect),
                    isRunning = connecting,
                    onStart = onConnect,
                    onStop = viewModel::disconnect,
                    enabled = state.canConnect,
                )
                Unfolds(connecting) { Note(state.connectingText()) }
                UnfoldsWith(state.problem) { Note(stringResource(it.message)) }
                Note(stringResource(R.string.tool_telnet_warning), icon = AppIcons.Shield)
            }
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun TelnetTerminal(
    state: TelnetUiState,
    terminal: LiveTerminal,
    view: TerminalViewState,
    viewModel: TelnetViewModel,
    savedCommands: SavedCommands,
    onConnect: () -> Unit,
    onReport: () -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val connected = state.phase == TelnetPhase.Connected
    val host = state.run?.host.orEmpty()
    var asking by rememberSaveable { mutableStateOf(false) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    // Leaving would end the connection, so a stray back gesture asks first.
    val leave = { if (connected) asking = true else viewModel.close() }
    BackHandler(onBack = leave)
    // What is on a device's console, such as its configuration, is nobody else's business.
    HideFromScreenshots(active = true)
    // Android ends the connections of an app soon after the display goes dark.
    KeepScreenOn(connected)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.setHidden(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.setHidden(false) }
    // What was asked about one connection has nothing to do with the next.
    LaunchedEffect(connected) {
        if (!connected) {
            asking = false
            showOptions = false
        }
    }
    LaunchedEffect(view) {
        snapshotFlow { view.textSize }.drop(1).debounce(SAVE_SIZE_AFTER_MILLIS).collect(viewModel::setTextSize)
    }
    AppPane(
        title = host,
        onTitleClick = leave,
        actions = {
            Swap(connected) { isConnected ->
                if (isConnected) {
                    IconButton(
                        icon = AppIcons.Tools,
                        contentDescription = stringResource(R.string.tool_telnet_options),
                        onClick = {
                            // The sheet needs the room.
                            keyboard?.hide()
                            showOptions = true
                        },
                    )
                } else {
                    IconButton(
                        icon = AppIcons.Reports,
                        contentDescription = stringResource(R.string.report_button),
                        onClick = onReport,
                        enabled = state.hasReport(),
                    )
                }
            }
            IconButton(
                icon = AppIcons.Close,
                contentDescription = stringResource(if (connected) R.string.tool_disconnect else R.string.action_close),
                onClick = if (connected) viewModel::disconnect else viewModel::close,
            )
        },
    ) {
        TerminalPane(
            terminal = terminal,
            state = view,
            onType = viewModel::type,
            onResize = viewModel::resize,
            enabled = connected,
            saved = savedCommands,
            onOpenLink = onOpenLink,
            footer = { EndedFooter(state, onConnect, onStop = viewModel::disconnect, onDone = viewModel::close) },
        )
    }
    if (showOptions && connected) {
        OptionsSheet(state.options, viewModel, onDismiss = { showOptions = false })
    }
    if (asking && connected) {
        ConfirmDialog(
            title = stringResource(R.string.tool_disconnect_title, host),
            message = stringResource(R.string.tool_telnet_disconnect_message),
            confirmLabel = stringResource(R.string.tool_disconnect),
            onConfirm = {
                asking = false
                viewModel.disconnect()
            },
            onDismiss = { asking = false },
        )
    }
}

/** How typing is treated: in the form, and while connected in a sheet. */
@Composable
private fun TypingOptions(options: TelnetOptions, onChange: (TelnetOptions) -> Unit, enabled: Boolean = true) {
    GroupedSection(
        header = stringResource(R.string.tool_telnet_typing_header),
        footer = stringResource(
            when (options.typing) {
                TypingMode.Automatic -> R.string.tool_telnet_typing_automatic_about
                TypingMode.Line -> R.string.tool_telnet_typing_line_about
                TypingMode.Key -> R.string.tool_telnet_typing_key_about
            },
        ),
    ) {
        PickRow(
            title = stringResource(R.string.tool_telnet_typing),
            options = TypingMode.entries,
            selected = options.typing,
            label = { stringResource(it.label) },
            onPick = { onChange(options.copy(typing = it)) },
            enabled = enabled,
        )
        PickRow(
            title = stringResource(R.string.tool_telnet_enter),
            options = EnterKey.entries,
            selected = options.enter,
            label = { stringResource(it.label) },
            onPick = { onChange(options.copy(enter = it)) },
            enabled = enabled,
        )
        PickRow(
            title = stringResource(R.string.tool_telnet_backspace),
            options = BackspaceKey.entries,
            selected = options.backspace,
            label = { stringResource(it.label) },
            onPick = { onChange(options.copy(backspace = it)) },
            enabled = enabled,
        )
    }
}

/** What can be changed or sent in the middle of a connection. */
@Composable
private fun OptionsSheet(options: TelnetOptions, viewModel: TelnetViewModel, onDismiss: () -> Unit) {
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.tool_telnet_options)) {
        TypingOptions(options, viewModel::setOptions)
        val speaksTelnet = remember { viewModel.speaksTelnet }
        GroupedSection(
            header = stringResource(R.string.tool_telnet_commands),
            footer = stringResource(R.string.tool_telnet_commands_missing).takeIf { !speaksTelnet },
        ) {
            TelnetCommand.entries.forEach { command ->
                GroupedRow(
                    title = stringResource(command.title),
                    subtitle = stringResource(command.about),
                    enabled = speaksTelnet,
                    onClick = {
                        viewModel.send(command)
                        onDismiss()
                    },
                )
            }
        }
    }
}

/** Under the text of a connection that ended: why it did and what to do next, or how the next one is coming on. */
@Composable
private fun EndedFooter(state: TelnetUiState, onConnect: () -> Unit, onStop: () -> Unit, onDone: () -> Unit) {
    val connecting = state.phase == TelnetPhase.Connecting
    Column(ToolInset.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val problem = state.problem
        Note(
            when {
                connecting -> state.connectingText()
                problem != null -> stringResource(problem.message)
                else -> stringResource(
                    when (state.end) {
                        TelnetEnd.Broken -> R.string.tool_telnet_broken
                        TelnetEnd.Background -> R.string.tool_telnet_background
                        TelnetEnd.Server -> R.string.tool_telnet_closed
                        TelnetEnd.User, null -> R.string.tool_telnet_disconnected
                    },
                )
            },
        )
        if (connecting) {
            PrimaryButton(stringResource(R.string.action_stop), onStop, Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.action_done), onDone, Modifier.weight(1f))
                PrimaryButton(stringResource(R.string.tool_connect_again), onConnect, Modifier.weight(1f))
            }
        }
    }
}

// The form cannot change while it connects, so it says where to.
@Composable
private fun TelnetUiState.connectingText() =
    stringResource(R.string.tool_connecting, host.trim(), port.toIntOrNull() ?: 0)

private val EnterKey.label: Int
    get() = when (this) {
        EnterKey.CrLf -> R.string.line_end_crlf
        EnterKey.Cr -> R.string.line_end_cr
        EnterKey.Lf -> R.string.line_end_lf
    }

private val TypingMode.label: Int
    get() = when (this) {
        TypingMode.Automatic -> R.string.tool_telnet_typing_automatic
        TypingMode.Line -> R.string.tool_telnet_typing_line
        TypingMode.Key -> R.string.tool_telnet_typing_key
    }

private val BackspaceKey.label: Int
    get() = when (this) {
        BackspaceKey.Delete -> R.string.tool_telnet_backspace_delete
        BackspaceKey.Backspace -> R.string.tool_telnet_backspace_backspace
    }

private val TelnetCommand.title: Int
    get() = when (this) {
        TelnetCommand.Break -> R.string.telnet_break
        TelnetCommand.Interrupt -> R.string.telnet_interrupt
        TelnetCommand.AbortOutput -> R.string.telnet_abort_output
        TelnetCommand.AreYouThere -> R.string.telnet_are_you_there
    }

private val TelnetCommand.about: Int
    get() = when (this) {
        TelnetCommand.Break -> R.string.telnet_break_about
        TelnetCommand.Interrupt -> R.string.telnet_interrupt_about
        TelnetCommand.AbortOutput -> R.string.telnet_abort_output_about
        TelnetCommand.AreYouThere -> R.string.telnet_are_you_there_about
    }

private const val SAVE_SIZE_AFTER_MILLIS = 600L
