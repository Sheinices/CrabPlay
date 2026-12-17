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
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.crabplay.R
import org.crabplay.ui.FocusAccent
import java.util.concurrent.atomic.AtomicLong

@OptIn(UnstableApi::class)
internal class PlaybackMeter(
    private val overlay: TextView,
    private val toggle: ImageButton,
    private val fileKey: String,
    private val name: String,
) : TransferListener {
    private val history = DiagnosticHistory(overlay.context)
    private val bytes = AtomicLong()
    private var sampler: Job? = null
    private var startedAt = 0L
    private lateinit var baseline: Counters
    private var peakPssKiB = 0L

    init {
        toggle.setOnClickListener {
            history.showOverlay = !history.showOverlay
            refreshOverlay()
        }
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
    }

    private fun counters() = Counters(
        timeNs = SystemClock.elapsedRealtimeNanos(),
        cpuMs = Process.getElapsedCpuTime(),
        bytes = bytes.get(),
    )

    fun start(scope: CoroutineScope) {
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
                if (overlay.isVisible) {
                    val context = overlay.context
                    val memory = if (pssKiB > 0) {
                        context.getString(R.string.diagnostics_memory, pssKiB / 1024.0)
                    } else {
                        "—"
                    }
                    overlay.text = context.getString(
                        R.string.diagnostics_overlay,
                        interval.cpuPercent, memory, interval.mbps, current.bytes.toDouble() / MIB,
                    )
                }
            }
        }
    }

    fun stop(reachedReady: Boolean) {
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
