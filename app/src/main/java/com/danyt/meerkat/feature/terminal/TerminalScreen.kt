package com.danyt.meerkat.feature.terminal

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppPane
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.ConfirmDialog
import com.danyt.meerkat.core.design.HideFromScreenshots
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.KeepScreenOn
import com.danyt.meerkat.core.design.LeaveEffect
import com.danyt.meerkat.core.design.TitleHint
import com.danyt.meerkat.core.design.TitleOpening
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.nearby.NfcTag
import com.danyt.meerkat.core.permission.hasLocalNetworkAccess
import com.danyt.meerkat.core.permission.hasPermission
import com.danyt.meerkat.core.permission.rememberLocalNetworkRequest
import com.danyt.meerkat.core.permission.rememberOwnerCheck
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.shell.AppPlace
import com.danyt.meerkat.core.shell.ShellHost
import com.danyt.meerkat.core.shell.ShellState
import com.danyt.meerkat.core.storage.ChosenFile
import com.danyt.meerkat.core.storage.CreateFile
import com.danyt.meerkat.core.storage.NewFile
import com.danyt.meerkat.core.storage.readChosenFile
import com.danyt.meerkat.core.storage.writeChosenFile
import com.danyt.meerkat.core.terminal.LinkUse
import com.danyt.meerkat.core.terminal.PillKey
import com.danyt.meerkat.core.terminal.TerminalPane
import com.danyt.meerkat.core.terminal.TerminalViewState
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The ways from the terminal to the rest of the app that it needs when it is the main screen. */
class TerminalMainActions(
    val onOpenAllTools: () -> Unit,
    val onOpenDashboard: () -> Unit,
    val onOpenSettings: () -> Unit,
)

/**
 * The terminal: everything the app does as commands, and Android's own ones. Leaving the screen does not end it.
 *
 * @param onBack leaves the terminal, also when the user enters "exit".
 * @param onOpen shows another part of the app, as a command or a selected host asks for.
 * @param main when the app opens with the terminal: what its title and its buttons lead to in place of back.
 * @param opening what the title says first, or null.
 */
