package org.crabplay.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class HomeNetworkTest {
    @Test
    fun choosesOnlyPrivateIpv4OnTheSelectedInterface() {
        val excluded = listOf(
            "127.0.0.1", "0.0.0.0", "169.254.1.5", "100.64.12.1",
            "192.0.2.8", "172.32.0.2", "fe80::1", "fd00::1",
        ).map(InetAddress::getByName)
        assertNull(privateAddress(excluded))
        for (ip in listOf("10.2.3.4", "172.16.0.12", "172.31.1.2", "192.168.1.10")) {
            assertEquals(ip, privateAddress(excluded + InetAddress.getByName(ip)))
        }
    }
}
