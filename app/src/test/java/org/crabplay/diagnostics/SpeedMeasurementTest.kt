package org.crabplay.diagnostics

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.crabplay.api.CrabApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class SpeedMeasurementTest {
    private val server = MockWebServer()
    private lateinit var test: SpeedTest

    @Before
    fun start() {
        server.start()
        test = SpeedTest(CrabApi(server.url("/server/").toString()))
        test.select(4)
    }

    @After
    fun stop() {
        server.shutdown()
    }

    private fun enqueueDownload(throttled: Boolean = false) {
        repeat(3) {
            server.enqueue(MockResponse().setBody("CrabServer 0.2.0"))
        }
        val payload = Buffer().write(ByteArray((4 * MIB).toInt()))
        val response = MockResponse().setBody(payload)
        if (throttled) response.throttleBody(16_384, 100, TimeUnit.MILLISECONDS)
        server.enqueue(response)
    }

    @Test
    fun checksLatencyThenMeasuresReceivedBytes() = runBlocking {
        enqueueDownload()
        test.run()

        val result = test.state.value
        assertEquals(Stage.Complete, result.stage)
        assertEquals(4 * MIB, result.received)
        assertEquals(1f, result.progress, 0f)
        assertTrue(result.latencyNs > 0)
        assertTrue(result.mbps > 0)
        repeat(3) {
            assertEquals("/server/echo", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        }
        assertEquals("/server/download/4", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun stopCancelsInFlightDownload() = runBlocking {
        enqueueDownload(throttled = true)
        val job = launch { test.run() }
        withTimeout(5_000) {
            test.state.first { it.stage == Stage.Download && it.received > 0 }
        }
        job.cancelAndJoin()
        assertEquals(Stage.Cancelled, test.state.value.stage)
        assertTrue(test.state.value.progress < 1f)
    }

    @Test
    fun doesNotDownloadAfterAuthorizationFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        test.run()

        assertEquals(Stage.Denied, test.state.value.stage)
        assertEquals(1, server.requestCount)
        assertEquals(0L, test.state.value.received)
    }
}
