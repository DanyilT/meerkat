package com.danyt.meerkat.feature.ssh

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.FocusWhenOpen
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PasswordField
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest
import com.danyt.meerkat.core.permission.rememberOwnerCheck
import com.danyt.meerkat.core.ssh.KnownServer
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshQuestion
import com.danyt.meerkat.core.ssh.TypedPassword
import com.danyt.meerkat.core.ssh.sshAddress

/** Puts [question] to the user. Closing a sheet without an answer means they do not want to go on. */
@Composable
internal fun SshQuestionSheet(question: SshQuestion<*>, host: SshHost) {
    when (question) {
        is SshQuestion.LocalAccess -> {
            val ask = rememberLocalNetworkRequest { granted -> question.answer(granted) }
            LaunchedEffect(question) { ask() }
        }
        is SshQuestion.Owner -> {
            val check = rememberOwnerCheck { confirmed -> question.answer(confirmed) }
            val title = stringResource(
                when (question.purpose) {
                    SshQuestion.Owner.Purpose.UseKey -> R.string.ssh_owner_key
                    SshQuestion.Owner.Purpose.UsePassword -> R.string.ssh_owner_password
                    SshQuestion.Owner.Purpose.SavePassword -> R.string.ssh_owner_save
                },
            )
            LaunchedEffect(question) { check(title, host.label) }
        }
        is SshQuestion.Server -> ServerSheet(question)
        is SshQuestion.Password -> PasswordSheet(question, host)
        is SshQuestion.Fields -> FieldsSheet(question, host)
    }
}

/** Whether it is the right server: the first time, or because it shows another key than before. */
@Composable
private fun ServerSheet(question: SshQuestion.Server) {
    val server = question.server
    val before = question.before
    BottomSheet(
        onDismiss = { question.answer(false) },
        title = stringResource(if (before == null) R.string.ssh_new_server else R.string.ssh_changed_server),
    ) {
        SheetText(
            stringResource(
                if (before == null) R.string.ssh_new_server_about else R.string.ssh_changed_server_about,
                sshAddress("", server.host, server.port),
            ),
            warning = before != null,
        )
        GroupedSection(footer = stringResource(R.string.ssh_fingerprint_how, server.keyFile())) {
            FingerprintRow(
                title = if (before == null) {
                    stringResource(R.string.ssh_fingerprint, server.kind)
                } else {
                    stringResource(R.string.ssh_fingerprint_now, server.kind)
                },
                server = server,
            )
            if (before != null) FingerprintRow(stringResource(R.string.ssh_fingerprint_before, before.kind), before)
        }
        SheetButtons {
            if (before == null) {
                PrimaryButton(
                    text = stringResource(R.string.ssh_trust),
                    onClick = { question.answer(true) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { question.answer(false) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                // The way out is the button that stands out.
                PrimaryButton(
                    text = stringResource(R.string.ssh_do_not_connect),
                    onClick = { question.answer(false) },
                    modifier = Modifier.fillMaxWidth(),
                )
                SecondaryButton(
                    text = stringResource(R.string.ssh_trust_changed),
                    onClick = { question.answer(true) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun FingerprintRow(title: String, server: KnownServer) {
    val copy = rememberCopyText()
    GroupedRow(title = title, subtitle = server.fingerprint, onLongClick = { copy(server.fingerprint) })
}

/** Where OpenSSH keeps a key of this type, for the command that shows its fingerprint. */
private fun KnownServer.keyFile(): String {
    val type = when {
        kind.startsWith("RSA") -> "rsa"
        kind.startsWith("ECDSA") -> "ecdsa"
        else -> "ed25519"
    }
    return "ssh-keygen -lf /etc/ssh/ssh_host_${type}_key.pub"
}

@Composable
private fun PasswordSheet(question: SshQuestion.Password, host: SshHost) {
    var password by remember(question) { mutableStateOf("") }
    var save by remember(question) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val send = { question.answer(TypedPassword(password, save)) }
    BottomSheet(onDismiss = { question.answer(null) }, title = stringResource(R.string.ssh_password)) {
        FocusWhenOpen(focus)
        SheetText(host.address)
        if (question.keyRefused && !question.refused) {
            Note(stringResource(R.string.ssh_key_refused), FormInset.padding(bottom = 12.dp))
        }
        val refusal = if (question.askedMore) R.string.ssh_answers_refused else R.string.ssh_password_refused
        PasswordField(
            value = password,
            onValueChange = { password = it },
            modifier = FormInset.padding(bottom = 16.dp).focusRequester(focus),
            error = stringResource(refusal).takeIf { question.refused && password.isEmpty() },
            imeAction = ImeAction.Go,
            onDone = send,
        )
        if (question.canSave) {
            GroupedSection(footer = stringResource(R.string.ssh_password_save_about)) {
                GroupedSwitchRow(stringResource(R.string.ssh_password_save), save, onCheckedChange = { save = it })
            }
        }
        SheetButtons {
            PrimaryButton(stringResource(R.string.ssh_log_in), send, Modifier.fillMaxWidth())
        }
    }
}

/** Questions the server asks in its own words. */
@Composable
private fun FieldsSheet(question: SshQuestion.Fields, host: SshHost) {
    val answers = remember(question) { mutableStateListOf(*Array(question.questions.size) { "" }) }
    val focus = remember { FocusRequester() }
    val send = { question.answer(answers.toList()) }
    BottomSheet(
        onDismiss = { question.answer(null) },
        title = stringResource(R.string.ssh_server_asks, host.host),
    ) {
        FocusWhenOpen(focus)
        val text = listOf(question.title, question.text).filter { it.isNotEmpty() }.joinToString("\n")
        if (text.isNotEmpty()) SheetText(text)
        if (question.again) Note(stringResource(R.string.ssh_answers_refused), FormInset.padding(bottom = 12.dp))
        question.questions.forEachIndexed { index, field ->
            val action = if (index == question.questions.lastIndex) ImeAction.Go else ImeAction.Next
            val modifier = FormInset.padding(bottom = 16.dp)
                .then(if (index == 0) Modifier.focusRequester(focus) else Modifier)
            if (field.visible) {
                TextField(
                    value = answers[index],
                    onValueChange = { answers[index] = it },
                    modifier = modifier,
                    label = field.text,
                    // Codes and names are not words to be corrected.
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = action),
                    keyboardActions = KeyboardActions(onGo = { send() }),
                )
            } else {
                PasswordField(
                    value = answers[index],
                    onValueChange = { answers[index] = it },
                    modifier = modifier,
                    label = field.text,
                    imeAction = action,
                    onDone = send,
                )
            }
        }
        SheetButtons {
            PrimaryButton(stringResource(R.string.ssh_log_in), send, Modifier.fillMaxWidth())
        }
    }
}

/** A line or two at the top of a sheet that say what it is about. */
@Composable
internal fun SheetText(text: String, modifier: Modifier = Modifier, warning: Boolean = false) {
    if (warning) {
        Note(text, modifier.then(FormInset).padding(bottom = 16.dp), icon = AppIcons.Shield)
    } else {
        Text(
            text = text,
            style = AppTheme.typography.subhead,
            color = AppTheme.colors.secondaryLabel,
            modifier = modifier.then(FormInset).fillMaxWidth().padding(bottom = 16.dp),
        )
    }
}

/** The buttons at the end of a sheet, one below the other. */
@Composable
internal fun SheetButtons(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.then(FormInset).fillMaxWidth().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}
