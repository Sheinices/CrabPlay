package org.crabplay.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementsTest {
    @Test
    fun binaryMebibytesBecomeDecimalMegabits() {
        assertEquals(8.388608, megabitsPerSecond(MIB, 1_000_000_000), 0.000001)
        assertEquals(32.0, megabitsPerSecond(2_000_000, 500_000_000), 0.000001)
        assertEquals(0.0, megabitsPerSecond(42, 0), 0.0)
    }

    @Test
    fun processCpuCanExceedOneCoreAndAveragesUseTheWholeSession() {
        val start = Counters(timeNs = 100_000_000, cpuMs = 100, bytes = 600)
        val middle = Counters(timeNs = 1_100_000_000, cpuMs = 1_600, bytes = 1_000_600)
        val end = Counters(timeNs = 4_100_000_000, cpuMs = 2_100, bytes = 1_000_600)

        assertEquals(150.0, middle.since(start).cpuPercent, 0.0)
        assertEquals(0.0, end.since(middle).mbps, 0.0)
        assertEquals(50.0, end.since(start).cpuPercent, 0.0)
        assertEquals(2.0, end.since(start).mbps, 0.0)
        assertEquals(0.0, end.since(end).cpuPercent, 0.0)
    }

    @Test
    fun historyPreservesFileIdentityAndOnlyKeepsRecentSessions() {
        val records = (12 downTo 1).map { number ->
            Session(
                key = "test:$number",
                name = "Серия «$number».mkv",
                startedAt = 1_000_000L + number,
                load = Load(8_000_000_000L, 3_900L, 9_000_000_000L),
                peakPssKiB = 100_001L,
            )
        }

        val encoded = DiagnosticHistory.encode(records)
        assertEquals(records.take(10), DiagnosticHistory.decode(encoded))
        assertTrue(DiagnosticHistory.decode("invalid").isEmpty())
        assertTrue(DiagnosticHistory.decode(null).isEmpty())
    }
}
