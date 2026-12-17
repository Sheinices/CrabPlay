package org.crabplay.api

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ExternalApiTest {
    private val server = MockWebServer()
    private val baseUrl = server.url("/proxy").toString()
    private val api = CrabApi(baseUrl, ServerLogin("viewer", "пароль"))
    private val authorization = "Basic " + "viewer:пароль".encodeUtf8().base64()
    private val hash = "0123456789abcdef0123456789abcdef01234567"
    private val link = "magnet:?xt=urn:btih:$hash&dn=Film"
    private val data = """{"prisma":true,"movie":{"id":12,"title":"Фильм & сериал"}}"""
    private val status = """{"hash":"$hash","stat":1}"""

    @After
    fun stop() {
        server.shutdown()
    }

    @Test
    fun temporaryMagnetCarriesOpaqueDataAsAString() = runBlocking {
        server.enqueue(MockResponse().setBody(status))
        api.add(link, "Фильм", "movie", "https://example.org/a.jpg", save = false, data = data)

        val request = takeAuthorized("/proxy/torrents")
        val payload = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertEquals("add", payload.get("action").asString)
        assertEquals(link, payload.get("link").asString)
        assertEquals("movie", payload.get("category").asString)
        assertFalse(payload.get("save_to_db").asBoolean)
        assertEquals(data, payload.get("data").asString)
    }

    @Test
    fun uploadSendsTemporaryFlagAndMetadataAsSeparateFormFields() = runBlocking {
        server.enqueue(MockResponse().setBody(status))
        "torrent".byteInputStream().use { input ->
            api.upload(input, save = false, data = data)
        }

        val form = takeAuthorized("/proxy/torrent/upload").body.readUtf8()
        assertEquals("false", part(form, "save"))
        assertEquals(data, part(form, "data"))
        assertEquals("torrent", part(form, "file"))
    }

    @Test
    fun regularImportsStillSaveAndDoNotResetExistingMetadata() = runBlocking {
        server.enqueue(MockResponse().setBody(status))
        server.enqueue(MockResponse().setBody(status))
        api.add(link)
        "torrent".byteInputStream().use { api.upload(it) }

        val request = takeAuthorized("/proxy/torrents")
        val payload = JsonParser.parseString(request.body.readUtf8()).asJsonObject
        assertTrue(payload.get("save_to_db").asBoolean)
        assertFalse(payload.has("data"))
        val form = takeAuthorized("/proxy/torrent/upload").body.readUtf8()
        assertEquals("true", part(form, "save"))
        assertNull(part(form, "data"))
    }

    @Test
    fun preloadUsesServerFileIdAndAnAuthenticatedGetWithoutPlayOrSave() = runBlocking {
        val preloading = """{"hash":"$hash","stat":2,"preload_size":100,"preloaded_bytes":37}"""
        server.enqueue(MockResponse().setBody(preloading))
        val result = api.preload(hash, 8)

        assertEquals(2, result.stat)
        assertEquals(100L, result.preloadSize)
        assertEquals(37L, result.preloadedBytes)
        val request = takeAuthorized("/proxy/stream?link=$hash&index=8&preload")
        assertEquals("GET", request.method)
    }

    @Test
    fun preloadRejectsInvalidFileIdsAndInjectedParameters() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.preload(hash, 0) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.preload("$hash&play", 1) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun echoIsPublicWhileReadAndPlaybackRequestsUseUtf8Credentials() = runBlocking {
        server.enqueue(MockResponse().setBody("CrabServer 0.2.0"))
        server.enqueue(MockResponse().setBody(status))
        server.enqueue(MockResponse().setBody("[]"))

        api.echo()
        api.get(hash)
        api.positions(hash)

        val echo = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/proxy/echo", echo.path)
        assertNull(echo.getHeader("Authorization"))
        takeAuthorized("/proxy/torrents")
        val request = takeAuthorized("/proxy/viewed")
        assertEquals("POST", request.method)
    }

    @Test
    fun preloadDoesNotFollowRedirectsOrForwardCredentials() {
        MockWebServer().use { other ->
            other.enqueue(MockResponse().setBody(status))
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", other.url("/stream")),
            )
            val error = assertThrows(ApiException::class.java) {
                runBlocking { api.preload(hash, 1) }
            }
            assertEquals(302, error.code)
            assertEquals(0, other.requestCount)
        }
    }

    @Test
    fun mediaHeadersAreRestrictedToTheConfiguredStreamPath() {
        val url = api.streamUrl(hash, TorrentFile(1, "Фильм #1.mkv", 10))
        assertTrue(api.authenticated)
        assertEquals(mapOf("Authorization" to authorization), api.mediaHeaders(url))
        assertTrue(CrabApi(baseUrl).mediaHeaders(url).isEmpty())
        assertFalse(url.contains("viewer"))
        assertFalse(url.contains(authorization))
        listOf(
            "https://example.org/proxy/stream/film",
            server.url("/another/stream/film").toString(),
            "$baseUrl/settings",
            "$baseUrl/stream/../settings",
        ).forEach { target ->
            assertThrows(IllegalArgumentException::class.java) { api.mediaHeaders(target) }
        }
    }

    private fun takeAuthorized(path: String): RecordedRequest {
        val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals(path, request.path)
        assertEquals(authorization, request.getHeader("Authorization"))
        return request
    }

    private fun part(form: String, key: String): String? {
        val field = "name=\"$key\""
        if (!form.contains(field)) return null
        return form.substringAfter(field).substringAfter("\r\n\r\n").substringBefore("\r\n--")
    }
}
