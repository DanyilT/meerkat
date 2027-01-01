package com.danyt.meerkat.feature.ssh

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.ssh.SshBook
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshPhase
import com.danyt.meerkat.core.ssh.SshSession
import com.danyt.meerkat.core.ssh.SshState
import java.util.Date

/** The side padding of a form, matching grouped sections. */
internal val FormInset = Modifier.padding(horizontal = 16.dp)

/** SSH: the open sessions, the stored servers, and the way to the keys. */
@Composable
fun SshScreen(
    viewModel: SshViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenSession: (id: String) -> Unit,
    onNewHost: () -> Unit,
    onEditHost: (id: String) -> Unit,
    onOpenKeys: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val intro = rememberIntro(intros, IntroKeys.SSH)
    var closing by rememberSaveable { mutableStateOf<String?>(null) }
    SshContent(
        state = state,
        onBack = onBack,
        onReload = viewModel::load,
        onInfo = intro.open.takeIf { intro.enabled },
        onOpenSession = onOpenSession,
        onCloseSession = { session ->
            if (session.state.value.isActive) closing = session.id else viewModel.close(session)
        },
        onConnect = { host -> onOpenSession(viewModel.open(host).id) },
        onNewHost = onNewHost,
        onEditHost = onEditHost,
        onOpenKeys = onOpenKeys,
    )

    state.sessions.firstOrNull { it.first.id == closing }?.let { (session, shown) ->
        ConfirmDialog(
            title = stringResource(R.string.tool_disconnect_title, shown.host.label),
            message = stringResource(R.string.ssh_disconnect_message),
            confirmLabel = stringResource(R.string.tool_disconnect),
            onConfirm = {
                closing = null
                viewModel.close(session)
            },
            onDismiss = { closing = null },
        )
    }

    IntroDialog(intro, stringResource(R.string.feature_ssh_title)) {
        InfoText(stringResource(R.string.intro_ssh_what))
        InfoHeading(stringResource(R.string.intro_ssh_first_heading))
        InfoText(stringResource(R.string.intro_ssh_first))
        InfoHeading(stringResource(R.string.intro_ssh_login_heading))
        InfoText(stringResource(R.string.intro_ssh_login))
        InfoHeading(stringResource(R.string.intro_ssh_background_heading))
        InfoText(stringResource(R.string.intro_ssh_background))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_ssh_privacy))
    }
}

@Composable
private fun SshContent(
    state: SshUiState,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onInfo: (() -> Unit)?,
    onOpenSession: (id: String) -> Unit,
    onCloseSession: (SshSession) -> Unit,
    onConnect: (SshHost) -> Unit,
    onNewHost: () -> Unit,
    onEditHost: (id: String) -> Unit,
    onOpenKeys: () -> Unit,
) {
    val book = state.book
    AppScaffold(
        title = stringResource(R.string.feature_ssh_title),
        onTitleClick = onBack,
        actions = { if (onInfo != null) IconButton(AppIcons.Info, stringResource(R.string.intro_button), onInfo) },
    ) {
        item(key = "sessions") {
            Unfolds(state.sessions.isNotEmpty()) {
                GroupedSection(header = stringResource(R.string.ssh_sessions)) {
                    MovingRows(state.sessions, rowKey = { it.first.id }) { (session, shown) ->
                        GroupedRow(
                            title = shown.host.label,
                            subtitle = shown.status(),
                            icon = AppIcons.Terminal,
                            onClick = { onOpenSession(session.id) },
                            trailing = {
                                val active = shown.isActive
                                IconButton(
                                    icon = AppIcons.Close,
                                    contentDescription = stringResource(
                                        if (active) R.string.tool_disconnect else R.string.action_close,
                                    ),
                                    onClick = { onCloseSession(session) },
                                )
                            },
                        )
                    }
                }
            }
        }
        if (book == null && state.unreadable) {
            item(key = "unreadable") {
                Column(FormInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Note(stringResource(R.string.ssh_load_failed))
                    SecondaryButton(stringResource(R.string.ssh_load_again), onReload, Modifier.fillMaxWidth())
                }
            }
        }
        if (book != null) {
            item(key = "hosts") {
                GroupedSection(header = stringResource(R.string.ssh_hosts)) {
                    MovingRows(
                        rows = book.hosts,
                        rowKey = { it.id },
                        empty = { GroupedRow(stringResource(R.string.ssh_hosts_empty)) },
                    ) { host ->
                        GroupedRow(
                            title = host.label,
                            subtitle = host.address.takeIf { host.name.isNotBlank() },
                            onClick = { onConnect(host) },
                            trailing = {
                                IconButton(AppIcons.Edit, stringResource(R.string.ssh_edit), { onEditHost(host.id) })
                            },
                        )
                    }
                }
            }
        }
        item(key = "new") {
            PrimaryButton(
                text = stringResource(R.string.ssh_new),
                onClick = onNewHost,
                modifier = FormInset.fillMaxWidth().padding(bottom = 22.dp),
            )
        }
        if (book != null) {
            item(key = "keys") {
                GroupedSection(footer = stringResource(R.string.ssh_keys_footer)) {
                    GroupedRow(
                        title = stringResource(R.string.ssh_keys_title),
                        value = book.keys.size.toString().takeIf { book.keys.isNotEmpty() },
                        icon = AppIcons.Key,
                        chevron = true,
                        onClick = onOpenKeys,
                    )
                }
            }
        }
    }
}

/** Where a session stands, in a few words. */
@Composable
private fun SshState.status(): String = when {
    phase == SshPhase.Ended -> stringResource(R.string.ssh_status_ended)
    question != null -> stringResource(R.string.ssh_status_waiting)
    phase == SshPhase.Connecting -> stringResource(R.string.ssh_status_connecting)
    else -> stringResource(R.string.ssh_status_connected, clockTime(openedAt ?: 0))
}

/** The time of day, the way the user has set it up. */
@Composable
internal fun clockTime(millis: Long): String =
    DateFormat.getTimeFormat(LocalContext.current).format(Date(millis))

@Preview
@Composable
private fun SshScreenPreview() {
    val book = SshBook(
        hosts = listOf(
            SshHost("a", name = "NAS", host = "192.168.1.20", user = "admin"),
            SshHost("b", host = "example.com", port = 2222, user = "me"),
        ),
    )
    AppTheme { SshContent(SshUiState(book), {}, {}, {}, {}, {}, {}, {}, {}, {}) }
}
