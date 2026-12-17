package org.crabplay.diagnostics

internal const val MIB = 1024L * 1024

// Decimal megabits / second, even when the requested size was expressed in MiB.
internal fun megabitsPerSecond(bytes: Long, elapsedNs: Long): Double {
    if (elapsedNs <= 0L || bytes <= 0L) return 0.0
    return bytes * 8_000.0 / elapsedNs
}

internal data class Counters(val timeNs: Long, val cpuMs: Long, val bytes: Long) {
    fun since(start: Counters) = Load(
        durationNs = (timeNs - start.timeNs).coerceAtLeast(0L),
        cpuMs = (cpuMs - start.cpuMs).coerceAtLeast(0L),
        bytes = (bytes - start.bytes).coerceAtLeast(0L),
    )
}

internal data class Load(val durationNs: Long, val cpuMs: Long, val bytes: Long) {
    // All process threads contribute CPU time. One fully used core reads as 100%.
    val cpuPercent: Double
        get() = if (durationNs > 0) cpuMs * 100_000_000.0 / durationNs else 0.0

    val mbps: Double
        get() = megabitsPerSecond(bytes, durationNs)
}

internal data class Session(
    val key: String,
    val name: String,
    val startedAt: Long,
    val load: Load,
    val peakPssKiB: Long,
)
