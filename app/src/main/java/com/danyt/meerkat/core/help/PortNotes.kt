package com.danyt.meerkat.core.help

import androidx.annotation.StringRes
import com.danyt.meerkat.R
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.webPageAt

/**
 * What an open [port] is usually for, in a sentence or two, and what to look out for. Like the names of services it
 * goes by the number alone, and another program can be behind it.
 */
@StringRes
fun portNote(port: Int, protocol: Protocol): Int = when (protocol) {
    Protocol.Tcp -> tcpNote(port)
    Protocol.Udp -> udpNote(port)
} ?: R.string.port_note_unknown

private fun tcpNote(port: Int): Int? = when (port) {
    20, 21, 2121 -> R.string.port_note_ftp
    22, 2222 -> R.string.port_note_ssh
    23 -> R.string.port_note_telnet
    25 -> R.string.port_note_smtp
    53 -> R.string.port_note_dns
    79, 113 -> R.string.port_note_finger
    88 -> R.string.port_note_kerberos
    110, 143 -> R.string.port_note_mail
    111 -> R.string.port_note_rpc
    119 -> R.string.port_note_news
    135 -> R.string.port_note_msrpc
    139, 445 -> R.string.port_note_smb
    179 -> R.string.port_note_bgp
    389, 636 -> R.string.port_note_ldap
    427 -> R.string.port_note_slp
    465, 587 -> R.string.port_note_submission
    514 -> R.string.port_note_rsh
    515, 631, 9100 -> R.string.port_note_print
    543 -> R.string.port_note_klogin
    548 -> R.string.port_note_afp
    554 -> R.string.port_note_video
    873 -> R.string.port_note_rsync
    990 -> R.string.port_note_ftps
    993, 995 -> R.string.port_note_mail_tls
    1025 -> R.string.port_note_msrpc_part
    1080, 3128 -> R.string.port_note_proxy
    1194 -> R.string.port_note_vpn
    1433, 1521, 3306, 5432, 6379, 8086, 9200, 11211, 27017 -> R.string.port_note_database
    1723 -> R.string.port_note_pptp
    1883, 8883 -> R.string.port_note_mqtt
    2049 -> R.string.port_note_nfs
    2375 -> R.string.port_note_docker
    2376 -> R.string.port_note_docker_tls
    3389 -> R.string.port_note_rdp
    3689, 8200, 32400 -> R.string.port_note_media
    4444 -> R.string.port_note_metasploit
    5000 -> R.string.port_note_5000
    5001 -> R.string.port_note_synology
    5060, 5061 -> R.string.port_note_sip
    5222, 6667 -> R.string.port_note_chat
    5357 -> R.string.port_note_discovery
    5555 -> R.string.port_note_adb
    5631 -> R.string.port_note_pcanywhere
    5666 -> R.string.port_note_nagios
    5672 -> R.string.port_note_amqp
    5800, 5900, 5901 -> R.string.port_note_vnc
    5985, 5986 -> R.string.port_note_winrm
    6000 -> R.string.port_note_x11
    7000, 7100 -> R.string.port_note_airplay
    7070 -> R.string.port_note_realserver
    8008, 8009 -> R.string.port_note_cast
    8123 -> R.string.port_note_home
    9418 -> R.string.port_note_git
    9999 -> R.string.port_note_admin
    10000 -> R.string.port_note_webmin
    49152, 49153 -> R.string.port_note_upnp
    62078 -> R.string.port_note_iphone
    else -> webPageAt("", port)?.let {
        if (it.startsWith("https")) R.string.port_note_https else R.string.port_note_http
    }
}

private fun udpNote(port: Int): Int? = when (port) {
    53 -> R.string.port_note_dns
    67 -> R.string.port_note_dhcp
    68 -> R.string.port_note_dhcp_client
    69 -> R.string.port_note_tftp
    88 -> R.string.port_note_kerberos
    111 -> R.string.port_note_rpc
    123 -> R.string.port_note_ntp
    137, 138 -> R.string.port_note_netbios
    161, 162 -> R.string.port_note_snmp
    500, 1194, 4500, 51820 -> R.string.port_note_vpn
    514 -> R.string.port_note_syslog
    520 -> R.string.port_note_rip
    631 -> R.string.port_note_print
    1434 -> R.string.port_note_database
    1900 -> R.string.port_note_upnp
    3702 -> R.string.port_note_discovery
    5060 -> R.string.port_note_sip
    5353, 5355 -> R.string.port_note_mdns
    else -> null
}
