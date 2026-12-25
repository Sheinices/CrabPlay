package org.crabplay.diagnostics

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.crabplay.LibraryModel
import org.crabplay.R
import org.crabplay.api.CrabApi
import org.crabplay.api.ServerLoad
import org.crabplay.ui.Accent
import org.crabplay.ui.Action
import org.crabplay.ui.Caption
import org.crabplay.ui.CardCorners
import org.crabplay.ui.Confirm
import org.crabplay.ui.Control
import org.crabplay.ui.Form
import org.crabplay.ui.InlineBanner
import org.crabplay.ui.MetricTile
import org.crabplay.ui.PillShape
import org.crabplay.ui.SectionHeader
import org.crabplay.ui.SegmentedRow
import org.crabplay.ui.StatusPill
import org.crabplay.ui.SurfaceGroup
import org.crabplay.ui.TabularStyle
import org.crabplay.ui.ToggleOption
import org.crabplay.ui.focusableCard
import java.io.IOException
import java.text.DateFormat
import java.util.Date

@Composable
fun DiagnosticsScreen(model: LibraryModel) {
    Form {
        DiagnosticsContent(model)
    }
}

@Composable
fun DiagnosticsContent(model: LibraryModel) {
    val client = model.api
    SectionHeader(R.string.diagnostics_connection)
    if (client == null) {
        SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
            InlineBanner(
                text = stringResource(if (model.connecting) R.string.starting else R.string.connection_failed),
                error = !model.connecting,
            )
            Action(
                stringResource(R.string.retry),
                model::reconnect,
                Modifier.fillMaxWidth(),
                primary = true,
                enabled = !model.connecting,
            )
        }
    } else {
        key(client) {
            SpeedPanel(client)
            ServerLoadPanel(client)
        }
    }
    SessionHistory()
}

