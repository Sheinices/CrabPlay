package org.crabplay.diagnostics

import android.content.Context
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import org.crabplay.player.PlayerMediaInfo
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

internal data class PlaybackTelemetry(
    val serverLine: String? = null,
    val videoLine: String? = null,
    val audioLine: String? = null,
    val torrentLine: String? = null,
    val bufferLine: String? = null,
    val systemLine: String? = null,
    val statusHint: String? = null,
) {
    val hasAny: Boolean
        get() = serverLine != null || videoLine != null || audioLine != null ||
            torrentLine != null || bufferLine != null || systemLine != null || statusHint != null
}

@OptIn(UnstableApi::class)
internal class PlaybackMeter(
    private val context: Context,
    private val fileKey: String,
    private val name: String,
    private val source: CrabApi,
    private val length: Long,
) : TransferListener {
    private val history = DiagnosticHistory(context)
    private val bytes = AtomicLong()
    private var sampler: Job? = null
    private var startedAt = 0L
    private lateinit var baseline: Counters
    private var peakPssKiB = 0L
    private val seekTimer = SeekTimer()
    private var scope: CoroutineScope? = null
    private var polling: Job? = null
    private var controlsVisible = false
    private var version: String? = null
    private val endpoint = source.baseUrl.toHttpUrl()
    private var activePlayer: ExoPlayer? = null
    private var lastSystemLine: String? = null

    var overlayVisible by mutableStateOf(history.showOverlay)
        private set

    var telemetry by mutableStateOf(PlaybackTelemetry())
        private set

    var playbackCache by mutableStateOf<PlaybackCache?>(null)
        private set

    fun toggleOverlay() {
        history.showOverlay = !history.showOverlay
        overlayVisible = history.showOverlay
        updatePolling()
        activePlayer?.let(::refreshTelemetry)
    }

    fun controls(visible: Boolean) {
        controlsVisible = visible
        updatePolling()
        if (visible) {
            activePlayer?.let(::refreshTelemetry)
        }
    }

    fun refreshNow(player: ExoPlayer) {
        activePlayer = player
        if (controlsVisible || overlayVisible) {
            refreshTelemetry(player)
        }
    }

    private fun updatePolling() {
        val active = scope
        if (active == null || (!overlayVisible && !controlsVisible)) {
            polling?.cancel()
            polling = null
            playbackCache = null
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
                playbackCache = sample?.takeIf { length <= 0L || it.fileLength == length }
                failures = if (sample == null) failures + 1 else 0
                if (sample != null && version == null) {
                    version = sample.server ?: try {
                        withTimeoutOrNull(2500) { source.echo() }
                    } catch (_: IOException) {
                        null
                    } ?: "CrabServer"
                }
                activePlayer?.let(::refreshTelemetry)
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

    private fun refreshTelemetry(player: ExoPlayer) {
        val duration = player.duration
        val bitrate = if (duration > 0 && length > 0) length / (duration * 125.0) else 0.0
        val sample = playbackCache

        val serverLine = version?.let {
            val local = endpoint.host in setOf("127.0.0.1", "::1", "localhost")
            val place = context.getString(if (local) R.string.meter_local else R.string.meter_remote)
            "$it · $place · ${endpoint.port}"
        }

        val vf = player.videoFormat
        val resolution = vf?.takeIf { it.width > 0 && it.height > 0 }?.let {
            val fps = if (it.frameRate > 0f) " %.2f fps".format(it.frameRate) else ""
            "${it.width}×${it.height}$fps"
        }
        val vCodec = vf?.let { PlayerMediaInfo.videoCodecLabel(it) }
        val hdr = vf?.let { PlayerMediaInfo.hdrBadge(it) }
        val fileRate = bitrate.takeIf { it > 0 }?.let { context.getString(R.string.meter_rate, it) }
        val videoLine = listOfNotNull(resolution, vCodec, hdr, fileRate)
            .joinToString(" · ")
            .ifEmpty { null }

        val audioLine = player.audioFormat?.let { af ->
            val aCodec = PlayerMediaInfo.audioCodecLabel(af)
            val ch = PlayerMediaInfo.channelLayoutLabel(af.channelCount)
            val sr = if (af.sampleRate > 0) "${af.sampleRate / 1000} kHz" else null
            listOfNotNull(aCodec, ch, sr).joinToString(" · ").ifEmpty { null }
        }

        val torrentLine = sample?.let {
            buildList {
                it.speed?.let { sp -> add("%.1f Мбит/с".format(sp / 125_000.0)) }
                it.peers?.let { peers ->
                    val known = it.totalPeers?.takeIf { t -> t > 0 }
                    val count = if (known == null) peers.toString() else "$peers/$known"
                    add(context.getString(R.string.meter_peers, count))
                }
                it.seeders?.let { s -> add(context.getString(R.string.meter_seeds, s)) }
            }.joinToString(" · ").ifEmpty { null }
        }

        val bufferParts = buildList {
            add(context.getString(R.string.meter_buffer, player.totalBufferedDuration / 1000.0))
            if (sample != null) {
                add(
                    context.getString(
                        R.string.meter_cache,
                        sample.filled.toDouble() / MIB,
                        sample.capacity.toDouble() / MIB,
                    ),
                )
                sample.ahead?.let { a -> add(context.getString(R.string.meter_ahead, a.toDouble() / MIB)) }
            }
            seekTimer.lastMs?.let { s -> add(context.getString(R.string.meter_seek, s / 1000.0)) }
        }
        val bufferLine = bufferParts.joinToString(" · ").ifEmpty { null }

        val statusHint = when {
            sample?.speed == 0L && player.totalBufferedDuration >= 5000 ->
                context.getString(R.string.meter_reserve)
            player.playbackState == Player.STATE_BUFFERING && player.playWhenReady &&
                sample?.ahead == 0L && sample.peers == 0 ->
                context.getString(R.string.meter_waiting)
            else -> null
        }

        telemetry = PlaybackTelemetry(
            serverLine = serverLine,
            videoLine = videoLine,
            audioLine = audioLine,
            torrentLine = torrentLine,
            bufferLine = bufferLine,
            systemLine = lastSystemLine,
            statusHint = statusHint,
        )
    }

    private fun counters() = Counters(
        timeNs = SystemClock.elapsedRealtimeNanos(),
        cpuMs = Process.getElapsedCpuTime(),
        bytes = bytes.get(),
    )

    fun start(scope: CoroutineScope, player: ExoPlayer, buffer: PlaybackBuffer) {
        this.scope = scope
        this.activePlayer = player
        seekTimer.reset()
        updatePolling()
        bytes.set(0)
        startedAt = System.currentTimeMillis()
        baseline = counters()
        peakPssKiB = 0
        lastSystemLine = null
        refreshTelemetry(player)
        sampler = scope.launch {
            var last = baseline
            while (isActive) {
                val pssKiB = withContext(Dispatchers.Default) { Debug.getPss() }
                peakPssKiB = maxOf(peakPssKiB, pssKiB)
                delay(1_500)
                val current = counters()
                val interval = current.since(last)
                last = current
                val duration = player.duration
                val bitrate = if (duration > 0 && length > 0) length / (duration * 125.0) else 0.0
                buffer.sample(
                    player.bufferedPosition,
                    player.totalBufferedDuration,
                    player.isLoading && player.playWhenReady,
                    player.playbackParameters.speed,
                    bitrate,
                )
                val memory = if (pssKiB > 0) {
                    context.getString(R.string.diagnostics_memory, pssKiB / 1024.0)
                } else {
                    "—"
                }
                lastSystemLine = "CPU %.0f%% · %s · %.1f Мбит/с".format(
                    interval.cpuPercent,
                    memory,
                    interval.mbps,
                )
                if (controlsVisible || overlayVisible) {
                    refreshTelemetry(player)
                }
            }
        }
    }

    fun stop(reachedReady: Boolean) {
        scope = null
        activePlayer = null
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
