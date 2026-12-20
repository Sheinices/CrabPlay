package org.crabplay.diagnostics

import android.content.Context
import android.graphics.Color
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.widget.ImageButton
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.crabplay.R
import org.crabplay.api.CrabApi
import org.crabplay.api.PlaybackCache
import org.crabplay.api.isInfoHash
import org.crabplay.player.PlaybackBuffer
import org.crabplay.ui.FocusAccent
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

@OptIn(UnstableApi::class)
internal class PlaybackMeter(
    private val overlay: TextView,
    private val toggle: ImageButton,
    private val fileKey: String,
    private val name: String,
    private val source: CrabApi,
    private val length: Long,
    private val strip: CacheStrip?,
) : TransferListener {
    private val history = DiagnosticHistory(overlay.context)
    private val bytes = AtomicLong()
    private var sampler: Job? = null
    private var startedAt = 0L
    private lateinit var baseline: Counters
    private var peakPssKiB = 0L
    private val seekTimer = SeekTimer()
    private var scope: CoroutineScope? = null
    private var polling: Job? = null
    private var controlsVisible = false
    private var cache: PlaybackCache? = null
    private var version: String? = null
    private val endpoint = source.baseUrl.toHttpUrl()

    init {
        toggle.setOnClickListener { toggleOverlay() }
        refreshOverlay()
    }

    fun toggleOverlay() {
        history.showOverlay = !history.showOverlay
        refreshOverlay()
    }

    private fun refreshOverlay() {
        val enabled = history.showOverlay
        overlay.isVisible = enabled
        val label = if (enabled) R.string.diagnostics_hide else R.string.diagnostics_show
        toggle.contentDescription = toggle.context.getString(label)
        val accentId = toggle.context
            .getSharedPreferences("preferences", Context.MODE_PRIVATE)
            .getString("focusColor", FocusAccent.White.id)
            .orEmpty()
        val active = FocusAccent.fromId(accentId).palette(dark = true).primary.toArgb()
        toggle.setColorFilter(if (enabled) active else Color.argb(170, 255, 255, 255))
        updatePolling()
    }

    fun controls(visible: Boolean) {
        controlsVisible = visible
        updatePolling()
    }

    private fun updatePolling() {
        val active = scope
        if (active == null || (!overlay.isVisible && !controlsVisible)) {
            polling?.cancel()
            polling = null
            cache = null
            strip?.show(null)
            return
        }
        val hash = fileKey.substringBefore(':')
        val id = fileKey.substringAfter(':').toIntOrNull() ?: return
        if (polling != null || !isInfoHash(hash) || id < 1) return
        polling = active.launch {
            var failures = 0
            while (isActive && failures < 3) {
                val sample = try {
                    withTimeoutOrNull(3500) { source.playbackCache(hash, id) }
                } catch (_: IOException) {
                    null
                }
                cache = sample
                strip?.show(sample?.takeIf { it.fileLength == length })
                failures = if (sample == null) failures + 1 else 0
                if (sample != null && version == null) {
                    version = sample.server ?: try {
                        withTimeoutOrNull(2500) { source.echo() }
                    } catch (_: IOException) {
                        null
                    } ?: "CrabServer"
                }
                delay(2000)
            }
        }
    }

    fun seek(ready: Boolean) {
        val now = SystemClock.elapsedRealtime()
        seekTimer.seek(now)
        if (ready) seekTimer.ready(now)
    }

    fun ready() {
        seekTimer.ready(SystemClock.elapsedRealtime())
    }

    private fun details(player: ExoPlayer, bitrate: Double): String {
        val context = overlay.context
        val rows = mutableListOf<String>()
        val sample = cache
        version?.let {
            val local = endpoint.host in setOf("127.0.0.1", "::1", "localhost")
            val place = context.getString(if (local) R.string.meter_local else R.string.meter_remote)
            rows.add("$it  ·  $place  ·  ${endpoint.port}")
        }
        val quality = player.videoFormat?.takeIf { it.width > 0 && it.height > 0 }?.let {
            "${it.width}×${it.height}"
        }
        val rate = bitrate.takeIf { it > 0 }?.let { context.getString(R.string.meter_rate, it) }
        val title = listOfNotNull(quality, rate)
        if (title.isNotEmpty()) rows.add(title.joinToString("  ·  "))
        if (sample != null) {
            val transfer = buildList {
                sample.speed?.let { add(context.getString(R.string.meter_torrent, it / 125_000.0)) }
                sample.peers?.let { peers ->
                    val known = sample.totalPeers?.takeIf { it > 0 }
                    val count = if (known == null) peers.toString() else "$peers/$known"
                    add(context.getString(R.string.meter_peers, count))
                }
                sample.seeders?.let { add(context.getString(R.string.meter_seeds, it)) }
            }
            if (transfer.isNotEmpty()) rows.add(transfer.joinToString("  ·  "))
            val cacheSize = context.getString(
                R.string.meter_cache,
                sample.filled.toDouble() / MIB,
                sample.capacity.toDouble() / MIB,
            )
            val ahead = sample.ahead?.let { context.getString(R.string.meter_ahead, it.toDouble() / MIB) }
            rows.add(listOfNotNull(cacheSize, ahead).joinToString("  ·  "))
        }
        val buffer = context.getString(R.string.meter_buffer, player.totalBufferedDuration / 1000.0)
        val seek = seekTimer.lastMs?.let { context.getString(R.string.meter_seek, it / 1000.0) }
        rows.add(listOfNotNull(buffer, seek).joinToString("  ·  "))
        if (sample?.speed == 0L && player.totalBufferedDuration >= 5000) {
            rows.add(context.getString(R.string.meter_reserve))
        } else if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady &&
            sample?.ahead == 0L && sample.peers == 0
        ) {
            rows.add(context.getString(R.string.meter_waiting))
        }
        return rows.joinToString("\n")
    }

    private fun counters() = Counters(
        timeNs = SystemClock.elapsedRealtimeNanos(),
        cpuMs = Process.getElapsedCpuTime(),
        bytes = bytes.get(),
    )

    fun start(scope: CoroutineScope, player: ExoPlayer, buffer: PlaybackBuffer) {
        this.scope = scope
        seekTimer.reset()
        updatePolling()
        bytes.set(0)
        startedAt = System.currentTimeMillis()
        baseline = counters()
        peakPssKiB = 0
        overlay.setText(R.string.diagnostics_collecting)
        sampler = scope.launch {
            var last = baseline
            while (isActive) {
                // PSS covers native allocations (including the embedded engine) and the JVM.
                val pssKiB = withContext(Dispatchers.Default) { Debug.getPss() }
                peakPssKiB = maxOf(peakPssKiB, pssKiB)
                delay(1_500)
                val current = counters()
                val interval = current.since(last)
                last = current
                val duration = player.duration
                val bitrate = if (duration > 0) length / (duration * 125.0) else 0.0
                buffer.sample(
                    player.bufferedPosition,
                    player.totalBufferedDuration,
                    player.isLoading && player.playWhenReady,
                    player.playbackParameters.speed,
                    bitrate,
                )
                if (overlay.isVisible) {
                    val context = overlay.context
                    val memory = if (pssKiB > 0) {
                        context.getString(R.string.diagnostics_memory, pssKiB / 1024.0)
                    } else {
                        "—"
                    }
                    val load = context.getString(
                        R.string.diagnostics_overlay,
                        interval.cpuPercent, memory, interval.mbps, current.bytes.toDouble() / MIB,
                    )
                    overlay.text = listOf(details(player, bitrate), load).joinToString("\n")
                }
            }
        }
    }

    fun stop(reachedReady: Boolean) {
        scope = null
        updatePolling()
        sampler?.cancel()
        sampler = null
        if (!reachedReady) return
        val load = counters().since(baseline)
        history.record(Session(fileKey, name, startedAt, load, peakPssKiB))
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, count: Int) {
        if (isNetwork) bytes.addAndGet(count.toLong())
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
}