@Composable
private fun ServerLoadPanel(client: CrabApi) {
    var snapshot by remember { mutableStateOf<ServerLoad?>(null) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // Load once when the page becomes visible and on request. Do not poll during speed tests.
    LifecycleStartEffect(client, refresh) {
        val job = scope.launch {
            try {
                snapshot = client.serverLoad()
                failed = false
            } catch (_: IOException) {
                failed = true
            }
        }
        onStopOrDispose { job.cancel() }
    }
    val load = snapshot
    if (load == null && !failed) return

    SectionHeader(R.string.diagnostics_server)
    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        if (failed) {
            InlineBanner(text = stringResource(R.string.request_failed), error = true)
        } else if (load != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    label = stringResource(if (load.disk) R.string.diagnostics_disk else R.string.diagnostics_ram),
                    value = stringResource(R.string.diagnostics_cache_value, load.cacheBytes.toDouble() / MIB),
                    modifier = Modifier.weight(1f),
                )
                if (load.readers != null && load.maxReaders != null) {
                    MetricTile(
                        label = stringResource(R.string.diagnostics_readers),
                        value = "${load.readers} / ${load.maxReaders}",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (load.reservedBytes != null && load.memoryMiB != null) {
                val used = load.reservedBytes.toDouble() / MIB
                Caption(stringResource(R.string.diagnostics_reserved, used, load.memoryMiB))
                LinearProgressIndicator(
                    progress = { (used / load.memoryMiB).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                    color = Accent,
                    trackColor = Control,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
        Action(
            label = stringResource(R.string.refresh),
            onClick = { refresh++ },
            modifier = Modifier.fillMaxWidth(),
            compact = true,
        )
    }
}

@Composable
private fun SpeedPanel(client: CrabApi) {
    val test = remember(client) { SpeedTest(client) }
    val state by test.state.collectAsState()
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    LifecycleStartEffect(test) {
        onStopOrDispose { job?.cancel() }
    }

    val server = remember(client) { client.baseUrl.toHttpUrl() }
    val local = server.host in listOf("localhost", "::1") || server.host.startsWith("127.")
    val host = if (':' in server.host) "[${server.host}]" else server.host
    val sizes = listOf(4, 16, 64)

    SurfaceGroup(padding = 16.dp, spacing = 14.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusPill(text = "$host:${server.port}")
            StatusPill(
                text = stringResource(if (local) R.string.server_local_short else R.string.server_remote_short),
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val speed = if (state.elapsedNs > 0) {
                stringResource(R.string.diagnostics_speed_value, state.mbps)
            } else {
                "—"
            }
            val ping = if (state.latencyNs > 0) {
                stringResource(R.string.diagnostics_ping_value, state.latencyNs / 1e6)
            } else {
                "—"
            }
            MetricTile(
                label = stringResource(R.string.diagnostics_speed),
                value = speed,
                modifier = Modifier.weight(1.25f),
                accent = state.elapsedNs > 0,
            )
            MetricTile(
                label = stringResource(R.string.diagnostics_ping),
                value = ping,
                modifier = Modifier.weight(1f),
            )
        }

        if (state.stage == Stage.Ping) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                color = Accent,
                trackColor = Control,
                strokeCap = StrokeCap.Round,
            )
        } else {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                color = Accent,
                trackColor = Control,
                strokeCap = StrokeCap.Round,
            )
        }

        val status = when (state.stage) {
            Stage.Idle -> stringResource(R.string.diagnostics_size)
            Stage.Ping -> stringResource(R.string.diagnostics_pinging)
            Stage.Download, Stage.Complete -> stringResource(
                R.string.diagnostics_transfer,
                state.received.toDouble() / MIB, state.sizeMiB, state.elapsedNs / 1e9,
            )
            Stage.Cancelled -> stringResource(R.string.diagnostics_cancelled)
            Stage.Failed -> stringResource(R.string.diagnostics_failed)
            Stage.Denied -> stringResource(R.string.access_denied)
        }
        if (state.stage == Stage.Failed || state.stage == Stage.Denied) {
            InlineBanner(text = status, error = true)
        } else {
            Caption(status)
        }

        SegmentedRow(
            labels = sizes.map { stringResource(R.string.diagnostics_size_choice, it) },
            selectedIndex = sizes.indexOf(state.sizeMiB).coerceAtLeast(0),
            onSelect = { test.select(sizes[it]) },
            enabled = !state.running,
        )

        Action(
            label = stringResource(if (state.running) R.string.diagnostics_stop else R.string.diagnostics_run),
            onClick = {
                if (state.running) {
                    job?.cancel()
                } else if (job?.isActive != true) {
                    job = scope.launch { test.run() }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            primary = !state.running,
            danger = state.running,
        )

        Caption(stringResource(if (local) R.string.diagnostics_loopback else R.string.diagnostics_network))
        Caption(stringResource(R.string.diagnostics_method))
    }
}

@Composable
private fun SessionHistory() {
    val context = LocalContext.current
    val history = remember(context) { DiagnosticHistory(context) }
    var overlay by remember { mutableStateOf(history.showOverlay) }
    var recent by remember { mutableStateOf(history.recent()) }
    var clearing by remember { mutableStateOf(false) }

    SectionHeader(R.string.diagnostics_sessions)
    SurfaceGroup(padding = 12.dp, spacing = 8.dp) {
        ToggleOption(R.string.diagnostics_overlay_setting, overlay, enabled = true) { enabled ->
            history.showOverlay = enabled
            overlay = enabled
        }
        Caption(
            stringResource(R.string.diagnostics_explanation, DiagnosticHistory.LIMIT),
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }

    if (recent.isEmpty()) {
        SurfaceGroup(padding = 16.dp) {
            Caption(stringResource(R.string.diagnostics_empty))
        }
        return
    }

    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (record in recent) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusableCard(shape = CardCorners)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = record.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val duration = DateUtils.formatElapsedTime(record.load.durationNs / 1_000_000_000)
                    StatusPill(text = duration)
                }
                Caption(date.format(Date(record.startedAt)))
                val memory = if (record.peakPssKiB > 0) {
                    stringResource(R.string.diagnostics_memory, record.peakPssKiB / 1024.0)
                } else {
                    "—"
                }
                Text(
                    text = stringResource(R.string.diagnostics_cpu, record.load.cpuPercent, memory),
                    style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                )
                Caption(
                    stringResource(
                        R.string.diagnostics_bytes,
                        record.load.mbps, record.load.bytes.toDouble() / MIB,
                    ),
                )
            }
        }
    }

    Action(
        label = stringResource(R.string.diagnostics_clear),
        onClick = { clearing = true },
        modifier = Modifier.fillMaxWidth(),
        danger = true,
    )
    if (clearing) {
        Confirm(
            title = stringResource(R.string.diagnostics_confirm),
            label = stringResource(R.string.diagnostics_clear),
            dismiss = { clearing = false },
            destructive = true,
        ) {
            history.clear()
            recent = emptyList()
            clearing = false
        }
    }
}
