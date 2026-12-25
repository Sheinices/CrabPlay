package org.crabplay.api

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class CrabApiTest {
    private val server = MockWebServer()
    private lateinit var api: CrabApi
    private val hash = "0123456789abcdef0123456789abcdef01234567"
    private val magnet = "magnet:?xt=urn:btih:$hash&dn=Film&tr=https%3A%2F%2Fexample.org"
    private val pending = """{"hash":"$hash","stat":1,"saved":true}"""

    @Before
    fun start() {
        server.start()
        api = CrabApi(server.url("/proxy/").toString())
    }

    @After
    fun stop() {
        server.shutdown()
    }

    @Test
    fun playerReadsVerifiedRangesThroughTheAuthenticatedServerPath() = runBlocking {
        val client = CrabApi(api.baseUrl, ServerLogin("viewer", "secret"))
        val response = """
            {
                "Hash":"$hash", "FileId":2, "FileLength":8000000000,
                "Server":"CrabServer 0.3.5", "Capacity":4096, "Filled":4000,
                "Ahead":512, "Ranges":[[0,512],[7999999888,8000000000]],
                "Torrent":{"download_speed":0,"active_peers":4,"connected_seeders":2}
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response))
        val cache = client.playbackCache(hash, 2)
        val call = server.takeRequest()
        assertEquals("/proxy/cache", call.path)
        assertEquals(ServerLogin("viewer", "secret").authorization(), call.getHeader("Authorization"))
        val query = JsonParser.parseString(call.body.readUtf8()).asJsonObject
        assertEquals("get", query.get("action").asString)
        assertEquals(2, query.get("playback_file").asInt)
        assertEquals(hash, query.get("hash").asString)
        assertEquals(512L, cache.ahead)
        assertEquals(0L, cache.speed)
        assertEquals(4, cache.peers)
        assertEquals(8_000_000_000L, cache.ranges.last().end)
        assertEquals("CrabServer 0.3.5", cache.server)
    }

    @Test
    fun playerRejectsStaleOutOfBoundsAndOversizedCacheReports() {
        val base = """
            {
                "Hash":"$hash","FileId":1,"FileLength":24,"Capacity":32,
                "Filled":8,"Ranges":[[0,8]],"Torrent":{}
            }
        """.trimIndent()
        for (invalid in listOf(
            base.replace(hash, hash.reversed()),
            base.replace("\"FileId\":1", "\"FileId\":2"),
            base.replace("[0,8]", "[6,25]"),
            base.replace("[0,8]", "[8,8]"),
            base.replace("[0,8]", "[0,6],[4,9]"),
            base + " ".repeat(512 * 1024),
        )) {
            server.enqueue(MockResponse().setBody(invalid))
            assertThrows(IOException::class.java) {
                runBlocking { api.playbackCache(hash, 1) }
            }
        }
    }

    @Test
    fun oldServerOnlyMapsCompletedPiecesOfAnUnambiguousFile() {
        val base = """
            {
                "Hash":"$hash","Capacity":32,"Filled":17,"PiecesLength":4,
                "Pieces":{
                    "3":{"Id":3,"Completed":true},
                    "0":{"Id":0,"Completed":true},
                    "2":{"Id":2,"Completed":false},
                    "1":{"Id":1,"Completed":true}
                },
                "Torrent":{"torrent_size":14,"file_stats":[{"id":1,"length":14}]}
            }
        """.trimIndent()
        fun read(json: String) = JsonParser.parseString(json).asJsonObject.playbackCache(hash, 1)
        assertEquals(listOf(CacheRange(0, 8), CacheRange(12, 14)), read(base).ranges)
        assertTrue(read(base.replace("\"length\":14", "\"length\":10")).ranges.isEmpty())
        assertTrue(read(base.replace("[{", "[{}, {")).ranges.isEmpty())
    }

    @Test
    fun serverAddressRejectsCredentialsQueriesAndUnknownSchemes() {
        val invalid = listOf(
            "http://name:secret@example.org/",
            "https://example.org/server?token=secret",
            "https://example.org/#secret",
            "https://example.org/ bad",
            "file:///local",
            "invalid",
        )
        invalid.forEach { address ->
            val failure = assertThrows(IllegalArgumentException::class.java) { CrabApi(address) }
            assertFalse(failure.message.orEmpty().contains("secret"))
        }

        val url = CrabApi(" https://[::1]:8090/base/// ").baseUrl
        assertEquals("https://[::1]:8090/base", url)
    }

    @Test
    fun echoSupportsProtocolMarkerAndProxyPath() = runBlocking {
        reply("1.2 CrabServer 0.2.0")
        assertEquals("CrabServer 0.2.0", api.echo())
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/proxy/echo", request.path)
    }

    @Test
    fun summaryDoesNotActivateSavedTorrents() = runBlocking {
        reply(
            """
            [
                {"hash":"$hash","name":"Demo","title":null,"stat":5,"saved":true},
                {"hash":"${"b".repeat(40)}","stat":4,"error":"Unavailable"}
            ]
            """.trimIndent(),
        )

        val (saved, broken) = api.list()
        assertEquals("Demo", saved.displayTitle)
        assertTrue(saved.saved)
        assertTrue(saved.files.isEmpty())
        assertEquals(5, saved.stat)
        assertEquals("Unavailable", broken.error)
        assertEquals(broken.hash, broken.displayTitle)
        assertEquals("summary", postedJson().get("action").asString)
    }

    @Test
    fun streamUrlPreservesFileIdAndEscapesFileName() = runBlocking {
        reply(
            """
            {
                "hash":"$hash",
                "stat":3,
                "torrent_size":5200000000,
                "active_peers":4,
                "download_speed":131072,
                "file_stats":[{"id":7,"path":"folder/Эпизод #1?x&y.mkv","length":5000000000}]
            }
            """.trimIndent(),
        )

        val torrent = api.get(hash)
        assertEquals("get", postedJson().get("action").asString)
        assertEquals(5_200_000_000L, torrent.size)
        assertEquals(4, torrent.activePeers)
        assertEquals(131072L, torrent.downloadSpeed)
        val file = torrent.files.single()
        assertEquals(5_000_000_000L, file.length)

        val url = api.streamUrl(torrent.hash, file).toHttpUrl()
        assertEquals(listOf("proxy", "stream", "Эпизод #1?x&y.mkv"), url.pathSegments)
        assertEquals("link=$hash&index=7&play", url.encodedQuery)
        assertNull(url.fragment)
    }

    @Test
    fun addAndEditPreserveLabelsAndDoNotSendOpaqueMetadata() = runBlocking {
        reply(pending)
        reply("")
        reply("""{"magnet":"$magnet"}""")

        val torrent = api.add(magnet, "Демо", "Film", "https://example.org/poster")
        assertTrue(torrent.saved)
        val add = postedJson()
        assertEquals("add", add.get("action").asString)
        assertEquals(magnet, add.get("link").asString)
        assertTrue(add.get("save_to_db").asBoolean)
        assertEquals("Демо", add.get("title").asString)

        api.edit(hash, "Новое имя", "Other", "")
        val edit = postedJson()
        assertEquals("set", edit.get("action").asString)
        assertEquals(hash, edit.get("hash").asString)
        assertEquals("Новое имя", edit.get("title").asString)
        assertEquals("Other", edit.get("category").asString)
        assertEquals("", edit.get("poster").asString)
        assertFalse(edit.has("data"))
        assertEquals(magnet, api.magnet(hash))
        assertEquals("magnet", postedJson().get("action").asString)
    }

    @Test
    fun uploadIncludesSaveFlagAndAnUnmodifiedBinaryFile() = runBlocking {
        reply(pending)
        val file = byteArrayOf(100, 0, -1, 101)
        ByteArrayInputStream(file).use { api.upload(it, title = "Пример") }

        val request = takeRequest()
        assertEquals("/proxy/torrent/upload", request.path)
        assertTrue(request.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data;"))
        val body = request.body.readByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(body.contains("name=\"save\"\r\n"))
        assertTrue(body.contains("\r\n\r\ntrue\r\n"))
        assertTrue(body.contains("name=\"file\"; filename=\"upload.torrent\""))
        assertTrue(body.contains(file.toString(Charsets.ISO_8859_1)))
    }

    @Test
    fun emptyAndOversizedFilesAreRejectedBeforePosting() {
        for (size in listOf(0, 8 * 1024 * 1024 + 1)) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    api.upload(ByteArrayInputStream(ByteArray(size)))
                }
            }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun dropAndRemoveSendDifferentActionsAndAcceptEmptyBodies() = runBlocking {
        reply("")
        reply("")
        api.drop(hash)
        api.remove(hash)
        assertEquals("drop", postedJson().get("action").asString)
        assertEquals("rem", postedJson().get("action").asString)
    }

    @Test
    fun remoteSettingsDoNotOverwriteHiddenOptions() = runBlocking {
        reply(
            """
            {
                "CacheSize":67108864,
                "PreloadCache":50,
                "ConnectionsLimit":25,
                "UseDisk":false,
                "DownloadRateLimit":512,
                "TrackTimecode":true,
                "FutureOption":"private"
            }
            """.trimIndent(),
        )
        reply("""{"rutor":false,"torznab":true}""")
        reply("")

        val settings = api.settings()
        assertNull(settings.disableUpload)
        assertEquals(true, settings.enableTorznabSearch)
        assertTrue(settings.hasTorznabSources)
        assertEquals(512L, settings.downloadRateLimit)
        assertEquals("get", postedJson("settings").get("action").asString)
        assertEquals("/proxy/version", takeRequest().path)

        api.updateSettings(settings, settings.copy(cacheSize = 32 * 1024 * 1024L))
        val patch = postedJson("settings").getAsJsonObject("sets")
        assertEquals(32 * 1024 * 1024L, patch.get("CacheSize").asLong)
        assertFalse(patch.has("TrackTimecode"))
        assertFalse(patch.has("UploadRateLimit"))
        assertFalse(patch.has("DisableUpload"))
        assertFalse(patch.has("EnableTorznabSearch"))
        assertFalse(patch.has("FutureOption"))
    }

    @Test
    fun localSettingsExcludeCredentialsAndServerMetadataFromPatch() = runBlocking {
        reply(
            """
            {
                "CacheSize":67108864,
                "ConnectionsLimit":25,
                "DisableUpload":true,
                "UploadRateLimit":1024,
                "EnableRutorSearch":true,
                "EnableTorznabSearch":false,
                "TorznabUrls":[{"Host":"https://index.example.org","Key":"secret"}]
            }
            """.trimIndent(),
        )
        reply("""{"memory_mib":64,"offline":true,"read_only":false}""")
        reply("")

        val settings = api.settings()
        assertTrue(settings.offline)
        assertTrue(settings.hasTorznabSources)
        assertEquals(64, settings.memoryMiB)
        postedJson("settings")
        takeRequest()

        api.updateSettings(settings, settings.copy(enableTorznabSearch = true))
        val patch = postedJson("settings").getAsJsonObject("sets")
        assertTrue(patch.get("EnableTorznabSearch").asBoolean)
        assertFalse(patch.has("DisableUpload"))
        assertFalse(patch.has("TorznabUrls"))
        assertFalse(patch.has("memoryMiB"))
        assertFalse(patch.has("hasTorznabSources"))
    }

    @Test
    fun searchEncodesQueryAndPrefersMagnetToTrackerUrl() = runBlocking {
        reply(
            """
            [
                {"Title":"Демо","Link":"https://example.org/page","Magnet":"$magnet","Seed":4},
                {"Name":"Demo","Link":"crab://index/abc","Size":"1.0 GiB","Tracker":"Local"},
                {"Name":"No source"}
            ]
            """.trimIndent(),
        )
        reply("""[{"Title":"Demo","Hash":"$hash","Categories":"Series"}]""")
        reply("""{"busy":true}""")

        val query = "Тест & + #/2026"
        val results = api.search(query, torznab = true)
        val url = requireNotNull(takeRequest().requestUrl)
        assertEquals("/proxy/torznab/search/", url.encodedPath)
        assertEquals(query, url.queryParameter("query"))
        assertEquals(2, results.size)
        assertEquals(4, results.first().seeds)
        assertEquals(magnet, results.first().link)
        assertEquals("crab://index/abc", results.last().link)

        val local = api.search("Demo", torznab = false).single()
        assertEquals("/proxy/search/?query=Demo", takeRequest().path)
        assertEquals(hash, local.link)
        assertEquals("Series", local.category)
        api.updateRutor()
        assertEquals("/proxy/rutor/update", takeRequest().path)
    }

    @Test
    fun serverLoadKeepsCacheReservationsSeparateFromDownloadedData() = runBlocking {
        reply(
            """
            {
                "memory_mib":64,
                "cache_bytes":1048576,
                "reserved_bytes":67108864,
                "active_readers":3,
                "max_readers":16,
                "use_disk":false
            }
            """.trimIndent(),
        )
        val load = requireNotNull(api.serverLoad())
        assertEquals("/proxy/version", takeRequest().path)
        assertEquals(MIB, load.cacheBytes)
        assertEquals(64 * MIB, load.reservedBytes)
        assertEquals(64, load.memoryMiB)
        assertEquals(3, load.readers)
        assertEquals(16, load.maxReaders)
        assertFalse(load.disk)

        reply("""{"cache_bytes":0,"use_disk":true,"memory_mib":0,"max_readers":null}""")
        val old = requireNotNull(api.serverLoad())
        assertTrue(old.disk)
        assertNull(old.memoryMiB)
        assertNull(old.reservedBytes)
        assertNull(old.readers)
        assertNull(old.maxReaders)
        reply("""{"version":"0.3.0"}""")
        assertNull(api.serverLoad())
    }

    @Test
    fun knownCapacityErrorsAreDistinguishedWithoutShowingTheServerResponse() {
        val reasons = mapOf(
            "memory cache budget exhausted" to ServerLimit.Memory,
            "server reader limit reached" to ServerLimit.Readers,
            "all torrent readers are in use" to ServerLimit.TorrentReaders,
            "too many active torrents" to ServerLimit.ActiveTorrents,
            "active metainfo budget exhausted" to ServerLimit.Metadata,
        )
        for ((reason, limit) in reasons) {
            server.enqueue(
                MockResponse().setResponseCode(503).setChunkedBody("""{"error":"$reason"}""", 7),
            )
            val failure = assertThrows(ApiException::class.java) {
                runBlocking { api.preload(hash, 1) }
            }
            assertEquals(limit, failure.limit)
            assertEquals("CrabServer · HTTP 503", failure.message)
        }
    }

    @Test
    fun invalidUnknownOrOversizedResponsesKeepTheGenericError() {
        val known = """{"error":"server reader limit reached"}"""
        val responses = listOf(
            "<html>proxy failure</html>",
            """{"error":"untrusted text"}""",
            """{"error":{}}""",
            """{"error":["server reader limit reached"]}""",
            """{"error":null}""",
            known + " ".repeat(ServerLimit.MAX_BYTES),
        )
        for (body in responses) {
            server.enqueue(MockResponse().setResponseCode(503).setBody(body))
            val failure = assertThrows(ApiException::class.java) {
                runBlocking { api.list() }
            }
            assertEquals(503, failure.code)
            assertNull(failure.limit)
            assertEquals("CrabServer · HTTP 503", failure.message)
        }
        assertNull(ApiException(403, known.encodeToByteArray()).limit)
    }

    @Test
    fun errorsHideResponseTextAndNeverFollowRedirects() {
        server.enqueue(
            MockResponse()
                .setResponseCode(307)
                .setHeader("Location", server.url("/redirect"))
                .setBody("sensitive"),
        )
        reply("""[{"hash":"sensitive","stat":1}]""")
        val redirect = assertThrows(ApiException::class.java) {
            runBlocking { api.add(magnet) }
        }
        assertEquals(307, redirect.code)
        assertFalse(redirect.message.orEmpty().contains("sensitive"))
        assertEquals(1, server.requestCount)

        val invalid = assertThrows(IOException::class.java) {
            runBlocking { api.list() }
        }
        assertFalse(invalid.message.orEmpty().contains("sensitive"))
    }

    @Test
    fun timecodesConvertSecondsToMillisecondsAndResetTheWholeTorrent() = runBlocking {
        reply("""[{"file_index":3,"timecode":12.5},{"file_index":1,"timecode":0}]""")
        assertEquals(mapOf(3 to 12500L), api.positions(hash))
        assertEquals(hash, postedJson("viewed").get("hash").asString)

        reply("""{"ok":true}""")
        api.setPosition(hash, 3, 42.375)
        val save = postedJson("viewed")
        assertEquals(3, save.get("file_index").asInt)
        assertEquals(42.375, save.get("timecode").asDouble, 0.001)

        reply("""{"ok":true}""")
        api.clearPositions(hash)
        val reset = postedJson("viewed")
        assertEquals("rem", reset.get("action").asString)
        assertEquals(-1, reset.get("file_index").asInt)
    }

    private fun reply(body: String) {
        server.enqueue(MockResponse().setBody(body))
    }

    private fun takeRequest() = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))

    private fun postedJson(path: String = "torrents"): JsonObject {
        val request = takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/proxy/$path", request.path)
        return JsonParser.parseString(request.body.readUtf8()).asJsonObject
    }
}
