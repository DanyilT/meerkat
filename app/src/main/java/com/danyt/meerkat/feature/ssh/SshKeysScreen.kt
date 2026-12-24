package com.danyt.meerkat.feature.ssh

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HideFromScreenshots
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PasswordField
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.SegmentedControl
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.permission.hasScreenLock
import com.danyt.meerkat.core.permission.openSystemSettings
import com.danyt.meerkat.core.permission.rememberOwnerCheck
import com.danyt.meerkat.core.ssh.KnownServer
import com.danyt.meerkat.core.ssh.SshKey
import com.danyt.meerkat.core.ssh.SshKeyException
import com.danyt.meerkat.core.ssh.SshKeyKind
import com.danyt.meerkat.core.ssh.sshAddress
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class KeySheet { New, Import }

/** The user's keys, which can be made here or brought along, and the servers they have confirmed. */
@Composable
fun SshKeysScreen(viewModel: SshKeysViewModel, onBack: () -> Unit) {
    val book by viewModel.book.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var sheet by rememberSaveable { mutableStateOf<KeySheet?>(null) }
    var shownKey by rememberSaveable { mutableStateOf<String?>(null) }
    var forgetting by remember { mutableStateOf<KnownServer?>(null) }
    // Looked up again when the user comes back from setting one.
    var lock by remember { mutableStateOf(hasScreenLock(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { lock = hasScreenLock(context) }
    val check = rememberOwnerCheck(viewModel::confirmed)
    val ownerTitle = stringResource(R.string.ssh_owner_store)
    val ownerText = stringResource(R.string.ssh_owner_store_about)
    LaunchedEffect(state.confirming) { if (state.confirming != null) check(ownerTitle, ownerText) }

    AppScaffold(title = stringResource(R.string.ssh_keys_title), onTitleClick = onBack) {
        val shown = book
        if (shown == null) {
            if (state.failed) item(key = "unreadable") { Note(stringResource(R.string.ssh_load_failed), FormInset) }
            return@AppScaffold
        }
        item(key = "keys") {
            GroupedSection(
                header = stringResource(R.string.ssh_keys_yours),
                footer = stringResource(R.string.ssh_keys_yours_footer),
            ) {
                if (shown.keys.isEmpty()) GroupedRow(stringResource(R.string.ssh_keys_empty))
                shown.keys.forEach { key ->
                    GroupedRow(
                        title = key.name.ifBlank { key.kind },
                        subtitle = key.kind,
                        chevron = true,
                        onClick = { shownKey = key.id },
                    )
                }
            }
        }
        item(key = "add") {
            Column(FormInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (lock) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton(
                            text = stringResource(R.string.ssh_key_import),
                            onClick = { sheet = KeySheet.Import },
                            modifier = Modifier.weight(1f),
                        )
                        PrimaryButton(
                            text = stringResource(R.string.ssh_key_new),
                            onClick = { sheet = KeySheet.New },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Note(stringResource(R.string.ssh_keys_need_lock))
                    SecondaryButton(
                        text = stringResource(R.string.ssh_keys_set_lock),
                        onClick = { openSystemSettings(context, Settings.ACTION_SECURITY_SETTINGS) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (state.failed && sheet == null) Note(stringResource(R.string.ssh_store_failed))
                if (state.othersLost) Note(stringResource(R.string.ssh_secret_lost))
            }
        }
        item(key = "servers") {
            GroupedSection(
                header = stringResource(R.string.ssh_servers),
                footer = stringResource(R.string.ssh_servers_footer),
            ) {
                if (shown.servers.isEmpty()) GroupedRow(stringResource(R.string.ssh_servers_empty))
                shown.servers.forEach { server ->
                    GroupedRow(
                        title = sshAddress("", server.host, server.port),
                        subtitle = "${server.kind}\n${server.fingerprint}",
                        onClick = { forgetting = server },
                    )
                }
            }
        }
    }

    LaunchedEffect(state.finished) {
        state.finished?.let { key ->
            sheet = null
            shownKey = key.id
            viewModel.clearResult()
        }
    }
    val dismiss = {
        sheet = null
        viewModel.clearResult()
    }
    when (sheet) {
        KeySheet.New -> NewKeySheet(state, onCreate = viewModel::create, dismiss)
        KeySheet.Import -> ImportSheet(
            state = state,
            onImport = viewModel::import,
            onChange = viewModel::clearResult,
            onDismiss = dismiss,
        )
        null -> Unit
    }
    book?.keys?.firstOrNull { it.id == shownKey }?.let { key ->
        KeyDetails(key, viewModel, onDismiss = { shownKey = null })
    }
    forgetting?.let { server ->
        ConfirmDialog(
            title = stringResource(R.string.ssh_server_forget_title, sshAddress("", server.host, server.port)),
            message = stringResource(R.string.ssh_server_forget_message),
            confirmLabel = stringResource(R.string.ssh_server_forget),
            onConfirm = {
                viewModel.forget(server)
                forgetting = null
            },
            onDismiss = { forgetting = null },
        )
    }
}

@Composable
private fun NewKeySheet(state: SshKeysUiState, onCreate: (String, SshKeyKind) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(Build.MODEL.take(MAX_NAME)) }
    var kind by rememberSaveable { mutableIntStateOf(0) }
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.ssh_key_new)) {
        NameField(name, onChange = { name = it })
        Column(FormInset.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SegmentedControl(
                options = listOf(stringResource(R.string.ssh_key_ed25519), stringResource(R.string.ssh_key_rsa)),
                selectedIndex = kind,
                onSelected = { kind = it },
            )
            Note(stringResource(if (kind == 0) R.string.ssh_key_ed25519_about else R.string.ssh_key_rsa_about))
        }
        SheetButtons {
            WorkButton(stringResource(R.string.ssh_key_create), state) {
                onCreate(name.ifBlank { Build.MODEL }.take(MAX_NAME), SshKeyKind.entries[kind])
            }
            if (state.failed) Note(stringResource(R.string.ssh_store_failed))
        }
    }
}

/** Takes a private key from a file or from the clipboard, and its passphrase when it has one. */
@Composable
private fun ImportSheet(
    state: SshKeysUiState,
    onImport: (name: String, file: ByteArray, passphrase: String) -> Unit,
    onChange: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<KeyFile?>(null) }
    var text by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    // Once the key turned out to be locked, the field for the passphrase stays.
    var locked by remember { mutableStateOf(false) }
    LaunchedEffect(state.problem) {
        if (state.problem == SshKeyException.Problem.NeedsPassphrase) locked = true
    }
    fun use(chosen: KeyFile?) {
        file?.bytes?.fill(0)
        file = chosen
        text = ""
        locked = false
        passphrase = ""
        onChange()
    }
    DisposableEffect(Unit) { onDispose { file?.bytes?.fill(0) } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { use(withContext(Dispatchers.IO) { readKeyFile(context, uri) }) }
    }
    HideFromScreenshots(active = true)
    BottomSheet(onDismiss = onDismiss, title = stringResource(R.string.ssh_key_import)) {
        SheetText(stringResource(R.string.ssh_key_import_about))
        val chosen = file
        if (chosen != null) {
            GroupedSection {
                GroupedRow(
                    title = stringResource(R.string.ssh_key_file),
                    value = chosen.name,
                    trailing = {
                        IconButton(AppIcons.Close, stringResource(R.string.action_remove), onClick = { use(null) })
                    },
                )
            }
        }
        Column(FormInset.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (chosen == null) {
                PrivateKeyField(text) {
                    // Perhaps another key, which may have no passphrase.
                    locked = false
                    passphrase = ""
                    text = it
                    onChange()
                }
                SecondaryButton(
                    text = stringResource(R.string.ssh_key_choose_file),
                    onClick = { choose.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (locked) {
                PasswordField(
                    value = passphrase,
                    onValueChange = {
                        passphrase = it
                        onChange()
                    },
                    label = stringResource(R.string.ssh_key_passphrase),
                )
            }
            state.problem?.let { Note(stringResource(it.message)) }
            if (state.failed) Note(stringResource(R.string.ssh_store_failed))
        }
        NameField(name, onChange = { name = it }, placeholder = chosen?.name ?: Build.MODEL)
        SheetButtons(Modifier.padding(top = 16.dp)) {
            WorkButton(
                text = stringResource(R.string.ssh_key_import),
                state = state,
                enabled = (chosen != null || text.isNotBlank()) && (!locked || passphrase.isNotEmpty()),
            ) {
                // A copy, because what is handed over gets wiped, and a wrong passphrase means another try.
                val key = chosen?.bytes?.clone() ?: text.toByteArray(Charsets.UTF_8)
                onImport(name.ifBlank { chosen?.name ?: Build.MODEL }.take(MAX_NAME), key, passphrase)
            }
        }
    }
}

/** For a private key from the clipboard. */
@Composable
private fun PrivateKeyField(text: String, onChange: (String) -> Unit) {
    TextField(
        value = text,
        onValueChange = { onChange(it.take(MAX_FILE_BYTES)) },
        modifier = Modifier.heightIn(max = 190.dp),
        label = stringResource(R.string.ssh_key_private),
        placeholder = stringResource(R.string.ssh_key_private_placeholder),
        singleLine = false,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            // The kind of field a keyboard learns nothing from.
            keyboardType = KeyboardType.Password,
        ),
        clearable = true,
    )
}

/** A key's public half, and how to get it to a server. */
@Composable
private fun KeyDetails(key: SshKey, viewModel: SshKeysViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val copy = rememberCopyText()
    var name by remember(key.id) { mutableStateOf(key.name) }
    var deleting by remember { mutableStateOf(false) }
    BottomSheet(
        onDismiss = {
            if (name.isNotBlank() && name != key.name) viewModel.rename(key, name)
            onDismiss()
        },
        title = key.kind,
    ) {
        NameField(name, onChange = { name = it })
        SheetText(stringResource(R.string.ssh_key_public_about), modifier = Modifier.padding(top = 16.dp))
        val line = key.copy(name = name).line
        Text(
            text = line,
            style = AppTheme.typography.caption.copy(fontFamily = FontFamily.Monospace),
            color = AppTheme.colors.label,
            modifier = FormInset
                .fillMaxWidth()
                .background(AppTheme.colors.fill, RoundedCornerShape(14.dp))
                .padding(12.dp),
        )
        Column(
            modifier = FormInset.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PrimaryButton(stringResource(R.string.ssh_key_copy), { copy(line) }, Modifier.fillMaxWidth())
            SecondaryButton(
                text = stringResource(R.string.ssh_key_copy_command),
                onClick = { copy(authorizeCommand(line)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        GroupedSection(footer = stringResource(R.string.ssh_key_safe)) {
            GroupedRow(
                title = stringResource(R.string.ssh_fingerprint_label),
                subtitle = key.fingerprint,
                onLongClick = { copy(key.fingerprint) },
            )
            GroupedRow(
                title = stringResource(R.string.ssh_key_created),
                value = DateFormat.getMediumDateFormat(context).format(Date(key.createdAt)),
            )
            GroupedRow(
                title = stringResource(R.string.ssh_key_delete),
                titleColor = AppTheme.colors.destructive,
                onClick = { deleting = true },
            )
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(R.string.ssh_key_delete_title, key.name),
            message = stringResource(R.string.ssh_key_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = {
                viewModel.delete(key)
                onDismiss()
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit, placeholder: String = Build.MODEL) {
    TextField(
        value = name,
        onValueChange = { onChange(it.take(MAX_NAME)) },
        modifier = FormInset,
        label = stringResource(R.string.ssh_name),
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
    )
}

/** The button that starts the work, and the sign that it is going on. */
@Composable
private fun WorkButton(text: String, state: SshKeysUiState, enabled: Boolean = true, onClick: () -> Unit) {
    if (state.working) {
        LoadingIndicator(Modifier.fillMaxWidth().padding(vertical = 10.dp), stringResource(R.string.ssh_key_working))
    } else {
        PrimaryButton(text, onClick, Modifier.fillMaxWidth(), enabled = enabled)
    }
}

private val SshKeyException.Problem.message: Int
    get() = when (this) {
        SshKeyException.Problem.NeedsPassphrase -> R.string.ssh_key_locked
        SshKeyException.Problem.WrongPassphrase -> R.string.ssh_key_wrong_passphrase
        SshKeyException.Problem.PublicKey -> R.string.ssh_key_is_public
        SshKeyException.Problem.Outdated -> R.string.ssh_key_outdated
        SshKeyException.Problem.NotAKey -> R.string.ssh_key_not_a_key
    }

/** A file the user chose. Wipe [bytes] after use. */
private class KeyFile(val name: String, val bytes: ByteArray)

/** Reads the file at [uri], or as much of it as a key can have. It is empty when it cannot be read. */
private fun readKeyFile(context: Context, uri: Uri): KeyFile {
    val resolver = context.contentResolver
    val name = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }
    } catch (_: SecurityException) {
        null
    }
    val buffer = ByteArray(MAX_FILE_BYTES)
    var length = 0
    try {
        resolver.openInputStream(uri)?.use { input ->
            while (length < buffer.size) {
                val count = input.read(buffer, length, buffer.size - length)
                if (count < 0) break
                length += count
            }
        }
    } catch (_: IOException) {
        length = 0
    } catch (_: SecurityException) {
        length = 0
    }
    return KeyFile(name.orEmpty().ifBlank { "?" }, buffer.copyOf(length)).also { buffer.fill(0) }
}

/**
 * A command for the server that lets the key with this public [line] log in. It begins a new line first, in case the
 * file does not end with one; empty lines do no harm there.
 */
internal fun authorizeCommand(line: String): String {
    val quoted = "'" + line.replace("'", "'\\''") + "'"
    return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && printf '\\n%s\\n' $quoted >> ~/.ssh/authorized_keys && " +
        "chmod 600 ~/.ssh/authorized_keys"
}

private const val MAX_NAME = 40
private const val MAX_FILE_BYTES = 64 * 1024
