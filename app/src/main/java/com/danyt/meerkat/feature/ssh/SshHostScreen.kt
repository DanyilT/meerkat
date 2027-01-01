package com.danyt.meerkat.feature.ssh

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PickRow
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.TextButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast

/** The form for a server: a new one to connect to, or a stored one to change. */
@Composable
fun SshHostScreen(
    viewModel: SshHostViewModel,
    onBack: () -> Unit,
    onConnected: (sessionId: String) -> Unit,
    onOpenKeys: () -> Unit,
) {
    val shown by viewModel.state.collectAsStateWithLifecycle()
    val book by viewModel.book.collectAsStateWithLifecycle()
    val isNew = shown?.isNew
    var deleting by rememberSaveable { mutableStateOf(false) }
    val connect = { viewModel.connect { onConnected(it.id) } }
    AppScaffold(
        title = when (isNew) {
            null -> ""
            true -> stringResource(R.string.ssh_new)
            false -> stringResource(R.string.ssh_edit)
        },
        onTitleClick = onBack,
    ) {
        val form = shown ?: return@AppScaffold
        item(key = "address") {
            FormColumn(FormInset.padding(bottom = 22.dp)) {
                AddressFields(form, viewModel, onGo = { if (form.isValid) connect() })
            }
        }
        item(key = "login") {
            GroupedSection(
                header = stringResource(R.string.ssh_login),
                footer = stringResource(R.string.ssh_login_password_footer).takeIf { form.host.keyId == null },
            ) {
                val keys = book?.keys.orEmpty()
                PickRow(
                    title = stringResource(R.string.ssh_login_with),
                    options = listOf(null) + keys,
                    selected = keys.firstOrNull { it.id == form.host.keyId },
                    label = { key -> key?.name ?: stringResource(R.string.ssh_password) },
                    onPick = { viewModel.setKey(it?.id) },
                )
                Unfolds(form.host.hasPassword) {
                    GroupedRow(
                        title = stringResource(R.string.ssh_password_saved),
                        trailing = { TextButton(stringResource(R.string.action_delete), viewModel::forgetPassword) },
                    )
                }
                GroupedRow(stringResource(R.string.ssh_keys_manage), chevron = true, onClick = onOpenKeys)
            }
        }
        item(key = "more") {
            GroupedSection {
                if (form.isNew) {
                    GroupedSwitchRow(
                        title = stringResource(R.string.ssh_remember),
                        checked = form.remember,
                        onCheckedChange = viewModel::setRemember,
                    )
                }
                GroupedSwitchRow(
                    title = stringResource(R.string.ssh_outdated),
                    subtitle = stringResource(R.string.ssh_outdated_about),
                    checked = form.host.allowOutdated,
                    onCheckedChange = viewModel::setAllowOutdated,
                )
            }
        }
        item(key = "actions") {
            FormColumn(FormInset.padding(bottom = 22.dp)) {
                PrimaryButton(
                    text = stringResource(R.string.tool_connect),
                    onClick = connect,
                    enabled = form.isValid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!form.isNew) {
                    SecondaryButton(
                        text = stringResource(R.string.action_save),
                        onClick = { viewModel.save(onBack) },
                        enabled = form.isValid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Unfolds(form.failed) { Note(stringResource(R.string.ssh_store_failed)) }
            }
        }
        if (!form.isNew) {
            item(key = "delete") {
                GroupedSection {
                    GroupedRow(
                        title = stringResource(R.string.ssh_delete),
                        titleColor = AppTheme.colors.destructive,
                        onClick = { deleting = true },
                    )
                }
            }
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.ssh_delete_title, shown?.host?.label.orEmpty()),
            message = stringResource(R.string.ssh_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                deleting = false
                viewModel.delete(onBack)
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
private fun AddressFields(form: SshHostUiState, viewModel: SshHostViewModel, onGo: () -> Unit) {
    val plain = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)
    // A field that has just appeared reports that it has no focus. That is not leaving it.
    var inHost by remember { mutableStateOf(false) }
    WithHostsUsedLast(viewModel.memory, form.host.host, viewModel::setHost, fits = { it is ToolLink.Ping }) {
        TextField(
            value = form.host.host,
            onValueChange = viewModel::setHost,
            label = stringResource(R.string.tool_host),
            placeholder = stringResource(R.string.tool_host_placeholder),
            keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri),
            clearable = true,
            modifier = Modifier.onFocusChanged {
                if (inHost && !it.hasFocus) viewModel.leaveHost()
                inHost = it.hasFocus
            },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextField(
            value = form.host.user,
            onValueChange = viewModel::setUser,
            label = stringResource(R.string.ssh_user),
            placeholder = stringResource(R.string.ssh_user_placeholder),
            // User names are not words. This keeps the keyboard from starting them with a capital letter.
            keyboardOptions = plain.copy(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            modifier = Modifier.weight(2f),
        )
        TextField(
            value = form.port,
            onValueChange = viewModel::setPort,
            label = stringResource(R.string.tool_port),
            keyboardOptions = plain.copy(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
            modifier = Modifier.weight(1f),
        )
    }
    Unfolds(form.remember || !form.isNew) {
        TextField(
            value = form.host.name,
            onValueChange = viewModel::setName,
            label = stringResource(R.string.ssh_name_optional),
            placeholder = stringResource(R.string.ssh_name_placeholder),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
        )
    }
}
