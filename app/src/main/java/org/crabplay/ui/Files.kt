package org.crabplay.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import org.crabplay.ImportDraft
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.Torrent
import org.crabplay.player.PlaybackHistory
import org.crabplay.player.PlayerActivity
import org.crabplay.player.isMedia
import java.io.IOException

@Composable
fun Files(model: LibraryModel, item: Torrent, isTv: Boolean) {
    val context = LocalContext.current
    val client = model.api ?: return
    var revision by remember { mutableLongStateOf(0L) }
    var removing by remember { mutableStateOf(false) }
    val start = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val wide = LocalWide.current
    val sync = model.settings?.trackTimecode == true
    val canWrite = sync && model.settings?.readOnly == false
    var positions by remember(item.hash, client) { mutableStateOf(emptyMap<Int, Long>()) }
    LaunchedEffect(item.hash, client, sync) {
        positions = if (sync) {
            try {
                client.positions(item.hash)
            } catch (_: IOException) {
                emptyMap()
            }
        } else {
            emptyMap()
        }
    }
    val files = remember(item.files) {
        item.files.sortedBy { !it.isMedia() }
    }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }

    fun magnet(share: Boolean) {
        scope.launch {
            try {
                val text = client.magnet(item.hash)
                if (share) {
                    val intent = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(intent, null))
                } else {
                    context.copyLink(text)
                }
            } catch (_: IOException) {
                model.message = R.string.request_failed
            } catch (_: ActivityNotFoundException) {
                model.message = R.string.no_handler
            }
        }
    }

    val resetHistory: () -> Unit = {
        PlaybackHistory.clear(context, item.hash)
        revision++
        positions = emptyMap()
        scope.launch {
            try {
                if (canWrite) client.clearPositions(item.hash)
                model.message = R.string.history_reset
            } catch (_: IOException) {
                model.message = R.string.request_failed
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(top = 4.dp, bottom = if (isTv) 36.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SurfaceGroup(padding = if (wide) 18.dp else 14.dp, spacing = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (model.showCovers) {
                        Cover(
                            item = item,
                            width = if (wide) 86.dp else 68.dp,
                            height = if (wide) 124.dp else 98.dp,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = item.displayTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = Ink,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item.size > 0) {
                                StatusPill(text = formatSize(item.size))
                            }
                            StatusPill(text = categoryLabel(item.category))
                            if (files.isNotEmpty()) {
                                StatusPill(text = stringResource(R.string.files_count, files.size))
                            }
                        }
                    }
                }

                Stats(item)

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (model.settings?.readOnly != true) {
                        item {
                            Action(
                                label = stringResource(R.string.edit),
                                onClick = {
                                    model.draft = ImportDraft(
                                        title = item.title,
                                        category = item.category,
                                        poster = item.poster,
                                    )
                                    model.navigate(Page.Edit)
                                },
                                compact = true,
                            ) { Icon(Icons.Default.Edit, null, Modifier.size(18.dp)) }
                        }
                    }
                    item {
                        Action(
                            label = stringResource(R.string.copy_magnet),
                            onClick = { magnet(false) },
                            compact = true,
                        ) { Glyph(R.drawable.ic_outline_content_copy) }
                    }
                    if (!isTv) {
                        item {
                            Action(
                                label = stringResource(R.string.share_magnet),
                                onClick = { magnet(true) },
                                compact = true,
                            ) { Icon(Icons.Default.Share, null, Modifier.size(18.dp)) }
                        }
                    }
                    item {
                        Action(
                            label = stringResource(R.string.reset_history),
                            onClick = resetHistory,
                            compact = true,
                        ) { Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)) }
                    }
                    item {
                        Action(
                            label = stringResource(R.string.stop_torrent),
                            onClick = { model.closeTorrent(item, false) },
                            compact = true,
                        ) { Icon(Icons.Default.Close, null, Modifier.size(18.dp)) }
                    }
                    if (model.settings?.readOnly != true) {
                        item {
                            Action(
                                label = stringResource(R.string.remove),
                                onClick = { removing = true },
                                danger = true,
                                compact = true,
                            ) { Icon(Icons.Default.Delete, null, Modifier.size(18.dp)) }
                        }
                    }
                }

                if (model.connectionError != 0) {
                    InlineBanner(text = stringResource(model.connectionError), error = true)
                    Action(stringResource(R.string.retry), model::refresh, primary = true, compact = true)
                }
            }
        }

        if (files.isEmpty()) {
            item {
                SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
                    if (item.error != null || item.stat == 4) {
                        InlineBanner(
                            text = item.error ?: stringResource(R.string.failed_metadata),
                            error = true,
                        )
                    } else {
                        Caption(stringResource(R.string.metadata))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(PillShape),
                            color = Accent,
                            trackColor = Control,
                            strokeCap = StrokeCap.Round,
                        )
                    }
                    Action(
                        stringResource(R.string.stop_torrent),
                        { model.closeTorrent(item, false) },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        itemsIndexed(files, key = { _, file -> file.id }) { index, file ->
            val url = remember(file, client) { client.streamUrl(item.hash, file) }
            val key = "${item.hash}:${file.id}"
            val progress = remember(key, revision) { PlaybackHistory.read(context, key) }
            val resumeMs = progress?.positionMs ?: positions[file.id] ?: 0L
            var choosing by remember { mutableStateOf(false) }
            var info by remember { mutableStateOf(false) }
            var actionsOpen by remember { mutableStateOf(false) }
            val isMediaFile = remember(file.name) { file.isMedia() }

            val play: (String) -> Unit = { choice ->
                if (choice == "ask") {
                    choosing = true
                } else if (choice != "internal") {
                    choosing = !PlayerActivity.openExternal(
                        context, client, url, file.name, file.length, choice,
                    )
                    if (choosing && choice == model.playerChoice) model.choosePlayer("ask")
                } else {
                    val intent = PlayerActivity.intent(
                        context, client, url, file.name, key, file.length,
                        syncAddress = client.baseUrl.takeIf { canWrite },
                        resumeMs = resumeMs,
                    )
                    context.startActivity(intent)
                }
            }

            if (choosing) {
                PlayerPicker(model, false, { choosing = false }) { choice ->
                    choosing = false
                    play(choice)
                }
            }
            if (info) {
                MediaInfoDialog(client, item.hash, file.id) { info = false }
            }
            if (actionsOpen) {
                FileActionsDialog(
                    fileName = file.name,
                    url = url,
                    choosePlayer = {
                        actionsOpen = false
                        choosing = true
                    },
                    openInfo = if (model.ffprobe || model.remote.isNotEmpty()) {
                        {
                            actionsOpen = false
                            info = true
                        }
                    } else null,
                    dismiss = { actionsOpen = false },
                )
            }

            val rowModifier = if (index == 0) Modifier.focusRequester(start) else Modifier
            val watched = progress?.completed == true
            val inProgress = resumeMs > 0 && !watched

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = rowModifier
                        .weight(1f)
                        .pressable(
                            fill = CardSurface,
                            shape = CardCorners,
                            border = BorderStroke(1.dp, Hairline.copy(alpha = 0.75f)),
                            scaleOnFocus = isTv,
                            onClick = { play(model.playerChoice) },
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val badgeBg = when {
                        watched -> OnlineContainer
                        isMediaFile -> MaterialTheme.colorScheme.primaryContainer
                        else -> Control
                    }
                    val badgeFg = when {
                        watched -> Online
                        isMediaFile -> Accent
                        else -> Soft
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (watched) {
                            Icon(Icons.Default.Check, stringResource(R.string.watched), tint = badgeFg, modifier = Modifier.size(20.dp))
                        } else if (isMediaFile) {
                            Icon(Icons.Default.PlayArrow, null, tint = badgeFg, modifier = Modifier.size(22.dp))
                        } else {
                            Glyph(R.drawable.twotone_folder_16)
                        }
                    }

                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val parent = file.path.substringBeforeLast('/', "").removePrefix(item.name).trim('/')
                        if (parent.isNotEmpty()) {
                            Text(
                                text = parent,
                                style = MaterialTheme.typography.labelMedium,
                                color = Soft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            fontWeight = FontWeight.Medium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = formatSize(file.length),
                                style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                                color = Soft,
                            )
                            if (watched) {
                                StatusPill(
                                    text = stringResource(R.string.watched),
                                    color = OnOnlineContainer,
                                    containerColor = OnlineContainer,
                                )
                            } else if (inProgress) {
                                StatusPill(
                                    text = stringResource(
                                        R.string.resume_from,
                                        DateUtils.formatElapsedTime(resumeMs / 1000),
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                )
                            }
                        }
                        if (progress != null && progress.fraction > 0 && !watched) {
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp)
                                    .height(4.dp)
                                    .clip(PillShape),
                                color = Accent,
                                trackColor = Control,
                                strokeCap = StrokeCap.Round,
                            )
                        }
                    }
                }
                Tool(
                    label = stringResource(R.string.more),
                    onClick = { actionsOpen = true },
                    icon = Icons.Default.MoreVert,
                    tint = Soft,
                )
            }
            if (index == 0 && isTv) {
                LaunchedEffect(Unit) { start.requestFocus() }
            }
        }
    }

    if (removing) {
        Confirm(
            title = stringResource(R.string.confirm_remove),
            label = stringResource(R.string.remove),
            dismiss = { removing = false },
            destructive = true,
        ) {
            removing = false
            model.closeTorrent(item, true)
        }
    }
}

