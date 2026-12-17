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

        api.updateSettings(settings.copy(cacheSize = 32 * 1024 * 1024L))
        val patch = postedJson("settings").getAsJsonObject("sets")
        assertEquals(32 * 1024 * 1024L, patch.get("CacheSize").asLong)
        assertTrue(patch.get("TrackTimecode").asBoolean)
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

        api.updateSettings(settings.copy(enableTorznabSearch = true))
        val patch = postedJson("settings").getAsJsonObject("sets")
        assertTrue(patch.get("EnableTorznabSearch").asBoolean)
        assertTrue(patch.get("DisableUpload").asBoolean)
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
