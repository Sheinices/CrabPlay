package org.crabplay.api

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSettingsTest {
    private val gson = Gson()

    @Test
    fun cacheUsesBytesAndRejectsNonFiniteOrOutOfRangeValues() {
        assertEquals(16_384L, ServerNumber.Cache.parse("0,015625"))
        assertEquals(64 * MIB + 1, ServerNumber.Cache.parse("64.00000095367432"))
        assertEquals(32_768 * MIB, ServerNumber.Cache.parse("32768"))
        listOf("", "NaN", "Infinity", "-1", "0", "0.01", "32769").forEach { input ->
            assertNull(input, ServerNumber.Cache.parse(input))
        }
    }

    @Test
    fun integerLimitsMatchTheServer() {
        val ranges = mapOf(
            ServerNumber.Connections to 1L..512,
            ServerNumber.Port to 1024L..65_535,
            ServerNumber.Preload to 0L..100,
            ServerNumber.ReadAhead to 5L..100,
            ServerNumber.Rate to 0L..4_194_303,
            ServerNumber.Timeout to 1L..86_400,
        )
        ranges.forEach { (field, range) ->
            assertEquals(range.first, field.parse(range.first.toString()))
            assertEquals(range.last, field.parse(range.last.toString()))
            assertNull(field.parse((range.first - 1).toString()))
            assertNull(field.parse((range.last + 1).toString()))
            assertNull(field.parse("12.5"))
        }
        assertEquals(0L, ServerNumber.Port.parse("0"))
    }

    @Test
    fun onlyOneTransportMayBeDisabledAndPortOverridesWin() {
        val settings = gson.fromJson(
            """
            {
                "CacheSize":67108864,
                "ConnectionsLimit":25,
                "DisableUpload":false,
                "DisableTCP":true,
                "DisableUTP":false,
                "PeersListenPort":6881
            }
            """.trimIndent(),
            ServerSettings::class.java,
        )
        assertFalse(settings.invalidTransport)
        assertTrue(settings.copy(disableUtp = true).invalidTransport)
        assertFalse(settings.copy(disableTcp = false, disableUtp = true).invalidTransport)
        assertTrue(settings.editablePeerPort)
        assertFalse(settings.copy(fixedPeerPort = 8000).editablePeerPort)
        assertFalse(settings.copy(readOnly = true).editablePeerPort)
        assertFalse(settings.copy(offline = true).editablePeerPort)
        assertFalse(settings.copy(disableUpload = null).editablePeerPort)
    }

    @Test
    fun lanPatchPreservesMissingFieldsAndExactWireNames() = runBlocking {
        val fields = """
            {
                "CacheSize":67108864,
                "ReaderReadAHead":95,
                "AdaptivePreload":true,
                "ConnectionsLimit":25,
                "TorrentDisconnectTimeout":30,
                "EnableIPv6":true,
                "DisableTCP":false,
                "DisableUTP":false,
                "DisableDHT":true,
                "DisablePEX":false,
                "EnableLPD":true,
                "LPDIPv6":false,
                "MergeAllM3U":true,
                "ShowFSActiveTorr":false
            }
        """.trimIndent()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(fields))
            server.enqueue(
                MockResponse().setBody(
                    """{"fixed_peer_port":1234,"tcp_only":true,"rutor":true,"torznab":true}""",
                ),
            )
            server.enqueue(MockResponse())
            val api = CrabApi(server.url("/").toString())
            val settings = api.settings()
            assertFalse(settings.admin)
            assertTrue(settings.tcpOnly)
            assertEquals(1234, settings.fixedPeerPort)
            assertNull(settings.peersListenPort)
            assertNull(settings.forceEncrypt)
            assertNull(settings.trackTimecode)
            assertEquals(true, settings.adaptivePreload)
            api.updateSettings(settings.copy(readAhead = 70, adaptivePreload = false))

            assertEquals("/settings", server.takeRequest().path)
            assertEquals("/version", server.takeRequest().path)
            val request = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            val expected = JsonParser.parseString(fields).asJsonObject
            expected.addProperty("ReaderReadAHead", 70)
            expected.addProperty("AdaptivePreload", false)
            assertEquals(expected, request.getAsJsonObject("sets"))
        }
    }

    @Test
    fun administratorControlsRoundTripWithoutPathsOrKeys() {
        val fields = JsonParser.parseString(
            """
            {
                "CacheSize":67108864,
                "ConnectionsLimit":25,
                "DisableUpload":false,
                "RemoveCacheOnDrop":true,
                "ResponsiveMode":false,
                "PeersListenPort":0,
                "DisableUPNP":true,
                "ForceEncrypt":true,
                "EnableWebTorrent":false,
                "RetrackersMode":3,
                "UseTrackerMirrors":true,
                "RutorAutoUpdate":true
            }
            """.trimIndent(),
        ).asJsonObject
        val input = fields.deepCopy().apply {
            addProperty("TorrentsSavePath", "/server/cache")
            addProperty("TrackersListURL", "https://example.org/list?key=private")
        }
        val settings = gson.fromJson(input, ServerSettings::class.java)
        assertTrue(settings.admin)
        assertEquals(fields, gson.toJsonTree(settings))
    }
}
