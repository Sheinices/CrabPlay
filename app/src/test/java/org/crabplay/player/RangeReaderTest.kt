package org.crabplay.player

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.crabplay.api.CrabApi
import org.crabplay.api.ServerLogin
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class RangeReaderTest {
    private val server = MockWebServer()
    private val login = ServerLogin("viewer", "test-token")
    private lateinit var client: CrabApi
    private lateinit var url: String

    @Before
    fun start() {
        server.start()
        client = CrabApi(server.url("/proxy/").toString(), login)
        url = server.url("/proxy/stream/clip.mp4?index=2&play").toString()
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private fun partial(range: String) = MockResponse()
        .setResponseCode(206)
        .addHeader("Content-Range", "bytes $range")

    private fun request() = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))

    @Test
    fun sequentialReadsReuseOneAuthenticatedResponseAndStopAtEof() {
        server.enqueue(partial("0-6/7").setBody("abcdefg"))
        server.enqueue(MockResponse().setResponseCode(500))
        val data = ByteArray(4)
        RangeReader(client, url, 7).use { reader ->
            assertEquals(4, reader.read(0, 4, data))
            assertArrayEquals("abcd".toByteArray(), data)
            assertEquals(3, reader.read(4, 4, data))
            assertArrayEquals("efg".toByteArray(), data.copyOf(3))
            assertEquals(0, reader.read(7, 4, data))
            assertEquals(0, reader.read(Long.MAX_VALUE, 4, data))
        }

        assertEquals(1, server.requestCount)
        val get = request()
        assertEquals("GET", get.method)
        assertEquals("/proxy/stream/clip.mp4?index=2&play", get.path)
        assertEquals("bytes=0-6", get.getHeader("Range"))
        assertEquals("identity", get.getHeader("Accept-Encoding"))
        assertEquals(login.authorization(), get.getHeader("Authorization"))
    }

    @Test
    fun backwardAndForwardSeeksReopenAtTheExactOffset() {
        server.enqueue(partial("3-7/8").setBody("defgh"))
        server.enqueue(partial("1-7/8").setBody("bcdefgh"))
        server.enqueue(partial("6-7/8").setBody("gh"))
        val data = ByteArray(2)
        val anonymous = CrabApi(client.baseUrl)
        RangeReader(anonymous, url, 8).use { reader ->
            for ((offset, expected) in listOf(3L to "de", 1L to "bc", 6L to "gh")) {
                assertEquals(2, reader.read(offset, 2, data))
                assertArrayEquals(expected.toByteArray(), data)
                val get = request()
                assertEquals("bytes=$offset-7", get.getHeader("Range"))
                assertNull(get.getHeader("Authorization"))
            }
        }
    }

    @Test
    fun fillsReadAcrossTwoBoundedWindows() {
        val window = 2 * 1024 * 1024
        val length = window + 3L
        val bytes = ByteArray(window) { it.toByte() }
        server.enqueue(partial("0-${window - 1}/$length").setBody(Buffer().write(bytes)))
        server.enqueue(partial("$window-${length - 1}/$length").setChunkedBody("abc", 1))

        RangeReader(client, url, length).use { reader ->
            val start = ByteArray(window - 1)
            assertEquals(start.size, reader.read(0, start.size, start))
            assertArrayEquals(bytes.copyOf(start.size), start)
            val boundary = ByteArray(4)
            assertEquals(4, reader.read(window - 1L, 4, boundary))
            assertArrayEquals(byteArrayOf(-1, 97, 98, 99), boundary)
        }

        assertEquals("bytes=0-${window - 1}", request().getHeader("Range"))
        assertEquals("bytes=$window-${length - 1}", request().getHeader("Range"))
    }

    @Test
    fun largeOffsetsDoNotOverflowWhenComputingEnd() {
        val length = Long.MAX_VALUE
        val last = length - 1
        server.enqueue(partial("$last-$last/$length").setBody("z"))
        RangeReader(client, url, length).use { reader ->
            val data = ByteArray(64)
            assertEquals(1, reader.read(last, data.size, data))
            assertEquals('z'.code.toByte(), data[0])
        }
        assertEquals("bytes=$last-$last", request().getHeader("Range"))
    }

    @Test
    fun badOrTruncatedResponsesDoNotPoisonTheNextAttempt() {
        val invalid = listOf(
            MockResponse().setBody("abcd"),
            MockResponse().setResponseCode(206).setBody("abcd"),
            partial("0-3/5").setBody("abcd"),
            partial("1-3/4").setBody("bcd"),
            partial("0-3/4").addHeader("Content-Range", "bytes 0-3/4").setBody("abcd"),
            partial("0-3/4").addHeader("Content-Encoding", "gzip").setBody("abcd"),
            partial("0-3/4").setBody("ab"),
            partial("0-3/4").setChunkedBody("ab", 1),
        )
        invalid.forEach(server::enqueue)
        server.enqueue(partial("0-3/4").setBody("abcd"))
        RangeReader(client, url, 4).use { reader ->
            val data = ByteArray(4)
            repeat(invalid.size) {
                assertThrows(IOException::class.java) { reader.read(0, 4, data) }
            }
            assertEquals(4, reader.read(0, 4, data))
            assertArrayEquals("abcd".toByteArray(), data)
        }
    }

    @Test
    fun rejectsRedirectsAndTargetsOutsideTheAuthorizedStreamPath() {
        val other = server.url("/other").toString()
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", other))
        server.enqueue(partial("0-0/1").setBody("x"))
        for (target in listOf(url, other, "${client.baseUrl}/stream/../private")) {
            RangeReader(client, target, 1).use { reader ->
                assertThrows(IOException::class.java) { reader.read(0, 1, ByteArray(1)) }
            }
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun emptyReadsInvalidArgumentsAndClosedDescriptorNeverOpenTheNetwork() {
        val reader = RangeReader(client, url, 100)
        assertEquals(0, reader.read(0, 0, byteArrayOf()))
        assertThrows(IOException::class.java) { reader.read(-1, 1, ByteArray(1)) }
        assertThrows(IOException::class.java) { reader.read(0, -1, ByteArray(1)) }
        assertThrows(IOException::class.java) { reader.read(0, 2, ByteArray(1)) }
        reader.close()
        reader.close()
        assertThrows(IOException::class.java) { reader.read(0, 1, ByteArray(1)) }
        assertEquals(0, server.requestCount)
    }
}
