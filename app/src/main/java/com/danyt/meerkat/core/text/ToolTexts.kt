package com.danyt.meerkat.core.text

import android.content.res.Resources
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.ConnectProblem
import com.danyt.meerkat.core.net.HotspotFailure
import com.danyt.meerkat.core.net.NetcatEvent
import com.danyt.meerkat.core.net.NetcatNote
import com.danyt.meerkat.core.net.WhoisField
import com.danyt.meerkat.core.ssh.SshKeyException

// Words for what the network tools report, shared by their screens, the reports, and the terminal.

/** Why a connection could not be made, in words. */
internal val ConnectProblem.message: Int
    get() = when (this) {
        ConnectProblem.UnknownHost -> R.string.tool_unknown_host
        ConnectProblem.Refused -> R.string.tool_connect_refused
        ConnectProblem.Timeout -> R.string.tool_connect_timeout
        ConnectProblem.NoRoute -> R.string.tool_ping_no_route
        ConnectProblem.Failed -> R.string.tool_failed
    }

/** Why a private key could not be read. */
internal val SshKeyException.Problem.message: Int
    get() = when (this) {
        SshKeyException.Problem.NeedsPassphrase -> R.string.ssh_key_locked
        SshKeyException.Problem.WrongPassphrase -> R.string.ssh_key_wrong_passphrase
        SshKeyException.Problem.PublicKey -> R.string.ssh_key_is_public
        SshKeyException.Problem.Outdated -> R.string.ssh_key_outdated
        SshKeyException.Problem.NotAKey -> R.string.ssh_key_not_a_key
    }

/** Why a local-only hotspot could not be started. */
internal val HotspotFailure.message: Int
    get() = when (this) {
        HotspotFailure.Unsupported -> R.string.hotspot_local_unsupported
        HotspotFailure.NoPermission -> R.string.hotspot_permission_message
        HotspotFailure.IncompatibleMode -> R.string.hotspot_failed_mode
        HotspotFailure.NoChannel -> R.string.hotspot_failed_channel
        HotspotFailure.Disallowed -> R.string.hotspot_failed_disallowed
        HotspotFailure.Other -> R.string.hotspot_failed_other
    }

/** An exact number of bytes, such as "1,024 bytes". */
internal fun Resources.bytes(count: Long): String =
    getQuantityString(R.plurals.byte_count, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), "%,d".format(count))

/** A round-trip time as "12.3 ms", with fewer decimals for longer times. */
internal fun Resources.millis(millis: Double): String = getString(
    R.string.tool_millis,
    when {
        millis < 10 -> "%.2f".format(millis)
        millis < 100 -> "%.1f".format(millis)
        else -> "%.0f".format(millis)
    },
)

/** A note of the netcat log in words. */
internal fun Resources.describe(note: NetcatNote): String {
    val text = when (note.event) {
        NetcatEvent.Connected -> R.string.netcat_connected
        NetcatEvent.Listening -> R.string.netcat_listening
        NetcatEvent.Joined -> R.string.netcat_joined
        NetcatEvent.Left -> R.string.netcat_left
        NetcatEvent.TheyFinished -> R.string.netcat_they_finished
        NetcatEvent.WeFinished -> R.string.netcat_we_finished
        NetcatEvent.NobodyThere -> R.string.netcat_nobody_there
        NetcatEvent.Busy -> R.string.netcat_busy
        NetcatEvent.NotLocal -> R.string.netcat_not_local
        NetcatEvent.NotSent -> R.string.netcat_not_sent
        NetcatEvent.Lost -> R.string.netcat_lost
        NetcatEvent.Hidden -> R.string.netcat_hidden
    }
    return getString(text, note.peer.orEmpty())
}

/** The usual name of a DNS response code. */
internal fun dnsCodeName(code: Int): String = when (code) {
    0 -> "NOERROR"
    1 -> "FORMERR"
    2 -> "SERVFAIL"
    3 -> "NXDOMAIN"
    4 -> "NOTIMP"
    5 -> "REFUSED"
    else -> code.toString()
}

/** What each fact of a whois answer is called. */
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
