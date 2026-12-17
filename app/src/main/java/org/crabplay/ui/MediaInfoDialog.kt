package org.crabplay.ui

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.crabplay.R
import org.crabplay.api.ApiException
import org.crabplay.api.CrabApi
import org.crabplay.api.MediaInfo
import org.crabplay.api.MediaTrack
import org.crabplay.api.TrackKind
import org.crabplay.api.mediaInfo
import java.io.IOException
import java.net.SocketTimeoutException

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaInfoDialog(client: CrabApi, hash: String, id: Int, dismiss: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var media by remember(client, hash, id, attempt) { mutableStateOf<MediaInfo?>(null) }
    var error by remember(client, hash, id, attempt) { mutableIntStateOf(0) }

    LaunchedEffect(client, hash, id, attempt) {
        try {
            media = client.mediaInfo(hash, id)
        } catch (failure: ApiException) {
            error = when (failure.code) {
                400 -> R.string.media_invalid
                401, 403 -> R.string.access_denied
                404 -> R.string.media_unavailable
                408, 504 -> R.string.media_timeout
                503 -> R.string.unavailable
                else -> R.string.request_failed
            }
        } catch (_: SocketTimeoutException) {
            error = R.string.media_timeout
        } catch (_: IOException) {
            error = R.string.request_failed
        } catch (_: IllegalArgumentException) {
            error = R.string.invalid_input
        }
    }

    Dialog(onDismissRequest = dismiss) {
        val close = remember { FocusRequester() }
        Surface(
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
            shape = CardCorners,
            color = Panel,
            border = BorderStroke(1.dp, Hairline),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.media_info),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Tool(
                        label = stringResource(R.string.close),
                        onClick = dismiss,
                        icon = Icons.Default.Close,
                        modifier = Modifier.focusRequester(close),
                    )
                }
                val info = media
                when {
                    error != 0 -> {
                        InlineBanner(text = stringResource(error), error = true)
                        Action(stringResource(R.string.retry), { attempt++ }, Modifier.fillMaxWidth(), primary = true)
                    }
                    info == null -> {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(PillShape),
                            color = Accent,
                            trackColor = Control,
                            strokeCap = StrokeCap.Round,
                        )
                        Caption(stringResource(R.string.media_reading))
                    }
                    else -> {
                        val chips = mediaSummaryChips(info)
                        if (chips.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                chips.forEach { chip ->
                                    StatusPill(
                                        text = chip,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    )
                                }
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(info.tracks) { track -> TrackDetails(track) }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { close.requestFocus() }
    }
}

@Composable
private fun mediaSummaryChips(info: MediaInfo): List<String> {
    val duration = info.durationSeconds?.let { DateUtils.formatElapsedTime(it) }
    val rate = info.bitRate?.takeIf { it >= 1000 }?.let {
        stringResource(R.string.media_bit_rate, it / 1000)
    }
    return listOfNotNull(info.container, duration, rate)
}

@Composable
private fun TrackDetails(track: MediaTrack) {
    val colors = MaterialTheme.colorScheme
    val kind = when (track.kind) {
        TrackKind.VIDEO -> R.string.media_video
        TrackKind.AUDIO -> R.string.media_audio
        TrackKind.SUBTITLE -> R.string.media_subtitles
    }
    val badgeFg = when (track.kind) {
        TrackKind.VIDEO -> colors.onPrimaryContainer
        TrackKind.AUDIO -> OnOnlineContainer
        TrackKind.SUBTITLE -> Soft
    }
    val badgeBg = when (track.kind) {
        TrackKind.VIDEO -> colors.primaryContainer
        TrackKind.AUDIO -> OnlineContainer
        TrackKind.SUBTITLE -> Control
    }
    val heading = listOfNotNull(track.codec, track.language)
    val details = listOfNotNull(
        track.resolution,
        track.profile,
        track.layout ?: track.channels?.let { stringResource(R.string.media_channels, it) },
        track.sampleRate?.let { stringResource(R.string.media_sample_rate, it) },
        track.title,
        if (track.isDefault) stringResource(R.string.media_default) else null,
        if (track.isForced) stringResource(R.string.media_forced) else null,
    )

    // Read-only rows must still be reachable with a TV remote in a long list.
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(Corners)
            .background(if (focused) ControlElevated else CardSurface)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Accent else Hairline.copy(alpha = 0.7f),
                shape = Corners,
            )
            .focusable()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusPill(text = stringResource(kind), color = badgeFg, containerColor = badgeBg)
            if (heading.isNotEmpty()) {
                Text(
                    text = heading.joinToString("  ·  "),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (details.isNotEmpty()) {
            Caption(details.joinToString("  ·  "), lines = 4)
        }
    }
}