@OptIn(FlowPreview::class)
@Composable
fun TerminalScreen(
    viewModel: TerminalViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpen: (AppPlace) -> Unit,
    onOpenReport: (String) -> Unit,
    main: TerminalMainActions? = null,
    opening: TitleOpening? = null,
) {
    val session = viewModel.session
    val state by session.state.collectAsStateWithLifecycle()
    val textSize by viewModel.textSize.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    // A new user is welcomed to the app first.
    val intro = rememberIntro(intros, IntroKeys.TERMINAL, after = IntroKeys.NEWS.takeIf { main != null })
    var showReport by remember { mutableStateOf(false) }
    var isClearing by remember { mutableStateOf(false) }
    HideFromScreenshots(active = state.hidden)
    // What ends with this screen would end when the display goes dark.
    KeepScreenOn(state.needsScreen)
    Surroundings(viewModel, onOpen, onBack)
    val toAllTools = stringResource(R.string.label_open, stringResource(R.string.all_tools))
    AppPane(
        title = stringResource(if (main == null) R.string.feature_terminal_title else R.string.terminal_main),
        onTitleClick = main?.onOpenAllTools ?: onBack,
        titleHint = main?.let { TitleHint(AppIcons.Bullets, toAllTools) },
        opening = opening?.run { copy(isReady = isReady && !intro.visible) },
        actions = {
            // The main screen has none, like the dashboard: there would be no room for the name of the app.
            if (intro.enabled && main == null) {
                IconButton(AppIcons.Info, stringResource(R.string.intro_button), intro.open)
            }
            IconButton(
                icon = AppIcons.Reports,
                contentDescription = stringResource(R.string.report_button),
                onClick = { showReport = true },
                enabled = state.running == null,
            )
            if (main != null) {
                IconButton(AppIcons.Grid, stringResource(R.string.dashboard), main.onOpenDashboard)
                IconButton(AppIcons.Settings, stringResource(R.string.settings), main.onOpenSettings)
            }
        },
    ) {
        val view = remember { TerminalViewState(textSize) }
        LaunchedEffect(view) {
            snapshotFlow { view.textSize }.drop(1).debounce(SAVE_SIZE_AFTER_MILLIS).collect(viewModel::setTextSize)
        }
        TerminalPane(
            terminal = session.terminal,
            state = view,
            onType = session::type,
            onResize = { _, _ -> session.resized() },
            saved = viewModel.savedCommands,
            onLink = { link -> commandFor(link)?.let(session::run) ?: onOpen(AppPlace.Link(link)) },
            linkUse = if (state.running == null) LinkUse.Run else LinkUse.RunNext,
            moreKeys = { inOneRow ->
                Suggestions(
                    state = state,
                    onAccept = session::accept,
                    onClear = { isClearing = true },
                    onStop = session::stop,
                    // What waits is always said, or the tap on it would seem to have done nothing.
                    showsRunning = !inOneRow || state.next != null,
                )
            },
            // In the one row there are other keys as well, which must not slip away while they are used.
            moreKeysFor = { inOneRow -> if (inOneRow) state.running else state.suggestions to state.running },
        )
    }
    if (isClearing) {
        ConfirmDialog(
            title = stringResource(R.string.terminal_forget_title),
            message = stringResource(R.string.terminal_forget_message),
            confirmLabel = stringResource(R.string.action_clear),
            destructive = true,
            onConfirm = {
                isClearing = false
                session.forgetLines()
            },
            onDismiss = { isClearing = false },
        )
    }
    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { viewModel.report(resources) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.feature_terminal_title)) {
        InfoText(stringResource(R.string.intro_terminal_what))
        InfoText(stringResource(R.string.intro_terminal_help))
        if (main == null) InfoText(stringResource(R.string.intro_terminal_main))
        InfoHeading(stringResource(R.string.intro_telnet_terminal_heading))
        InfoText(stringResource(R.string.intro_terminal_typing))
        InfoText(stringResource(R.string.intro_terminal_touch))
        InfoHeading(stringResource(R.string.intro_terminal_android_heading))
        InfoText(stringResource(R.string.intro_terminal_android))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_terminal_privacy))
    }
}

/** Gives the commands what only a screen can: Android's questions, NFC, the clipboard, and the rest of the app. */
@Composable
private fun Surroundings(viewModel: TerminalViewModel, onOpen: (AppPlace) -> Unit, onClose: () -> Unit) {
    val session = viewModel.session
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    // Android answers through a callback, and the command waits for that.
    val asking = remember { Asking() }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asking.answered(true)
    }
    val askLocalNetwork = rememberLocalNetworkRequest(asking::answered)
    val checkOwner = rememberOwnerCheck(asking::answered)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), asking::answered)
    val newFilePicker = rememberLauncherForActivityResult(CreateFile(), asking::answered)
    val copy = rememberCopyText()
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentCopy by rememberUpdatedState(copy)
    val currentAskLocalNetwork by rememberUpdatedState(askLocalNetwork)
    val currentCheckOwner by rememberUpdatedState(checkOwner)
    val host = remember(session) {
        object : ShellHost {
            override suspend fun allow(permissions: List<String>): Boolean {
                fun areThere() = permissions.all(context::hasPermission)
                asking.ask(::areThere) { permissionRequest.launch(permissions.toTypedArray()) }
                return areThere()
            }

            override suspend fun allowLocalNetwork(): Boolean {
                asking.ask({ hasLocalNetworkAccess(context) }) { currentAskLocalNetwork() }
                return hasLocalNetworkAccess(context)
            }

            override suspend fun confirmOwner(title: String, message: String): Boolean =
                asking.ask { currentCheckOwner(title, message) } == true

            override suspend fun chooseFile(maxBytes: Int): ChosenFile? {
                val file = asking.ask { filePicker.launch(arrayOf("*/*")) } as? Uri
                // It can come from a server that takes its time.
                return file?.let { stoppable { readChosenFile(context, it, maxBytes) } }
            }

            override suspend fun <T : Any> readFile(read: suspend (InputStream) -> T): T? {
                val file = asking.ask { filePicker.launch(arrayOf("*/*")) } as? Uri ?: return null
                return stoppable { readChosenFile(context, file, read) } ?: throw IOException("Cannot open the file")
            }

            override suspend fun saveFile(
                name: String,
                type: String,
                write: suspend (OutputStream) -> Unit,
            ): Boolean? {
                val file = asking.ask { newFilePicker.launch(NewFile(name, type)) } as? Uri
                return file?.let { stoppable { writeChosenFile(context, it, write) } }
            }

            override fun tags(): Flow<NfcTag> = activity?.let(viewModel::tags) ?: emptyFlow()
            override fun open(place: AppPlace) = onScreen { currentOnOpen(place) }
            override fun copy(text: String) = onScreen { currentCopy(text) }
            override fun close() = onScreen { currentOnClose() }

            private fun onScreen(block: () -> Unit) {
                scope.launch(Dispatchers.Main) { block() }
            }
        }
    }

    /** What is meant for someone who looks at the terminal ends, unless it is shown somewhere else by now. */
    fun leave() {
        if (session.host === host) session.leftScreen()
    }
    DisposableEffect(host) {
        session.host = host
        onDispose {
            // Another screen can take the place of this one without the user going anywhere.
            if (activity?.isChangingConfigurations != true) leave()
            if (session.host === host) session.host = null
            // Nobody is there any more to get an answer.
            asking.answered(null)
        }
    }
    // A question of Android's own covers the app as well, but the user is still here.
    LeaveEffect { if (!asking.isAsking) leave() }
}

