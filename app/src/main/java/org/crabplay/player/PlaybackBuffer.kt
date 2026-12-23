package org.crabplay.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.trackselection.ExoTrackSelection

@OptIn(UnstableApi::class)
internal class PlaybackBuffer(context: Context) : DefaultLoadControl() {
    private val manager = context.getSystemService(ActivityManager::class.java)
    private val memory = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
    private val budget = playbackBudget(
        Runtime.getRuntime().maxMemory(),
        memory.availMem,
        memory.lowMemory || manager?.isLowRamDevice == true,
    )
    private val policy = BufferPolicy(budget)

    @Volatile
    private var plan = policy.plan(0.0)
    private var loading = false

    fun seek() = policy.seek()

    fun sample(endMs: Long, bufferedMs: Long, isLoading: Boolean, speed: Float, bitrate: Double) {
        plan = policy.sample(
            android.os.SystemClock.elapsedRealtime(),
            endMs,
            bufferedMs,
            isLoading,
            speed,
            bitrate,
        )
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun calculateTargetBufferBytes(selections: Array<out ExoTrackSelection?>) = budget

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val target = plan
        val allocated = getAllocator(parameters.playerId).totalBytesAllocated
        val buffered = parameters.bufferedDurationUs
        loading = when {
            allocated >= budget || buffered >= target.highMs * 1000 -> false
            !loading && allocated > budget * 0.9 && buffered > target.refillMs * 1000 -> false
            else -> loading || buffered < target.lowMs * 1000 * maxOf(1f, parameters.playbackSpeed)
        }
        return loading
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val target = plan
        val threshold = if (parameters.rebuffering) target.refillMs else target.startMs
        val required = minOf(threshold * parameters.playbackSpeed, target.highMs * 0.8f)
        return parameters.bufferedDurationUs >= required * 1000 ||
            getAllocator(parameters.playerId).totalBytesAllocated >= budget
    }
}
