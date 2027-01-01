package com.danyt.meerkat.feature.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppScaffold
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.FormColumn
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.IconButton
import com.danyt.meerkat.core.design.Note
import com.danyt.meerkat.core.design.ScrollingRows
import com.danyt.meerkat.core.design.SecondaryButton
import com.danyt.meerkat.core.design.TextField
import com.danyt.meerkat.core.design.Unfolds
import com.danyt.meerkat.core.links.DnsServerField
import com.danyt.meerkat.core.net.DnsServers
import com.danyt.meerkat.core.net.MAX_DNS_SERVERS
import com.danyt.meerkat.core.net.PublicDnsServers
import com.danyt.meerkat.core.net.dnsServerAt
import com.danyt.meerkat.core.net.holds
import com.danyt.meerkat.core.settings.DnsServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * @property saved the user's list.
 * @property address the typed address, and [name] the typed name.
 * @property isWrong whether [address] was refused on the last attempt to save it.
 * @property edited the address of the saved server that is being changed, or null for a new one.
 */
@Immutable
data class DnsServersUiState(
    val saved: List<DnsServer> = emptyList(),
    val address: String = "",
    val name: String = "",
    val isWrong: Boolean = false,
    val edited: String? = null,
) {
    /** Whether the list takes no other one. Those that are in it can still be changed. */
    val isFull: Boolean get() = edited == null && saved.size >= MAX_DNS_SERVERS
}

class DnsServersViewModel(private val servers: DnsServers) : ViewModel() {
    private val form = MutableStateFlow(DnsServersUiState(saved = servers.saved.value))

    val uiState: StateFlow<DnsServersUiState> = combine(form, servers.saved) { form, saved ->
        // One that has just been removed is a new one again.
        form.copy(saved = saved, edited = form.edited?.takeIf(saved::holds))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), form.value)

    fun setAddress(text: String) = form.update { it.copy(address = text, isWrong = false) }

    fun setName(text: String) = form.update { it.copy(name = text) }

    /** Puts a saved server into the fields, to be changed there. Once more takes it out again. */
    fun edit(server: DnsServer) = form.update {
        if (it.edited == server.address) DnsServersUiState() else {
            DnsServersUiState(address = server.address, name = server.name, edited = server.address)
        }
    }

    /**
     * Saves what is in the fields and empties them. An address that is none gets marked, and with a full list they stay
     * as they are. True when it was saved.
     */
    fun save(): Boolean {
        val now = uiState.value
        val server = dnsServerAt(form.value.address, form.value.name)
        if (server == null) {
            form.update { it.copy(isWrong = true) }
            return false
        }
        if (!servers.save(server, before = now.edited)) return false
        form.value = DnsServersUiState()
        return true
    }

    fun remove(server: DnsServer) = servers.remove(server.address)
}

/** The list of the user's DNS servers, which can be picked wherever a DNS server is asked for. */
@Composable
fun DnsServersScreen(viewModel: DnsServersViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    DnsServersContent(
        state = state,
        onBack = onBack,
        onAddress = viewModel::setAddress,
        onName = viewModel::setName,
        onEdit = viewModel::edit,
        onSave = { if (viewModel.save()) focus.clearFocus() },
        onRemove = viewModel::remove,
    )
}

@Composable
private fun DnsServersContent(
    state: DnsServersUiState,
    onBack: () -> Unit,
    onAddress: (String) -> Unit,
    onName: (String) -> Unit,
    onEdit: (DnsServer) -> Unit,
    onSave: () -> Unit,
    onRemove: (DnsServer) -> Unit,
) {
    AppScaffold(title = stringResource(R.string.dns_servers_title), onTitleClick = onBack) {
        item(key = "saved") {
            GroupedSection(
                header = stringResource(R.string.dns_servers_saved),
                help = stringResource(R.string.dns_servers_help),
            ) {
                ScrollingRows(
                    rows = state.saved,
                    rowKey = { it.address },
                    empty = { GroupedRow(stringResource(R.string.dns_servers_empty), enabled = false) },
                ) { server ->
                    GroupedRow(
                        title = server.label,
                        subtitle = server.address.takeIf { it != server.label },
                        titleColor = AppTheme.colors.run { if (server.address == state.edited) accent else label },
                        onClick = { onEdit(server) },
                        clickLabel = stringResource(R.string.dns_servers_edit),
                        trailing = {
                            IconButton(
                                icon = AppIcons.Close,
                                contentDescription = stringResource(R.string.scope_remove, server.label),
                                onClick = { onRemove(server) },
                            )
                        },
                    )
                }
            }
        }
        item(key = "form") {
            FormColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 22.dp)) {
                DnsServerField(
                    value = state.address,
                    onValueChange = onAddress,
                    label = stringResource(R.string.dns_servers_address),
                    isWrong = state.isWrong,
                    imeAction = ImeAction.Next,
                )
                TextField(
                    value = state.name,
                    onValueChange = onName,
                    label = stringResource(R.string.dns_servers_name),
                    placeholder = stringResource(R.string.dns_servers_name_placeholder),
                    // A name such as "pfSense" is no word, and nothing to be corrected.
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSave() }),
                    clearable = true,
                )
                val action = if (state.edited == null) R.string.dns_servers_add else R.string.dns_servers_change
                SecondaryButton(
                    text = stringResource(action),
                    onClick = onSave,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.address.isNotBlank() && !state.isFull,
                )
                Unfolds(state.isFull) { Note(stringResource(R.string.dns_servers_full, MAX_DNS_SERVERS)) }
            }
        }
        item(key = "public") {
            GroupedSection(
                header = stringResource(R.string.dns_servers_public),
                help = stringResource(R.string.dns_servers_public_help),
            ) {
                PublicDnsServers.forEach { GroupedRow(it.label, value = it.address) }
            }
        }
    }
}

@Preview
@Composable
private fun DnsServersPreview() {
    AppTheme {
        DnsServersContent(
            state = DnsServersUiState(listOf(DnsServer("192.168.1.5", "Pi-hole"), DnsServer("2620:fe::fe"))),
            onBack = {},
            onAddress = {},
            onName = {},
            onEdit = {},
            onSave = {},
            onRemove = {},
        )
    }
}
