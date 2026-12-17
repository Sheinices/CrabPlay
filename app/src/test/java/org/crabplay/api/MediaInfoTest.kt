package org.crabplay.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class MediaInfoTest {
    private val server = MockWebServer()
    private val hash = "a".repeat(40)
    private val api = CrabApi(server.url("/proxy").toString(), ServerLogin("viewer", "password"))

    @After
    fun stop() {
        server.shutdown()
    }

    @Test
    fun loadsMediaForTheRequestedFileWithoutExposingTheProbeInput() = runBlocking {
        val json = """
            {
                "format": {
                    "filename": "private",
                    "format_long_name": "Matroska / WebM",
                    "duration": "3653.400000",
                    "bit_rate": "4200000"
                },
                "streams": [
                    {"codec_type":"video","codec_name":"hevc","width":3840,"height":2160},
                    {"codec_type":"audio","codec_name":"aac","channel_layout":"5.1",
                     "sample_rate":"48000","tags":{"language":"rus"},"disposition":{"default":1}},
                    {"codec_type":"subtitle","codec_name":"subrip","tags":{"title":"Commentary"},
                     "disposition":{"forced":1}},
                    {"codec_type":"video","codec_name":"mjpeg","disposition":{"attached_pic":1}},
                    {"codec_type":"attachment"}
                ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(json))
        val media = api.mediaInfo(hash, 7)
        val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals("/proxy/ffp/$hash/7", request.path)
        assertTrue(request.getHeader("Authorization").orEmpty().startsWith("Basic "))
        assertEquals("Matroska / WebM", media.container)
        assertEquals(3653L, media.durationSeconds)
        assertEquals(4_200_000L, media.bitRate)
        assertFalse(media.toString().contains("private"))
        assertEquals(3, media.tracks.size)
        val (video, audio, subtitles) = media.tracks
        assertEquals("3840 × 2160", video.resolution)
        assertEquals("HEVC", video.codec)
        assertEquals(TrackKind.AUDIO, audio.kind)
        assertEquals("RUS", audio.language)
        assertEquals("5.1", audio.layout)
        assertEquals(48000, audio.sampleRate)
        assertTrue(audio.isDefault)
        assertEquals("Commentary", subtitles.title)
        assertTrue(subtitles.isForced)
    }

    @Test
    fun usesStreamDurationWhenContainerDurationIsMissing() = runBlocking {
        val json = """
            {
                "format":{"format_name":"mp3","duration":"N/A","bit_rate":null},
                "streams":[
                    {"codec_type":"audio","duration":230.5,"channels":2,"tags":{"language":"und"}},
                    {"codec_type":"audio","duration":"NaN","sample_rate":"N/A"}
                ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(json))
        val media = api.mediaInfo(hash, 1)
        assertEquals("mp3", media.container)
        assertEquals(230L, media.durationSeconds)
        assertNull(media.bitRate)
        assertNull(media.tracks.first().resolution)
        assertNull(media.tracks.first().language)
        assertEquals(2, media.tracks.first().channels)
        assertNull(media.tracks.last().sampleRate)
    }

    @Test
    fun invalidParametersMakeNoRequests() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.mediaInfo("../settings", 1) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.mediaInfo(hash, 0) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun handlesUnavailableProbeAndEmptyPayload() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("""{"streams":[]}"""))
        val unavailable = assertThrows(ApiException::class.java) {
            runBlocking { api.mediaInfo(hash, 1) }
        }
        assertEquals(404, unavailable.code)
        assertThrows(IOException::class.java) {
            runBlocking { api.mediaInfo(hash, 1) }
        }
    }
}
