package com.danyt.meerkat.feature.home

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.help.portNote
import com.danyt.meerkat.core.links.ToolLink
import com.danyt.meerkat.core.links.hint
import com.danyt.meerkat.core.links.icon
import com.danyt.meerkat.core.links.title
import com.danyt.meerkat.core.links.typedLinks
import com.danyt.meerkat.core.net.MAX_TARGET_SIZE
import com.danyt.meerkat.core.net.serviceGroup
import com.danyt.meerkat.core.net.serviceName
import com.danyt.meerkat.core.ssh.SSH_PORT
import com.danyt.meerkat.core.ssh.SshHost

/**
 * Something that the search in the toolbox has found, as a row.
 *
 * @property key stays the same while more is typed, although the row can say something else then.
 * @property open what a tap does, or null for a row that only tells something.
 * @property fillsIn whether a tap puts it into the search field, instead of leading somewhere.
 */
internal class Finding(
    val key: Any,
    val title: String,
    val about: String?,
    val icon: ImageVector,
    val open: (() -> Unit)?,
    val fillsIn: Boolean = false,
)

/** Rows of the same kind, under a heading. There is always at least one. */
internal class FindingSection(@param:StringRes val title: Int, val findings: List<Finding>)

/** What [query] finds, the most likely things first. Nothing for a blank one. */
@Composable
internal fun rememberFindings(
    query: String,
    sources: SearchSources,
    places: List<SearchPlace>,
    actions: SearchActions,
    onQuery: (String) -> Unit,
): List<FindingSection> {
    val resources = LocalResources.current
    // The findings are kept while they are the same, but what they do has to go by the latest.
    val latest by rememberUpdatedState(actions)
    val fillIn by rememberUpdatedState(onQuery)
    val texts = remember(places, resources) {
        fun text(@StringRes id: Int) = resources.getString(id)
        places.map { it to SearchText(text(it.title), text(it.about), text(it.words)) }
    }
    return remember(query, sources, texts, resources) {
        if (query.isBlank()) return@remember emptyList()
        val (settings, tools) = search(query, texts).partition { it.isSetting }
        // Those for the host that was typed stand among the tools that fit it.
        val exact = sources.servers.filter { it.host.equals(query.trim(), ignoreCase = true) }
        fun place(place: SearchPlace) = Finding(
            key = place.title,
            title = resources.getString(place.title),
            about = resources.getString(place.about),
            icon = place.icon,
            open = { latest.onOpen(place.route) },
        )
        fun server(server: SshHost) = Finding(
            key = server.id,
            title = server.label,
            about = server.address.takeIf { it != server.label } ?: resources.getString(R.string.toolbox_server),
            icon = AppIcons.Terminal,
            open = { latest.onOpenServer(server.id) },
        )
        listOf(
            FindingSection(R.string.link_open_in_section, resources.fitting(query, exact) { latest }),
            FindingSection(R.string.toolbox_port, resources.portNotes(query)),
            FindingSection(R.string.feature_tools_title, tools.take(MAX_TOOLS).map(::place)),
            FindingSection(R.string.toolbox_servers, (serversIn(query, sources.servers) - exact.toSet()).map(::server)),
            FindingSection(
                title = R.string.toolbox_hosts,
                findings = knownHosts(query, sources.recents, sources.devices).take(MAX_HOSTS).map { host ->
                    val source = if (host.isRecent) R.string.toolbox_recent else R.string.toolbox_scanned
                    Finding(
                        key = host.name,
                        title = host.name,
                        about = listOfNotNull(host.address, resources.getString(source)).joinToString(" · "),
                        icon = if (host.isRecent) AppIcons.Clock else AppIcons.Lan,
                        // Its address is sure to work, where its name may only be known to itself.
                        open = { fillIn(host.address ?: host.name) },
                        fillsIn = true,
                    )
                },
            ),
            FindingSection(R.string.settings, settings.take(MAX_SETTINGS).map(::place)),
        ).filter { it.findings.isNotEmpty() }
    }
}

/** The tools for the address, name, or network in [query]. [saved] are servers with that host. */
private fun Resources.fitting(query: String, saved: List<SshHost>, actions: () -> SearchActions): List<Finding> {
    fun finding(link: ToolLink) = Finding(
        key = link.title,
        title = getString(link.title),
        about = getString(link.hint),
        icon = link.icon,
        open = { actions().onOpenLink(link) },
    )
    val network = networkIn(query)
    // A whole network can be scanned and looked up, but nobody can log in to it.
    val links = typedLinks(query).filter { network == null || it is ToolLink.Whois }
    // Where there is something to ping, somebody can log in, too. A stored server can also have a name that only the
    // network there knows.
    val host = links.firstNotNullOfOrNull { (it as? ToolLink.Ping)?.host }
    val ssh = saved.map { server ->
        Finding(
            key = server.id,
            title = getString(R.string.feature_ssh_title),
            about = getString(R.string.toolbox_ssh_saved, server.label),
            icon = AppIcons.Terminal,
            open = { actions().onOpenServer(server.id) },
        )
    }.ifEmpty { listOfNotNull(host?.let { finding(ToolLink.Ssh(it, SSH_PORT)) }) }
    val scan = when (network) {
        TypedNetwork.Scannable -> getString(R.string.toolbox_network) to { actions().onScanNetwork(query.trim()) }
        TypedNetwork.TooLarge -> getString(R.string.lan_target_error_too_large, MAX_TARGET_SIZE) to null
        else -> null
    }?.let { (about, open) -> Finding("scan", getString(R.string.feature_lan_title), about, AppIcons.Lan, open) }
    val (before, after) = links.map { it to finding(it) }.partition { (link, _) ->
        link is ToolLink.Web || link is ToolLink.Ports || link is ToolLink.Ping || link is ToolLink.Traceroute
    }
    return listOfNotNull(scan) + before.map { it.second } + ssh + after.map { it.second }
}

/** What the port that was asked for is usually for. */
private fun Resources.portNotes(query: String): List<Finding> {
    val (port, protocols) = portIn(query) ?: return emptyList()
    return protocols.map { protocol ->
        val number = "$port/${protocol.name.lowercase()}"
        Finding(
            key = protocol,
            title = listOfNotNull(number, serviceName(port, protocol)).joinToString("  "),
            about = getString(portNote(port, protocol)),
            icon = serviceGroup(port, protocol)?.icon ?: AppIcons.Ports,
            open = null,
        )
    }
}

private const val MAX_TOOLS = 8
private const val MAX_HOSTS = 5
private const val MAX_SETTINGS = 6
