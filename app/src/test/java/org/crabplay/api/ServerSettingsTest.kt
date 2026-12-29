package org.crabplay.api

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
            val edited = settings.copy(
                readAhead = 70,
                adaptivePreload = false,
                smartStart = true,
                enableTorznabSearch = false,
            )
            api.updateSettings(settings, edited)

            assertEquals("/settings", server.takeRequest().path)
            assertEquals("/version", server.takeRequest().path)
            val request = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            val expected = JsonParser.parseString("""{"ReaderReadAHead":70,"AdaptivePreload":false}""")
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
                "SmartStart":true,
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
        assertEquals(true, settings.smartStart)
        assertEquals(fields, gson.toJsonTree(settings))
    }

    @Test
    fun smartStartIsIndependentOfFastReadsAndDoesNotInterruptOpenReaders() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            for (enabled in listOf(false, true)) {
                server.enqueue(MockResponse().setBody(adminFields(enabled)))
                server.enqueue(
                    MockResponse().setBody("""{"version":"0.4.4","admin":true,"role":"admin","memory_mib":64}"""),
                )
                server.enqueue(MockResponse())
                val settings = api.settings()
                assertEquals(enabled, settings.smartStart)
                assertTrue(settings.canEditSettings)
                val next = settings.copy(smartStart = !enabled)
                assertFalse(next.resetsStreams(settings))
                assertTrue(next.copy(responsiveMode = true).resetsStreams(settings))
                assertTrue(next.copy(cacheSize = 32 * MIB).resetsStreams(settings))
                assertEquals(false, next.adaptivePreload)
                assertEquals(false, next.responsiveMode)
                api.updateSettings(settings, next)
                assertEquals("/settings", server.takeRequest().path)
                assertEquals("/version", server.takeRequest().path)
                val request = server.takeRequest()
                assertEquals("/settings", request.path)
                val expected = JsonParser.parseString(
                    """{"action":"set","sets":{"SmartStart":${!enabled}}}""",
                )
                assertEquals(expected, JsonParser.parseString(request.body.readUtf8()))
            }
        }
    }

    @Test
    fun diskCacheSwitchOnlyChangesStorageAndChecksTheSavedValue() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            var settings = gson.fromJson(adminFields(true), ServerSettings::class.java)
            for (disk in listOf(true, false)) {
                val next = settings.copy(useDisk = disk)
                assertTrue(next.resetsStreams(settings))
                server.enqueue(MockResponse())
                server.enqueue(MockResponse().setBody(gson.toJson(next)))
                server.enqueue(MockResponse().setBody("""{"version":"0.4.6","admin":true}"""))
                settings = api.saveAndReadSettings(settings, next)
                val request = server.takeRequest()
                assertEquals("/settings", request.path)
                assertEquals(
                    JsonParser.parseString("""{"action":"set","sets":{"UseDisk":$disk}}"""),
                    JsonParser.parseString(request.body.readUtf8()),
                )
                assertEquals("/settings", server.takeRequest().path)
                assertEquals("/version", server.takeRequest().path)
                assertEquals(disk, settings.useDisk)
                assertEquals(64 * MIB, settings.cacheSize)
                assertEquals(50, settings.preloadCache)
                assertEquals(true, settings.smartStart)
            }
        }
    }

    @Test
    fun saveRequiresConfirmationOfOnlyTheFieldsChangedByThisClient() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            val version = """{"version":"0.4.5","admin":true}"""
            val previous = gson.fromJson(adminFields(false), ServerSettings::class.java)
            val next = previous.copy(smartStart = true)

            server.enqueue(MockResponse())
            server.enqueue(MockResponse().setBody(adminFields(false)))
            server.enqueue(MockResponse().setBody(version))
            assertThrows(SettingsNotConfirmed::class.java) {
                runBlocking { api.saveAndReadSettings(previous, next) }
            }

            // A concurrent edit from the web panel should survive saving Smart start.
            val actual = next.copy(preloadCache = 25)
            server.enqueue(MockResponse())
            server.enqueue(MockResponse().setBody(gson.toJson(actual)))
            server.enqueue(MockResponse().setBody(version))
            assertEquals(actual, api.saveAndReadSettings(previous, next))
            assertEquals(6, server.requestCount)
        }
    }

    @Test
    fun olderAdminServersDoNotReceiveNewFieldsOrNoOpWrites() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            server.enqueue(MockResponse().setBody(adminFields()))
            server.enqueue(MockResponse().setBody("{}"))
            val settings = api.settings()
            assertTrue(settings.admin)
            assertNull(settings.smartStart)
            api.updateSettings(settings, settings)
            api.updateSettings(settings, settings.copy(smartStart = true))
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse())
            api.updateSettings(settings, settings.copy(smartStart = true, responsiveMode = true))
            server.takeRequest()
            server.takeRequest()
            val request = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(JsonParser.parseString("""{"ResponsiveMode":true}"""), request.get("sets"))
        }
    }

    @Test
    fun downgradedServerMayEchoAnUnsupportedSmartStartFromItsDatabase() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            server.enqueue(MockResponse().setBody(adminFields(true)))
            server.enqueue(MockResponse().setBody("""{"version":"0.4.3","admin":true}"""))
            server.enqueue(MockResponse().setBody(adminFields()))
            server.enqueue(MockResponse())

            val settings = api.settings()
            assertNull(settings.smartStart)
            assertEquals(false, settings.responsiveMode)
            api.updateSettings(settings, settings.copy(smartStart = true, preloadCache = 25))

            server.takeRequest()
            server.takeRequest()
            val probe = server.takeRequest()
            assertEquals("/settings", probe.path)
            val action = JsonParser.parseString(probe.body.readUtf8()).asJsonObject.get("action")
            assertEquals("defaults", action.asString)
            val update = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(JsonParser.parseString("""{"PreloadCache":25}"""), update.get("sets"))
        }
    }

    @Test
    fun developmentBuildsCanAdvertiseSupportAndFailedProbesKeepOtherControls() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            for (supported in listOf(true, false)) {
                server.enqueue(MockResponse().setBody(adminFields(true)))
                server.enqueue(MockResponse().setBody("""{"version":"0.2.3","admin":true}"""))
                val defaults = if (supported) {
                    MockResponse().setBody(adminFields(false))
                } else {
                    MockResponse().setResponseCode(404)
                }
                server.enqueue(defaults)
                val settings = api.settings()
                assertEquals(if (supported) true else null, settings.smartStart)
                assertEquals(50, settings.preloadCache)
                assertTrue(settings.canEditSettings)
            }
        }
    }

    @Test
    fun anAnonymousConnectionWithoutAdminAccessCanOnlyEditLanFields() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            server.enqueue(MockResponse().setBody(adminFields(true)))
            server.enqueue(MockResponse().setBody("""{"admin":false,"role":null,"memory_mib":null}"""))
            server.enqueue(MockResponse())
            val settings = api.settings()
            assertTrue(settings.canEditSettings)
            assertFalse(settings.admin)
            assertNull(settings.smartStart)
            assertNull(settings.responsiveMode)
            assertNull(settings.memoryMiB)

            api.updateSettings(settings, settings.copy(smartStart = false, preloadCache = 25))
            server.takeRequest()
            server.takeRequest()
            val request = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(JsonParser.parseString("""{"PreloadCache":25}"""), request.get("sets"))
        }
    }

    @Test
    fun readOnlyAndNonAdminAccountsCannotSubmitSettings() {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            for (version in listOf(
                """{"admin":true,"read_only":true}""",
                """{"admin":false,"role":"user"}""",
                """{"admin":false,"role":"viewer"}""",
            )) {
                server.enqueue(MockResponse().setBody(adminFields(true)))
                server.enqueue(MockResponse().setBody(version))
                val settings = runBlocking { api.settings() }
                assertFalse(settings.canEditSettings)
                if (!settings.readOnly) {
                    assertFalse(settings.admin)
                    assertNull(settings.smartStart)
                    assertNull(settings.responsiveMode)
                }
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { api.updateSettings(settings, settings.copy(preloadCache = 10)) }
                }
            }
            assertEquals(6, server.requestCount)
        }
    }

    @Test
    fun accountPermissionsDistinguishSettingsFromLibraryControls() = runBlocking {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            suspend fun load(role: String, readOnly: Boolean = false): ServerSettings {
                server.enqueue(MockResponse().setBody(adminFields(false)))
                server.enqueue(MockResponse().setBody("""{"role":"$role","read_only":$readOnly}"""))
                return api.settings()
            }

            val admin = load("admin")
            assertTrue(admin.canEditSettings)
            assertTrue(admin.canEditLibrary)
            assertTrue(admin.canStopTorrents)
            assertFalse(gson.toJsonTree(admin).asJsonObject.has("role"))

            val user = load("user")
            assertFalse(user.canEditSettings)
            assertTrue(user.canEditLibrary)
            assertTrue(user.canStopTorrents)

            val viewer = load("viewer")
            assertFalse(viewer.canEditSettings)
            assertFalse(viewer.canEditLibrary)
            assertFalse(viewer.canStopTorrents)

            val readOnly = load("admin", readOnly = true)
            assertFalse(readOnly.canEditSettings)
            assertFalse(readOnly.canEditLibrary)
            assertTrue(readOnly.canStopTorrents)
        }
    }

    @Test
    fun videoPreloadUsesRamBudgetAndPlayerLimitsWithoutChangingTheCache() {
        val settings = gson.fromJson(adminFields(false), ServerSettings::class.java)
            .copy(cacheSize = 128 * MIB, memoryMiB = 64)
        assertEquals(VideoPreload(32 * MIB, 32 * MIB), settings.videoPreload())
        val smart = settings.copy(smartStart = true)
        assertEquals(VideoPreload(32 * MIB, 8 * MIB), smart.videoPreload())
        assertEquals(smart.videoPreload(), settings.copy(adaptivePreload = true).videoPreload())
        assertEquals(VideoPreload(64 * MIB, 8 * MIB), smart.copy(useDisk = true).videoPreload())
        assertEquals(VideoPreload(4 * MIB, 4 * MIB), smart.copy(cacheSize = 8 * MIB).videoPreload())
        assertEquals(VideoPreload(0, 0), smart.copy(preloadCache = 0).videoPreload())
        assertNull(smart.copy(preloadCache = null).videoPreload())
        assertEquals(128 * MIB, smart.cacheSize)
    }

    private fun adminFields(smartStart: Boolean? = null): String {
        val fields = JsonParser.parseString(
            """
            {
                "CacheSize":67108864,
                "UseDisk":false,
                "ConnectionsLimit":25,
                "DisableUpload":false,
                "PreloadCache":50,
                "AdaptivePreload":false,
                "ResponsiveMode":false
            }
            """.trimIndent(),
        ).asJsonObject
        if (smartStart != null) {
            fields.addProperty("SmartStart", smartStart)
        }
        return fields.toString()
    }
}
