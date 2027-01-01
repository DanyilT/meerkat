package com.danyt.meerkat.feature.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danyt.meerkat.core.links.RecentHosts
import com.danyt.meerkat.core.net.Device
import com.danyt.meerkat.core.net.LanScanSession
import com.danyt.meerkat.core.ssh.SshHost
import com.danyt.meerkat.core.ssh.SshStore
import java.io.IOException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What the search bar knows from before, next to the tools and the settings.
 *
 * @property recents the hosts that the tools were used with last, the last one first.
 * @property servers the stored SSH servers.
 * @property devices what the last scan of a network has found.
 */
@Immutable
data class SearchSources(
    val recents: List<String> = emptyList(),
    val servers: List<SshHost> = emptyList(),
    val devices: List<Device> = emptyList(),
)

/**
 * Behind the search bar, which the toolbox has, and the dashboard too when the user wants that.
 *
 * @property places what can be found by a word.
 */
class SearchViewModel(
    val places: List<SearchPlace>,
    private val recentHosts: RecentHosts,
    private val sshStore: SshStore,
    lanScan: LanScanSession,
) : ViewModel() {
    val sources: StateFlow<SearchSources> =
        combine(recentHosts.hosts, sshStore.book, lanScan.state) { recents, book, scan ->
            SearchSources(recents, book?.hosts.orEmpty(), scan.devices)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SearchSources(
                recents = recentHosts.hosts.value,
                servers = sshStore.book.value?.hosts.orEmpty(),
                devices = lanScan.state.value.devices,
            ),
        )

    init {
        viewModelScope.launch { recentHosts.load() }
        viewModelScope.launch {
            try {
                sshStore.load()
            } catch (_: IOException) {
                // Then no server is found.
            }
        }
    }

    /** Forgets the hosts that were used last. */
    fun clearRecents() {
        viewModelScope.launch { recentHosts.clear() }
    }
}
