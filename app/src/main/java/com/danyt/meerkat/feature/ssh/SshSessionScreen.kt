package com.danyt.meerkat.feature.ssh

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppPane
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HideFromScreenshots
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.permission.hasPermission
import com.danyt.meerkat.core.permission.openAppSettings
import com.danyt.meerkat.core.permission.rememberPermissionRequest
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.ssh.ShellEnd
import com.danyt.meerkat.core.ssh.SshDetails
import com.danyt.meerkat.core.ssh.SshPhase
import com.danyt.meerkat.core.ssh.SshProblem
import com.danyt.meerkat.core.ssh.SshState
import com.danyt.meerkat.core.ssh.fingerprintOf
import com.danyt.meerkat.core.ssh.keyLabelOf
import com.danyt.meerkat.core.terminal.SavedCommands
import com.danyt.meerkat.core.terminal.TerminalPane
import com.danyt.meerkat.core.terminal.TerminalViewState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop

/**
 * One SSH session: its terminal, and what it wants to know while it connects. Leaving the screen does not end it.
 *
 * @param onNotificationAllowed called once the user has let the app show the notification of a connection.
 */
@Composable
fun SshSessionScreen(
    viewModel: SshSessionViewModel,
    onBack: () -> Unit,
    onEditHost: (id: String) -> Unit,
    onOpenReport: (id: String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
    savedCommands: SavedCommands,
    onNotificationAllowed: () -> Unit,
) {
    val session = viewModel.state
    if (session == null) {
        // Android ended the app in the meantime, and the connection with it.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val state by session.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    var showReport by remember { mutableStateOf(false) }
    // What is on a server's console is nobody else's business.
    HideFromScreenshots(active = true)
    SessionTerminal(
        state = state,
        viewModel = viewModel,
        savedCommands = savedCommands,
        onBack = onBack,
        onEditHost = onEditHost,
        onReport = { showReport = true },
        onOpenLink = onOpenLink,
    )
    state.question?.let { SshQuestionSheet(it, state.host) }
    NotificationExplanation(state, viewModel, onNotificationAllowed)
    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { sshReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
}

@OptIn(FlowPreview::class)
@Composable
private fun SessionTerminal(
    state: SshState,
    viewModel: SshSessionViewModel,
    savedCommands: SavedCommands,
    onBack: () -> Unit,
    onEditHost: (id: String) -> Unit,
    onReport: () -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val connected = state.phase == SshPhase.Connected
    val textSize by viewModel.textSize.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var asking by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val close = {
        viewModel.close()
        onBack()
    }
    LaunchedEffect(connected) {
        if (!connected) {
            asking = false
            showDetails = false
        }
    }
    AppPane(
        title = state.host.label,
        onTitleClick = onBack,
        actions = {
            Swap(connected) { isConnected ->
                if (isConnected) {
                    IconButton(
                        icon = AppIcons.Shield,
                        contentDescription = stringResource(R.string.ssh_details),
                        onClick = {
                            // The sheet needs the room.
                            keyboard?.hide()
                            showDetails = true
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
                onClick = { if (connected) asking = true else close() },
            )
        },
    ) {
        val terminal = state.terminal
        // A new connection has a new terminal, and starts at its end.
        val view = remember(terminal) { TerminalViewState(textSize) }
        LaunchedEffect(view) {
            snapshotFlow { view.textSize }.drop(1).debounce(SAVE_SIZE_AFTER_MILLIS).collect(viewModel::setTextSize)
        }
        TerminalPane(
            terminal = terminal,
            state = view,
            onType = viewModel::type,
            onResize = viewModel::resize,
            enabled = connected,
            saved = savedCommands,
            onOpenLink = onOpenLink,
            footer = { SessionFooter(state, viewModel, onEditHost, onDone = close) },
        )
    }
    if (showDetails) state.details?.let { DetailsSheet(state, it, onDismiss = { showDetails = false }) }
    if (asking && connected) {
        ConfirmDialog(
            title = stringResource(R.string.tool_disconnect_title, state.host.label),
            message = stringResource(R.string.ssh_disconnect_message),
            confirmLabel = stringResource(R.string.tool_disconnect),
            onConfirm = {
                asking = false
                viewModel.disconnect()
            },
            onDismiss = { asking = false },
        )
    }
}

/** Under the text while there is no connection: what is going on, or what went wrong and what to do about it. */
@Composable
private fun SessionFooter(
    state: SshState,
    viewModel: SshSessionViewModel,
    onEditHost: (id: String) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    Column(FormInset.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.phase == SshPhase.Connecting) {
            Note(stringResource(R.string.ssh_connecting, state.host.address))
            PrimaryButton(stringResource(R.string.action_stop), viewModel::disconnect, Modifier.fillMaxWidth())
            return@Column
        }
        Note(state.endText())
        when (state.problem) {
            SshProblem.NoCommonEncryption -> if (!state.host.allowOutdated) {
                SecondaryButton(
                    text = stringResource(R.string.ssh_outdated_allow),
                    onClick = viewModel::connectWithOutdated,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SshProblem.NoLocalAccess -> SecondaryButton(
                text = stringResource(R.string.lan_access_open_settings),
                onClick = { openAppSettings(context) },
                modifier = Modifier.fillMaxWidth(),
            )
            SshProblem.LoginRefused, SshProblem.UnknownHost, SshProblem.NotSsh ->
                if (viewModel.isStored(state.host)) {
                    SecondaryButton(
                        text = stringResource(R.string.ssh_edit),
                        onClick = { onEditHost(state.host.id) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            else -> Unit
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(stringResource(R.string.action_done), onDone, Modifier.weight(1f))
            PrimaryButton(stringResource(R.string.tool_connect_again), viewModel::connect, Modifier.weight(1f))
        }
    }
}

/** Why there is no connection. */
@Composable
private fun SshState.endText(): String {
    val end = end
    val problem = problem
    val said = problemText ?: (end as? ShellEnd.Closed)?.reason
    val text = when {
        problem == SshProblem.NoCommonEncryption && host.allowOutdated -> stringResource(R.string.ssh_no_encryption)
        problem != null -> stringResource(problem.message)
        end is ShellEnd.Exited -> when {
            end.signal != null -> stringResource(R.string.ssh_ended_signal, end.signal.orEmpty())
            (end.status ?: 0) != 0 -> stringResource(R.string.ssh_ended_status, end.status ?: 0)
            else -> stringResource(R.string.ssh_ended)
        }
        end is ShellEnd.Closed -> stringResource(R.string.ssh_ended_closed)
        end is ShellEnd.Broken -> stringResource(R.string.tool_telnet_broken)
        openedAt == null -> stringResource(R.string.ssh_not_connected)
        else -> stringResource(R.string.tool_telnet_disconnected)
    }
    // What the algorithms are called helps nobody who does not know them anyway.
    return if (said == null || problem == SshProblem.NoCommonEncryption) {
        text
    } else {
        stringResource(R.string.ssh_server_said, text, said)
    }
}

private val SshProblem.message: Int
    get() = when (this) {
        SshProblem.UnknownHost -> R.string.tool_unknown_host
        SshProblem.Refused -> R.string.tool_connect_refused
        SshProblem.Timeout -> R.string.tool_connect_timeout
        SshProblem.NoRoute -> R.string.tool_ping_no_route
        SshProblem.NoLocalAccess -> R.string.tool_access_message
        SshProblem.NotSsh -> R.string.ssh_not_ssh
        SshProblem.NoCommonEncryption -> R.string.ssh_only_outdated
        SshProblem.NotTrusted -> R.string.ssh_not_trusted
        SshProblem.LoginRefused -> R.string.ssh_login_refused
        SshProblem.ClosedEarly -> R.string.ssh_closed_early
        SshProblem.NoShell -> R.string.ssh_no_shell
        SshProblem.SecretLost -> R.string.ssh_secret_lost
        SshProblem.Failed -> R.string.tool_failed
    }

/** How the connection is protected. */
@Composable
private fun DetailsSheet(state: SshState, details: SshDetails, onDismiss: () -> Unit) {
    val copy = rememberCopyText()
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.ssh_details)) {
        GroupedSection {
            GroupedRow(stringResource(R.string.ssh_details_server), subtitle = details.server)
            state.address?.let { address ->
                GroupedRow(stringResource(R.string.report_address), value = address, onLongClick = { copy(address) })
            }
            state.openedAt?.let { GroupedRow(stringResource(R.string.ssh_details_since), value = clockTime(it)) }
        }
        GroupedSection(
            header = stringResource(R.string.ssh_details_protection),
            footer = stringResource(R.string.ssh_details_quantum).takeIf { details.isQuantumSafe() },
        ) {
            val fingerprint = fingerprintOf(details.serverKey)
            GroupedRow(
                title = stringResource(R.string.ssh_details_server_key, keyLabelOf(details.serverKey)),
                subtitle = fingerprint,
                onLongClick = { copy(fingerprint) },
            )
            GroupedRow(stringResource(R.string.ssh_details_cipher), subtitle = details.cipher)
            details.mac?.let { GroupedRow(stringResource(R.string.ssh_details_mac), subtitle = it) }
            GroupedRow(stringResource(R.string.ssh_details_exchange), subtitle = details.keyExchange)
        }
    }
}

/** Whether someone who records the connection now cannot decrypt it with a quantum computer later. */
private fun SshDetails.isQuantumSafe() = keyExchange.startsWith("mlkem") || keyExchange.startsWith("sntrup")

/**
 * Tells the user once, with the first connection, what the notification is for, and then asks Android 13 and newer for
 * the permission to show it.
 */
@Composable
private fun NotificationExplanation(state: SshState, viewModel: SshSessionViewModel, onAllowed: () -> Unit) {
    val context = LocalContext.current
    val currentOnAllowed by rememberUpdatedState(onAllowed)
    val explains by viewModel.explainsNotification.collectAsStateWithLifecycle()
    val ask = rememberPermissionRequest(NOTIFICATIONS) { granted -> if (granted) currentOnAllowed() }
    val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !context.hasPermission(NOTIFICATIONS)
    if (needed && explains && state.phase == SshPhase.Connected && state.question == null) {
        ConfirmDialog(
            title = stringResource(R.string.ssh_stay_title),
            message = stringResource(R.string.ssh_stay_message),
            confirmLabel = stringResource(R.string.action_continue),
            dismissLabel = stringResource(R.string.action_not_now),
            onConfirm = {
                viewModel.notificationExplained()
                ask()
            },
            onDismiss = viewModel::notificationExplained,
        )
    }
}

private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
private const val SAVE_SIZE_AFTER_MILLIS = 600L
