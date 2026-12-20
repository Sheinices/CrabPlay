package org.crabplay.player

private const val MIB = 1024L * 1024

internal fun playbackBudget(heap: Long, available: Long, lowMemory: Boolean): Int {
    val limit = if (lowMemory) 16 * MIB else 32 * MIB
    val free = if (available > 0) available / 8 else limit
    return minOf(heap / 4, limit, free).coerceAtLeast(4 * MIB).toInt()
}

internal data class BufferPlan(
    val lowMs: Long,
    val highMs: Long,
    val startMs: Long,
    val refillMs: Long,
)

// Sample the growth of the player's buffered media timeline. This measures
// useful data reaching the decoder and works even when server polling is off.
internal class BufferPolicy(private val budget: Int) {
    private var previousEnd = -1L
    private var previousTime = 0L
    private var slowSamples = 0
    private var fastSamples = 0
    private var constrained = false

    fun seek() {
        previousEnd = -1L
        slowSamples = 0
        fastSamples = 0
    }

    fun sample(
        timeMs: Long,
        endMs: Long,
        reserveMs: Long,
        loading: Boolean,
        speed: Float,
        bitrate: Double,
    ): BufferPlan {
        val elapsed = timeMs - previousTime
        val received = endMs - previousEnd
        val valid = previousEnd >= 0 && loading && elapsed in 500..5000 && received >= 0
        val demand = elapsed * speed
        if (valid && reserveMs < 8_000 * speed && received < demand * 1.1) {
            slowSamples++
            fastSamples = 0
            if (slowSamples >= 2) constrained = true
        } else if (valid && (received >= demand * 1.5 || reserveMs >= 12_000 * speed)) {
            fastSamples++
            slowSamples = 0
            if (fastSamples >= 3) constrained = false
        } else {
            slowSamples = 0
            fastSamples = 0
        }
        // A full cache normally goes idle. Skip it and the first sample after it.
        previousEnd = if (loading) endMs else -1L
        previousTime = timeMs
        return plan(bitrate)
    }

    fun plan(bitrate: Double): BufferPlan {
        // Decimal Mbit/s. Let the byte limit win on high-bitrate remuxes.
        val memoryMs = if (bitrate > 0) (budget / (bitrate * 125)).toLong() else 60_000L
        val high = minOf(if (constrained) 55_000L else 30_000L, memoryMs.coerceAtLeast(1000L))
        return BufferPlan(
            lowMs = minOf(if (constrained) 24_000L else 12_000L, high * 4 / 5),
            highMs = high,
            startMs = minOf(if (constrained) 1000L else 600L, high / 3),
            refillMs = minOf(if (constrained) 4000L else 2000L, high / 2),
        )
    }
}
