package com.danyt.meerkat.feature.tools

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.HeaderIconButton
import com.danyt.meerkat.core.design.InfoHeading
import com.danyt.meerkat.core.design.InfoText
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.PrimaryButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.help.IntroDialog
import com.danyt.meerkat.core.help.IntroKeys
import com.danyt.meerkat.core.help.Intros
import com.danyt.meerkat.core.help.rememberIntro
import com.danyt.meerkat.core.links.OpenInButton
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.hostLinks
import com.danyt.meerkat.core.net.Whois
import com.danyt.meerkat.core.net.WhoisField
import com.danyt.meerkat.core.net.WhoisResult
import com.danyt.meerkat.core.net.whoisQuery
import com.danyt.meerkat.core.reports.ReportStore
import com.danyt.meerkat.core.reports.ReportingViewModel
import com.danyt.meerkat.core.reports.ToolReport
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
    input: String? = null,
) : ReportingViewModel(reportStore) {
    private val _state = MutableStateFlow(WhoisUiState(input = input.orEmpty()))
    val state: StateFlow<WhoisUiState> = _state.asStateFlow()

    fun setInput(text: String) = _state.update { it.copy(input = text, failed = false) }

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
    var showReport by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current
    val copy = rememberCopyText()
    var rawShown by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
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
    ) {
        item(key = "form") {
            Column(ToolInset.padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                PrimaryButton(
                    text = stringResource(if (state.running) R.string.tool_dns_asking else R.string.tool_dns_look_up),
                    onClick = lookUp,
                    enabled = canLookUp,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.failed) Note(stringResource(R.string.tool_whois_failed))
            }
        }
        state.result?.let { result ->
            item(key = "summary") {
                GroupedSection(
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
                    header = stringResource(R.string.tool_whois_raw),
                    headerAction = {
                        HeaderIconButton(
                            icon = if (rawShown) AppIcons.ChevronUp else AppIcons.ChevronDown,
                            contentDescription = stringResource(
                                if (rawShown) R.string.action_collapse else R.string.action_expand,
                            ),
                            onClick = { rawShown = !rawShown },
                        )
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
        // After Android closes the app in the background the sheet's state comes back, but not the result.
        visible = showReport && state.hasReport(),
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
        style = AppTheme.typography.caption,
        fontFamily = FontFamily.Monospace,
        color = AppTheme.colors.label,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

internal val WhoisField.label: Int
    get() = when (this) {
        WhoisField.Domain -> R.string.tool_whois_domain
        WhoisField.Registrar -> R.string.tool_whois_registrar
        WhoisField.Created -> R.string.tool_whois_created
        WhoisField.Updated -> R.string.tool_whois_updated
        WhoisField.Expires -> R.string.tool_whois_expires
        WhoisField.Status -> R.string.tool_whois_status
        WhoisField.NameServers -> R.string.tool_whois_name_servers
        WhoisField.Dnssec -> R.string.tool_whois_dnssec
        WhoisField.Range -> R.string.tool_whois_range
        WhoisField.NetName -> R.string.tool_whois_net_name
        WhoisField.Organisation -> R.string.tool_whois_organisation
        WhoisField.Country -> R.string.tool_whois_country
        WhoisField.Abuse -> R.string.tool_whois_abuse
    }
