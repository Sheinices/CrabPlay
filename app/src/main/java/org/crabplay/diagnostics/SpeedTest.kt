package org.crabplay.diagnostics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.crabplay.api.ApiException
import org.crabplay.api.CrabApi
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

internal enum class Stage { Idle, Ping, Download, Complete, Cancelled, Failed, Denied }

internal data class SpeedResult(
    val stage: Stage = Stage.Idle,
    val sizeMiB: Int = 16,
    val latencyNs: Long = 0L,
    val elapsedNs: Long = 0L,
    val received: Long = 0L,
) {
    val running: Boolean
        get() = stage == Stage.Ping || stage == Stage.Download

    val mbps: Double
        get() = megabitsPerSecond(received, elapsedNs)

    val progress: Float
        get() = (received.toFloat() / (sizeMiB * MIB)).coerceIn(0f, 1f)
}

internal class SpeedTest(private val api: CrabApi) {
    private val result = MutableStateFlow(SpeedResult())
    val state = result.asStateFlow()

    fun select(sizeMiB: Int) {
        if (!result.value.running) result.value = SpeedResult(sizeMiB = sizeMiB)
    }

    suspend fun run() {
        if (result.value.running) return
        val size = result.value.sizeMiB
        result.value = SpeedResult(Stage.Ping, size)
        try {
            withContext(Dispatchers.Default) {
                val pings = LongArray(3)
                for (i in pings.indices) {
                    val before = System.nanoTime()
                    api.echo()
                    pings[i] = System.nanoTime() - before
                }
                download(size, pings.sorted()[1])
            }
        } catch (cancelled: CancellationException) {
            result.value = result.value.copy(stage = Stage.Cancelled)
            throw cancelled
        } catch (error: IOException) {
            val denied = error is ApiException && (error.code == 401 || error.code == 403)
            result.value = result.value.copy(stage = if (denied) Stage.Denied else Stage.Failed)
        }
    }

    private suspend fun download(size: Int, latencyNs: Long) = coroutineScope {
        val received = AtomicLong()
        val initial = SpeedResult(Stage.Download, size, latencyNs)
        result.value = initial
        val start = System.nanoTime()
        // The socket may report many chunks per frame, or stall with no callbacks.
        val updates = launch {
            while (isActive) {
                delay(200)
                result.value = initial.copy(
                    elapsedNs = System.nanoTime() - start,
                    received = received.get(),
                )
            }
        }
        try {
            val bytes = api.measureDownload(size, received::set)
            val elapsed = System.nanoTime() - start
            updates.cancelAndJoin()
            result.value = initial.copy(
                stage = if (bytes == size * MIB && elapsed > 0) Stage.Complete else Stage.Failed,
                elapsedNs = elapsed,
                received = bytes,
            )
        } finally {
            updates.cancel()
        }
    }
}