/** One question to the user at a time, and the wait for its answer. */
private class Asking {
    /** Two commands of one line can have a question at the same time, and Android refuses the second one. */
    private val turn = Mutex()
    private var answer: CompletableDeferred<Any?>? = null
    val isAsking: Boolean get() = answer != null

    /**
     * Has [start] show the question, unless there [isNoNeed] to by now. Returns what [answered] is told, which is null
     * when nobody has answered.
     */
    suspend fun ask(isNoNeed: () -> Boolean = { false }, start: () -> Unit): Any? = withContext(Dispatchers.Main) {
        turn.withLock {
            if (isNoNeed()) return@withContext null
            val mine = CompletableDeferred<Any?>()
            answer = mine
            try {
                start()
                mine.await()
            } finally {
                answer = null
            }
        }
    }

    fun answered(with: Any?) {
        answer?.complete(with)
    }
}

/**
 * What the word at the cursor could become, for a tap. The commands that were entered last come first, with a key
 * behind them that forgets all of those. While a command runs, a key that ends it.
 */
@Composable
private fun RowScope.Suggestions(
    state: ShellState,
    onAccept: (String) -> Unit,
    onClear: () -> Unit,
    onStop: () -> Unit,
    showsRunning: Boolean,
) {
    val running = state.running
    if (running == null) {
        state.suggestions.forEachIndexed { index, word ->
            PillKey({ onAccept(word) }, word)
            if (index == state.lately - 1) {
                PillKey(onClear, stringResource(R.string.terminal_forget), icon = AppIcons.Trash)
            }
        }
        return
    }
    PillKey(onStop, stringResource(R.string.action_stop), active = true)
    if (showsRunning) {
        Text(
            text = state.next.let { next ->
                val now = running.lineSequence().first()
                if (next == null) now else stringResource(R.string.terminal_running_then, now, next)
            },
            style = AppTheme.typography.subhead,
            color = AppTheme.colors.secondaryLabel,
            maxLines = 1,
            modifier = Modifier.align(Alignment.CenterVertically).padding(start = 6.dp),
        )
    }
}

private const val SAVE_SIZE_AFTER_MILLIS = 600L

@Preview(widthDp = 360)
@Composable
private fun SuggestionsPreview() {
    AppTheme {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val state = ShellState(suggestions = listOf("scan", "ping nas.lan", "help"), lately = 2)
            Suggestions(state, onAccept = {}, onClear = {}, onStop = {}, showsRunning = true)
        }
    }
}