@Composable
private fun Stats(item: Torrent) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(
                label = stringResource(R.string.download_speed),
                value = "↓ " + speed(item.downloadSpeed),
                modifier = Modifier.weight(1f),
                accent = item.downloadSpeed > 0,
            )
            MetricTile(
                label = stringResource(R.string.upload_speed),
                value = "↑ " + speed(item.uploadSpeed),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = stringResource(R.string.peers_short),
                value = "${item.activePeers} / ${item.totalPeers}",
                modifier = Modifier.weight(0.9f),
            )
        }
        if (item.loadedSize > 0) {
            Caption("${stringResource(R.string.cache)}: ${formatSize(item.loadedSize)}")
        }
        if (item.stat == 2 && item.preloadSize > 0) {
            val targetFraction = (item.preloadedBytes.toFloat() / item.preloadSize).coerceIn(0f, 1f)
            val animatedFraction by animateFloatAsState(
                targetValue = targetFraction,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
                label = "filesPreload",
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Caption(stringResource(R.string.preload))
                    Text(
                        text = "${(animatedFraction * 100).toInt()}%  ·  ${
                            stringResource(
                                R.string.preparing_bytes,
                                formatSize(item.preloadedBytes),
                                formatSize(item.preloadSize),
                            )
                        }",
                        style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                        color = Accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                LinearProgressIndicator(
                    progress = { animatedFraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(PillShape),
                    color = Accent,
                    trackColor = Control,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun FileActionsDialog(
    fileName: String,
    url: String,
    choosePlayer: () -> Unit,
    openInfo: (() -> Unit)?,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val startFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = dismiss) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = CardCorners,
            color = Panel,
            border = BorderStroke(1.dp, Hairline),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.file_actions), style = MaterialTheme.typography.titleLarge)
                        Caption(fileName, lines = 2)
                    }
                    Tool(stringResource(R.string.close), dismiss, Icons.Default.Close)
                }
                GroupDivider(inset = 0.dp)
                ListButton(
                    label = stringResource(R.string.player_choose),
                    onClick = choosePlayer,
                    icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp)) },
                    modifier = Modifier.focusRequester(startFocus),
                )
                if (openInfo != null) {
                    ListButton(
                        label = stringResource(R.string.media_info),
                        onClick = openInfo,
                        icon = { Icon(Icons.Default.Info, null, Modifier.size(22.dp)) },
                    )
                }
                ListButton(
                    label = stringResource(R.string.copy_stream),
                    onClick = {
                        context.copyLink(url)
                        dismiss()
                    },
                    icon = { Glyph(R.drawable.ic_outline_content_copy) },
                )
            }
        }
        LaunchedEffect(Unit) { startFocus.requestFocus() }
    }
}
