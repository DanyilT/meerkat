package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.FoldButton
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.RunOutcome
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.design.fades
import com.danyt.meerkat.core.design.onHold
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.HostMemory
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.WithHostsUsedLast
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.Whois
import com.danyt.meerkat.core.net.WhoisField
import com.danyt.meerkat.core.net.WhoisResult
import com.danyt.meerkat.core.net.whoisQuery
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
import com.danyt.meerkat.core.text.label
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class WhoisUiState(
    val input: String = "",
    val running: Boolean = false,
    val result: WhoisResult? = null,
    val failed: Boolean = false,
    val answeredAt: Long? = null,
)

/** @param input filled in from the start, as by a link from another tool. */
class WhoisViewModel(
    private val whois: Whois,
    reportStore: ReportStore,
    val memory: HostMemory,
    input: String? = null,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(WhoisUiState(input = input.orEmpty()))
    val state: StateFlow<WhoisUiState> = _state.asStateFlow()

    fun setInput(text: String) = _state.update { it.copy(input = text, failed = false) }

    fun clear() = _state.update { WhoisUiState(it.input) }

    /** Looks the typed name or address up. Runs only on the user's tap. */
    fun lookUp() {
        val input = _state.value.input
        if (whoisQuery(input) == null || _state.value.running) return
        viewModelScope.launch {
            _state.update { it.copy(running = true, failed = false, result = null) }
            val result = try {
                whois.lookup(input)
            } catch (_: IOException) {
                null
            }
            result?.let { memory.used(it.query) }
            _state.update {
                it.copy(
                    running = false,
                    result = result,
                    failed = result == null,
                    answeredAt = System.currentTimeMillis(),
                )
            }
        }
    }
}

/** Whois: who registered a domain or an address block, from the public registration databases. */
@Composable
fun WhoisScreen(
    viewModel: WhoisViewModel,
    intros: Intros,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
    onOpenLink: (ToolLink) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val intro = rememberIntro(intros, IntroKeys.WHOIS)
    var showReport by remember { mutableStateOf(false) }
    val resources = LocalResources.current
    val copy = rememberCopyText()
    var rawShown by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val animate = AppTheme.animationsEnabled
    val canLookUp = whoisQuery(state.input) != null && !state.running
    val lookUp = {
        if (canLookUp) {
            // The answer comes below the form, where the keyboard is.
            focus.clearFocus()
            viewModel.lookUp()
        }
    }
    AppScaffold(
        title = stringResource(R.string.tool_whois_title),
        onTitleClick = onBack,
        actions = { ToolActions(intro, hasReport = state.hasReport(), onReport = { showReport = true }) },
        onClear = viewModel::clear.takeIf { state.hasReport() },
        outcome = RunOutcome.Found.takeIf { state.hasReport() },
    ) {
        item(key = "form") {
            FormColumn(ToolInset.padding(bottom = 22.dp)) {
                WithHostsUsedLast(viewModel.memory, state.input, viewModel::setInput, fits = { it is ToolLink.Whois }) {
                    TextField(
                        value = state.input,
                        onValueChange = viewModel::setInput,
                        label = stringResource(R.string.tool_whois_input),
                        placeholder = stringResource(R.string.tool_whois_placeholder),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(onSearch = { lookUp() }),
                        clearable = true,
                    )
                }
                PrimaryButton(
                    text = stringResource(if (state.running) R.string.tool_dns_asking else R.string.tool_dns_look_up),
                    onClick = lookUp,
                    enabled = canLookUp,
                    modifier = Modifier.fillMaxWidth(),
                )
                Unfolds(state.failed) { Note(stringResource(R.string.tool_whois_failed)) }
            }
        }
        state.result?.let { result ->
            item(key = "summary") {
                GroupedSection(
                    modifier = Modifier.fades(this, animate),
                    header = result.query,
                    headerAction = {
                        OpenInButton(hostLinks(result.query).filterNot { it is ToolLink.Whois }, onOpenLink)
                    },
                    footer = stringResource(R.string.tool_whois_servers, result.servers.joinToString(" › ")),
                ) {
                    if (result.fields.isEmpty()) GroupedRow(stringResource(R.string.tool_whois_no_summary))
                    WhoisField.entries.forEach { field ->
                        val values = result.fields[field] ?: return@forEach
                        val text = values.joinToString("\n")
                        GroupedRow(
                            title = stringResource(field.label),
                            subtitle = text,
                            onLongClick = { copy(text) },
                        )
                    }
                }
            }
            item(key = "raw") {
                GroupedSection(
                    modifier = Modifier.fades(this, animate),
                    header = stringResource(R.string.tool_whois_raw),
                    headerAction = {
                        FoldButton(!rawShown, stringResource(R.string.tool_whois_raw)) { rawShown = !rawShown }
                    },
                    expanded = rawShown,
                ) {
                    // Raw output, so monospace; a long press copies all of it.
                    RawText(result.raw, onLongClick = { copy(result.raw) })
                }
            }
        }
    }

    ToolReport(
        visible = showReport,
        viewModel = viewModel,
        report = { whoisReport(resources, state) },
        onDismiss = { showReport = false },
        onOpenReport = onOpenReport,
    )
    IntroDialog(intro, stringResource(R.string.tool_whois_title)) {
        InfoText(stringResource(R.string.intro_whois_what))
        InfoHeading(stringResource(R.string.intro_whois_how_heading))
        InfoText(stringResource(R.string.intro_whois_how))
        InfoHeading(stringResource(R.string.intro_privacy_heading))
        InfoText(stringResource(R.string.intro_whois_privacy))
    }
}

/** A server's raw answer, in monospace as raw output is. A long press calls [onLongClick]. */
@Composable
internal fun RawText(text: String, onLongClick: () -> Unit) {
    Text(
        text = text,
        style = AppTheme.typography.raw,
        color = AppTheme.colors.label,
        modifier = Modifier
            .fillMaxWidth()
            .onHold(action = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}
