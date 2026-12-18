package org.crabplay.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class LanServerDiscoveryTest {
    private val local = InetAddress.getByName("192.168.5.8")

    @Test
    fun usesTheAnnouncedPortAndRecognizesHttpsOnly() {
        val hosts = listOf(local)
        assertEquals("http://192.168.5.8:8091", lanServer("Box", hosts, 8091, 8443)?.url)
        assertEquals("https://192.168.5.8:8443", lanServer("Box", hosts, 8443, 8443)?.url)
        assertEquals("Box", lanServer("  Box\n\u202e", hosts, 80, null)?.name)
        assertEquals("192.168.5.8", lanServer("", hosts, 80, null)?.name)
    }

    @Test
    fun selectsPrivateAddressesAndBracketsIpv6() {
        val privateV6 = InetAddress.getByName("fd12::3")
        val public = InetAddress.getByName("203.0.113.2")
        val hosts = listOf(public, privateV6, local)
        assertEquals("http://192.168.5.8:8090", lanServer("Box", hosts, 8090, null)?.url)
        val host = privateV6.hostAddress
        assertEquals("http://[$host]:8090", lanServer("Box", listOf(privateV6), 8090, null)?.url)
    }

    @Test
    fun ignoresLoopbackUnspecifiedPublicAndInvalidPorts() {
        val hosts = listOf("::1", "fe80::1", "127.0.0.1", "0.0.0.0", "224.0.0.251", "203.0.113.2")
        for (host in hosts) {
            assertNull(lanServer("Box", listOf(InetAddress.getByName(host)), 8090, null))
        }
        for (port in listOf(-1, 0, 65536)) {
            assertNull(lanServer("Box", listOf(local), port, null))
        }
    }
}
