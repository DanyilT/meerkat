package com.danyt.meerkat.core.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.BottomSheet
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.GroupedSwitchRow
import com.danyt.meerkat.core.design.HeaderIconButton
import com.danyt.meerkat.core.design.LocalSheetClose
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.Swap
import com.danyt.meerkat.core.design.TextButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.UnfoldsWith
import kotlinx.coroutines.launch

/**
 * The commands the user has saved: a tap types one. They are added, changed, and deleted here as well.
 *
 * @param onPick gets the one to type.
 */
@Composable
internal fun SavedCommandsSheet(saved: SavedCommands, onPick: (SavedCommand) -> Unit, onDismiss: () -> Unit) {
    val commands by saved.list.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The command that is written or changed at the moment. Kept out of the sheet, which is built anew when the device
    // is turned.
    var draft by remember { mutableStateOf<SavedCommand?>(null) }
    // What did not work, to say so.
    var problem by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(saved) { if (!saved.load()) problem = R.string.saved_load_failed }
    // The form stays until its command is stored, or it would be lost without a word.
    val store = { change: suspend () -> Boolean ->
        scope.launch {
            val done = change()
            problem = if (done) null else R.string.saved_save_failed
            if (done) draft = null
        }
        Unit
    }
    val now = draft
    BottomSheet(
        onDismiss = onDismiss,
        isTyping = now != null,
        title = stringResource(
            when {
                now == null -> R.string.saved_title
                commands.any { it.id == now.id } -> R.string.saved_edit
                else -> R.string.saved_new
            },
        ),
        titleStart = if (now == null) {
            null
        } else {
            {
                val cancel = {
                    draft = null
                    problem = null
                }
                TextButton(stringResource(R.string.action_cancel), onClick = cancel)
            }
        },
    ) {
        UnfoldsWith(problem) {
            Note(stringResource(it), Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp))
        }
        Swap(now, key = { it != null }) { command ->
            Column {
                if (command == null) {
                    val close = LocalSheetClose.current
                    // It goes away first, and then there is room for the keyboard again.
                    val pick = { chosen: SavedCommand -> close { onPick(chosen) } }
                    SavedList(commands, pick, onEdit = { draft = it }, showsHint = problem == null)
                } else {
                    CommandForm(
                        command = command,
                        onChange = { draft = it },
                        onSave = { store { saved.save(command.copy(name = command.name.trim())) } },
                        onDelete = { store { saved.delete(command.id) } }
                            .takeIf { commands.any { it.id == command.id } },
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedList(
    commands: List<SavedCommand>,
    onPick: (SavedCommand) -> Unit,
    onEdit: (SavedCommand) -> Unit,
    showsHint: Boolean,
) {
    if (commands.isEmpty()) {
        if (showsHint) {
            Note(stringResource(R.string.saved_empty), Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp))
        }
    } else {
        GroupedSection(footer = stringResource(R.string.saved_footer)) {
            MovingRows(commands, rowKey = { it.id }) { command ->
                GroupedRow(
                    title = command.label,
                    subtitle = command.text.lineSequence().first().takeIf { command.name.isNotBlank() },
                    onClick = { onPick(command) },
                    clickLabel = stringResource(R.string.saved_type),
                    trailing = {
                        HeaderIconButton(
                            icon = AppIcons.Edit,
                            contentDescription = stringResource(R.string.saved_edit),
                            onClick = { onEdit(command) },
                        )
                    },
                )
            }
        }
    }
    PrimaryButton(
        text = stringResource(R.string.saved_new),
        onClick = { onEdit(SavedCommand()) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
    )
}

@Composable
private fun CommandForm(
    command: SavedCommand,
    onChange: (SavedCommand) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextField(
            value = command.text,
            onValueChange = { onChange(command.copy(text = it.take(SavedCommand.MAX_TEXT))) },
            label = stringResource(R.string.saved_text),
            placeholder = stringResource(R.string.saved_text_placeholder),
            singleLine = false,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                // Text to be typed, not something to learn words from.
                keyboardType = KeyboardType.Ascii,
            ),
        )
        TextField(
            value = command.name,
            onValueChange = { onChange(command.copy(name = it.take(SavedCommand.MAX_NAME))) },
            label = stringResource(R.string.saved_name),
            placeholder = command.text.lineSequence().first().take(SavedCommand.MAX_NAME),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
        )
    }
    GroupedSection(Modifier.padding(top = 16.dp)) {
        GroupedSwitchRow(
            title = stringResource(R.string.saved_enters),
            checked = command.enters,
            onCheckedChange = { onChange(command.copy(enters = it)) },
            subtitle = stringResource(R.string.saved_enters_about),
        )
        GroupedSwitchRow(
            title = stringResource(R.string.saved_key),
            checked = command.isKey,
            onCheckedChange = { onChange(command.copy(isKey = it)) },
            subtitle = stringResource(R.string.saved_key_about),
        )
    }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PrimaryButton(
            text = stringResource(R.string.action_save),
            onClick = onSave,
            enabled = command.text.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (onDelete != null) {
            SecondaryButton(
                text = stringResource(R.string.saved_delete),
                onClick = onDelete,
                destructive = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
