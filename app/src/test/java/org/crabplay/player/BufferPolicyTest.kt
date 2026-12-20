package org.crabplay.player

import org.crabplay.diagnostics.SeekTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferPolicyTest {
    private val mib = 1024L * 1024

    @Test
    fun videoBudgetRespectsTheHeapAndAvailableRam() {
        assertEquals(32 * mib, playbackBudget(256 * mib, 1024 * mib, false).toLong())
        assertEquals(16 * mib, playbackBudget(256 * mib, 1024 * mib, true).toLong())
        assertEquals(8 * mib, playbackBudget(128 * mib, 64 * mib, false).toLong())
        assertEquals(12 * mib, playbackBudget(48 * mib, 512 * mib, false).toLong())
        val plan = BufferPolicy((32 * mib).toInt()).plan(80.0)
        assertTrue(plan.highMs in 3300L..3400L)
        assertTrue(plan.refillMs <= plan.highMs / 2)
    }

    @Test
    fun weakDeliveryNeedsMultipleSamplesAndRecoversAfterSustainedHeadroom() {
        val policy = BufferPolicy((32 * mib).toInt())
        val normal = policy.plan(5.0)
        fun sample(t: Long, end: Long, loading: Boolean = true) =
            policy.sample(t, end, 2500, loading, 1f, 5.0)

        sample(1000, 5000)
        assertEquals(normal, sample(2000, 5200))
        val slow = sample(3000, 5800)
        assertTrue(slow.refillMs > normal.refillMs)
        assertTrue(slow.highMs > normal.highMs)
        assertEquals(slow, sample(4000, 5800, false))
        policy.seek()
        assertEquals(slow, sample(5000, 190000))
        assertEquals(slow, sample(6000, 193000))
        assertEquals(slow, sample(7000, 196000))
        assertEquals(normal, sample(8000, 199000))
    }

    @Test
    fun idleAndLongGapsSeparateSlowSamples() {
        val policy = BufferPolicy((32 * mib).toInt())
        val normal = policy.plan(5.0)
        fun sample(time: Long, loading: Boolean = true) =
            policy.sample(time, 5000, 1000, loading, 1f, 5.0)

        sample(1000)
        sample(2000)
        sample(3000, false)
        sample(4000)
        assertEquals(normal, sample(5000))
        sample(12000)
        assertEquals(normal, sample(13000))
        assertTrue(sample(14000).refillMs > normal.refillMs)
    }

    @Test
    fun repeatedSeeksMeasureTheLastRequestAndIgnoreLaterBuffering() {
        val timer = SeekTimer()
        timer.ready(200)
        assertNull(timer.lastMs)
        timer.seek(300)
        timer.seek(500)
        timer.ready(2162)
        timer.ready(6000)
        assertEquals(1662L, timer.lastMs)
        timer.seek(7000)
        timer.ready(7000)
        assertEquals(0L, timer.lastMs)
        timer.reset()
        assertNull(timer.lastMs)
    }
}
