package org.crabplay.player

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.crabplay.api.CrabApi
import org.crabplay.api.TorrentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PreparationTest {
    private val hash = "4021b4eca9fefa6b733ab3a0be3c16c6c8a57428"
    private val video = TorrentFile(5, "Series/01.MKV", 500L)
    private val audio = TorrentFile(2, "Music.flac", 100L)
    private val extras = listOf(TorrentFile(1, "Readme.txt", 1L), TorrentFile(3, "empty.mp4", 0L))

    @Test
    fun onlyARealUnambiguousMagnetParameterCanSelectAnExistingTorrent() {
        val other = "abcde".repeat(8)
        val name = "dn=title%26xt%3Durn%3Abtih%3A$other"
        val encoded = "xt=urn%3Abtih%3A$hash"
        assertEquals(hash, magnetHash("magnet:?$name&$encoded"))
        assertEquals(null, magnetHash("magnet:?$name"))
        assertEquals(null, magnetHash("magnet:?$encoded&xt=urn:btih:$other"))
        assertEquals(null, magnetHash("https://example.org/file.torrent?$encoded"))
    }

    @Test
    fun videoTakesPrecedenceWithoutChangingServerIndex() {
        val files = extras + audio + video
        assertEquals(listOf(video), playableFiles(files, null))
        assertEquals(listOf(audio), playableFiles(files, 2))
        assertEquals(listOf(video), playableFiles(files, 6))
        assertEquals(listOf(audio), playableFiles(extras + audio, null))
        assertTrue(playableFiles(extras, null).isEmpty())
    }

    @Test
    fun multipleEpisodesRequireAChoiceUnlessTheCallerSpecifiesAnIndex() {
        val second = TorrentFile(7, "Series/02.mkv", 600L)
        val files = extras + video + second
        assertEquals(listOf(video, second), playableFiles(files, null))
        assertEquals(listOf(second), playableFiles(files, 7))
    }

    @Test
    fun preloadOnceThenPollUntilReady() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(status(2, 20, 100))
            server.enqueue(status(3, 100, 100))
            val api = CrabApi(server.url("/proxy").toString())
            val readings = mutableListOf<Long>()
            api.prepareStream(hash, 5) { readings.add(it.preloadedBytes) }

            assertEquals(listOf(20L, 100L), readings)
            assertEquals("/proxy/stream?link=$hash&index=5&preload", server.takeRequest().path)
            val poll = server.takeRequest()
            assertEquals("/proxy/torrents", poll.path)
            assertTrue(poll.body.readUtf8().contains("\"get\""))
        }
    }

    @Test
    fun externalPlayerRequestsShortPreloadAndWaitsForServerConfirmation() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(status(2, 0, 8))
            server.enqueue(status(3, 8, 8))
            val api = CrabApi(server.url("/proxy").toString())
            val readings = mutableListOf<Long>()
            api.prepareStream(hash, 5, external = true) { readings.add(it.preloadedBytes) }

            assertEquals(listOf(0L, 8L), readings)
            assertEquals("/proxy/stream?link=$hash&index=5&preload=external", server.takeRequest().path)
            assertEquals("/proxy/torrents", server.takeRequest().path)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun smartStartHandsOffPartialDataWithoutWaitingForAnotherPoll() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(status(2, 0, 8_388_608))
            server.enqueue(status(3, 0, 0))
            val api = CrabApi(server.url("/").toString())
            val readings = mutableListOf<Int>()
            api.prepareStream(hash, 5, external = true) { readings.add(it.stat) }
            assertEquals(listOf(2, 3), readings)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun disabledPreloadIsReadyButClosedTorrentCannotPlay() {
        MockWebServer().use { server ->
            val api = CrabApi(server.url("/").toString())
            server.enqueue(status(3, 0, 0))
            runBlocking { api.prepareStream(hash, 5) {} }
            server.enqueue(status(4, 0, 0))
            assertThrows(IOException::class.java) {
                runBlocking { api.prepareStream(hash, 5) {} }
            }
        }
    }

    private fun status(stat: Int, bytes: Int, size: Int) = MockResponse().setBody(
        """{"hash":"$hash","stat":$stat,"preloaded_bytes":$bytes,"preload_size":$size}"""
    )
}
