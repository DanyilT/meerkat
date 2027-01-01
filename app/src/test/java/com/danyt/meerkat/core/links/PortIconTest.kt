package com.danyt.meerkat.core.links

import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.net.Protocol
import com.danyt.meerkat.core.net.commonPorts
import com.danyt.meerkat.core.net.serviceName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PortIconTest {
    @Test
    fun `every port that has a name has an icon that fits`() {
        Protocol.entries.forEach { protocol ->
            val plain = commonPorts(protocol).filter { portIcon(it, protocol) === AppIcons.Ports }
            assertEquals(emptyList<String>(), plain.map { "$it ${serviceName(it, protocol)}" })
        }
    }

    @Test
    fun `the others have the one of the port scanner`() {
        assertSame(AppIcons.Ports, portIcon(12345, Protocol.Tcp))
        assertSame(AppIcons.Ports, portIcon(12345, Protocol.Udp))
        // The same number is something else over UDP.
        assertSame(AppIcons.Terminal, portIcon(514, Protocol.Tcp))
        assertSame(AppIcons.Reports, portIcon(514, Protocol.Udp))
    }
}
