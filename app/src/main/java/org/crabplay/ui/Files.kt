package org.crabplay.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.crabplay.ImportDraft
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.Torrent
import org.crabplay.api.TorrentFile
import org.crabplay.player.PlaybackProgress
import org.crabplay.player.PlayTarget
import org.crabplay.player.episodeLabel
import org.crabplay.player.isMedia
import org.crabplay.player.mediaFiles
import org.crabplay.player.nextTarget
import org.crabplay.player.resumePosition
import java.io.IOException

@Composable
fun Files(model: LibraryModel, item: Torrent, isTv: Boolean, selectionId: Int = 0) {
    val context = LocalContext.current
    val client = model.api ?: return
    val player = LocalPlayer.current
    var cleared by remember(item.hash, client) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val wide = LocalWide.current
    val sync = model.settings?.trackTimecode == true
    val canEdit = model.settings?.canEditLibrary == true
    val canStop = model.settings?.canStopTorrents == true
    var positions by remember(item.hash, client) { mutableStateOf(emptyMap<Int, Long>()) }
    // Cancel an outstanding position lookup when the user clears progress.
    LaunchedEffect(item.hash, client, sync, cleared) {
        positions = if (sync && !cleared) {
            try {
                client.positions(item.hash)
            } catch (_: IOException) {
                emptyMap()
            }
        } else {
            emptyMap()
        }
    }
    val history = remember(item.hash, player.revision) { player.history(item.hash) }
    val files = remember(item.files) { item.files.sortedBy { !it.isMedia() } }
    val target = remember(item.files, history, positions) { nextTarget(item.files, history, positions) }
    val mediaCount = remember(item.files) { mediaFiles(item.files).size }
    var movedFocus by remember(item.hash, selectionId) { mutableStateOf(false) }
    val playReady = target != null && item.stat != 4
    val keyboardNav = isTv || LocalInputModeManager.current.inputMode == InputMode.Keyboard
    LaunchedEffect(item.hash, selectionId, playReady, item.stat == 4, keyboardNav) {
        if (!keyboardNav || movedFocus) return@LaunchedEffect
        if (playReady) {
            delay(48)
            if (primaryFocus.tryFocus()) movedFocus = true
        } else if (item.stat == 4) {
            delay(48)
            if (menuFocus.tryFocus()) movedFocus = true
        }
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
        cleared = true
        positions = emptyMap()
        player.clearHistory(item.hash)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .focusProperties {
                onExit = {
                    val scrolled = listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
                    if (requestedFocusDirection == FocusDirection.Up && scrolled) {
                        scope.launch {
                            listState.animateScrollToItem(0)
                            delay(32)
                            if (!playReady || !primaryFocus.tryFocus()) {
                                menuFocus.tryFocus()
                            }
                        }
                        cancelFocusChange()
                    }
                }
            }
            .focusGroup(),
        state = listState,
        contentPadding = PaddingValues(
            start = if (wide) 4.dp else 0.dp,
            end = if (wide) 4.dp else 0.dp,
            top = 4.dp,
            bottom = if (isTv) 36.dp else 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TorrentHeader(model, item)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryPlay(
                        item = item,
                        target = target,
                        mediaCount = mediaCount,
                        preparing = player.preparing == item.hash,
                        modifier = Modifier.weight(1f).focusRequester(primaryFocus),
                        onPlay = { file, resume ->
                            val isDisc = org.crabplay.player.detectDiscFolder(item.files, file) != null
                            player.play(
                                item.hash,
                                file,
                                resume,
                                files = item.files,
                                openAsDisc = isDisc,
                            )
                        },
                        onCancel = player::cancel,
                    )
                    TorrentMenu(
                        isTv = isTv,
                        canEdit = canEdit,
                        canStop = canStop,
                        modifier = Modifier.focusRequester(menuFocus),
                        onEdit = {
                            model.draft = ImportDraft(
                                title = item.title,
                                category = item.category,
                                poster = item.poster,
                            )
                            model.navigate(Page.Edit)
                        },
                        onCopyMagnet = { magnet(false) },
                        onShareMagnet = { magnet(true) },
                        onResetHistory = resetHistory,
                        onStop = { model.closeTorrent(item, false) },
                        onRemove = { removing = true },
                    )
                }
                if (model.connectionError != 0) {
                    InlineBanner(text = stringResource(model.connectionError), error = true)
                    Action(stringResource(R.string.retry), model::refresh, primary = true, compact = true)
                }
                if (files.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(stringResource(R.string.files), style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text(
                            files.size.toString(),
                            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                            color = Soft,
                        )
                    }
                }
            }
        }

        if (files.isEmpty()) {
            item(key = "metadata") {
                SurfaceGroup(modifier = Modifier.padding(top = 10.dp), padding = 16.dp, spacing = 12.dp) {
                    if (item.error != null || item.stat == 4) {
                        InlineBanner(
                            text = item.error ?: stringResource(R.string.failed_metadata),
                            error = true,
                        )
                    } else {
                        Caption(stringResource(R.string.metadata))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(PillShape),
                            color = Accent,
                            trackColor = Control,
                            strokeCap = StrokeCap.Round,
                        )
                    }
                    if (canStop) {
                        Action(
                            stringResource(R.string.stop_torrent),
                            { model.closeTorrent(item, false) },
                            Modifier.fillMaxWidth(),
                            compact = true,
                        )
                    }
                }
            }
        }

        itemsIndexed(files, key = { _, file -> file.id }) { index, file ->
            val url = remember(file, client) { client.streamUrl(item.hash, file) }
            val progress = history[file.id]
            val resumeMs = resumePosition(file, history, positions)
            var info by remember { mutableStateOf(false) }
            var actionsOpen by remember { mutableStateOf(false) }
            if (info) {
                MediaInfoDialog(client, item.hash, file.id) { info = false }
            }
            if (actionsOpen) {
                FileActionsDialog(
                    fileName = file.name,
                    url = url,
                    choosePlayer = {
                        actionsOpen = false
                        player.request = PlayRequest(item.hash, file, resumeMs)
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
            val firstRowModifier = if (index == 0) {
                Modifier.onPreviewKeyEvent { event ->
                    if (
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionUp &&
                        listState.firstVisibleItemIndex > 0
                    ) {
                        scope.launch {
                            listState.animateScrollToItem(0)
                            delay(32)
                            if (!playReady || !primaryFocus.tryFocus()) {
                                menuFocus.tryFocus()
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
            } else {
                Modifier
            }
            FileRow(
                item = item,
                file = file,
                progress = progress,
                resumeMs = resumeMs,
                current = file == target?.file && mediaCount > 1,
                modifier = firstRowModifier,
                onPlay = {
                    val lower = file.name.lowercase()
                    val openDisc = lower == "index.bdmv" || lower == "video_ts.ifo" || lower.endsWith(".mpls")
                    player.play(item.hash, file, resumeMs, files = item.files, openAsDisc = openDisc)
                },
                onMore = { actionsOpen = true },
            )
        }
    }

    if (removing && canEdit) {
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
private fun TorrentHeader(model: LibraryModel, item: Torrent) {
    val colors = MaterialTheme.colorScheme
    val wide = LocalWide.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (model.showCovers) {
            Cover(
                item = item,
                width = if (wide) 92.dp else 76.dp,
                height = if (wide) 134.dp else 110.dp,
                corner = 10.dp,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = item.displayTitle,
                style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                color = Ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (item.category.isNotBlank()) add(categoryLabel(item.category))
                if (item.size > 0) add(formatSize(item.size))
                if (item.files.isNotEmpty()) add(stringResource(R.string.files_count, item.files.size))
            }.joinToString("  ·  ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                    color = Soft,
                    maxLines = 2,
                )
            }
            val (status, statusColor) = when {
                item.stat == 1 -> stringResource(R.string.metadata) to colors.primary
                item.stat == 4 -> stringResource(R.string.failed_metadata) to colors.error
                item.stat == 5 -> stringResource(R.string.inactive) to Soft
                else -> stringResource(R.string.active) to Online
            }
            val live = buildList {
                if (item.stat != 5 && item.stat != 4) {
                    add("↓ " + speed(item.downloadSpeed))
                    add("↑ " + speed(item.uploadSpeed))
                    add(stringResource(R.string.peers, item.activePeers, item.totalPeers))
                    add(stringResource(R.string.seeds, item.connectedSeeders))
                }
                if (item.loadedSize > 0) add("${stringResource(R.string.cache)}: ${formatSize(item.loadedSize)}")
            }
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = statusColor, fontWeight = FontWeight.SemiBold)) { append("● $status") }
                    for (part in live) {
                        append("   ")
                        // Keep each counter and its label together on narrow screens.
                        append(part.replace(' ', '\u00a0'))
                    }
                },
                style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                color = Soft,
            )
        }
    }
    Preload(item)
}

@Composable
private fun Preload(item: Torrent) {
    if (item.stat != 2 || item.preloadSize <= 0) return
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

@Composable
private fun PrimaryPlay(
    item: Torrent,
    target: PlayTarget?,
    mediaCount: Int,
    preparing: Boolean,
    modifier: Modifier,
    onPlay: (TorrentFile, Long) -> Unit,
    onCancel: () -> Unit,
) {
    if (preparing) {
        Action(
            label = stringResource(R.string.waiting_files),
            onClick = onCancel,
            modifier = modifier,
            primary = true,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp,
            )
        }
        return
    }
    val episode = target?.file?.name?.let(::episodeLabel)
    val label = when {
        target == null -> stringResource(R.string.watch)
        target.resumeMs > 0 -> {
            val time = stringResource(R.string.resume_from, DateUtils.formatElapsedTime(target.resumeMs / 1000))
                .replaceFirstChar { it.lowercase() }
            stringResource(R.string.resume_file, if (episode != null) "$episode · $time" else time)
        }
        episode != null && mediaCount > 1 -> stringResource(R.string.watch_file, episode)
        else -> stringResource(R.string.watch)
    }
    Action(
        label = label,
        onClick = { target?.let { onPlay(it.file, it.resumeMs) } },
        modifier = modifier,
        primary = true,
        enabled = target != null && item.stat != 4,
    ) {
        Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
    }
}

@Composable
private fun TorrentMenu(
    isTv: Boolean,
    canEdit: Boolean,
    canStop: Boolean,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit,
    onCopyMagnet: () -> Unit,
    onShareMagnet: () -> Unit,
    onResetHistory: () -> Unit,
    onStop: () -> Unit,
    onRemove: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        Box(
            modifier = modifier
                .size(if (isTv) 52.dp else 48.dp)
                .pressable(
                    fill = Control,
                    border = BorderStroke(1.dp, Hairline.copy(alpha = 0.65f)),
                    onClick = { open = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.torrent_actions), Modifier.size(22.dp), tint = Ink)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = Corners,
            containerColor = Panel,
            border = BorderStroke(1.dp, Hairline),
        ) {
            @Composable
            fun entry(label: Int, icon: ImageVector?, glyph: Int = 0, danger: Boolean = false, action: () -> Unit) {
                val tint = if (danger) colors.error else Ink
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(label),
                            color = tint,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    leadingIcon = {
                        if (icon != null) {
                            Icon(icon, null, Modifier.size(20.dp), tint = if (danger) colors.error else Soft)
                        } else {
                            Icon(painterResource(glyph), null, Modifier.size(20.dp), tint = Soft)
                        }
                    },
                    onClick = {
                        open = false
                        action()
                    },
                )
            }
            if (canEdit) entry(R.string.edit, Icons.Default.Edit, action = onEdit)
            entry(R.string.copy_magnet, null, R.drawable.ic_outline_content_copy, action = onCopyMagnet)
            if (!isTv) entry(R.string.share_magnet, Icons.Default.Share, action = onShareMagnet)
            entry(R.string.reset_history, Icons.Default.Refresh, action = onResetHistory)
            if (canStop) entry(R.string.stop_torrent, Icons.Default.Close, action = onStop)
            if (canEdit) entry(R.string.remove, Icons.Default.Delete, danger = true, action = onRemove)
        }
    }
}

@Composable
private fun FileRow(
    item: Torrent,
    file: TorrentFile,
    progress: PlaybackProgress?,
    resumeMs: Long,
    current: Boolean,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isTv = LocalIsTv.current
    val isMediaFile = remember(file.name) { file.isMedia() }
    val watched = progress?.completed == true
    val inProgress = resumeMs > 0 && !watched
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = if (isTv) 60.dp else 56.dp)
                .pressable(
                    fill = if (current) colors.primaryContainer else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                    role = if (current) FocusRole.Selected else FocusRole.Surface,
                    onFocusChange = { focused = it },
                    onClick = onPlay,
                )
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (badgeBg, badgeFg) = when {
                current || (focused && isMediaFile) -> colors.primary to colors.onPrimary
                watched -> OnlineContainer to Online
                else -> Control to if (isMediaFile) Ink else Soft
            }
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    watched && !current && !focused ->
                        Icon(Icons.Default.Check, stringResource(R.string.watched), Modifier.size(18.dp), tint = badgeFg)
                    isMediaFile -> Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint = badgeFg)
                    else -> Icon(painterResource(R.drawable.twotone_folder_16), null, Modifier.size(18.dp), tint = badgeFg)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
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
                    style = MaterialTheme.typography.bodyLarge,
                    color = when {
                        current -> colors.onPrimaryContainer
                        focused -> Ink
                        watched -> Soft
                        else -> Ink
                    },
                    fontWeight = if (current || focused) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    add(formatSize(file.length))
                    if (watched) {
                        add(stringResource(R.string.watched))
                    } else if (inProgress) {
                        add(stringResource(R.string.resume_from, DateUtils.formatElapsedTime(resumeMs / 1000)))
                    }
                }.joinToString("  ·  ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                    color = if (inProgress) colors.primary else Soft,
                    maxLines = 1,
                )
                if (progress != null && progress.fraction > 0 && !watched) {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 3.dp)
                            .height(3.dp)
                            .clip(PillShape),
                        color = Accent,
                        trackColor = Control,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
            }
        }
        Tool(
            label = stringResource(R.string.more),
            onClick = onMore,
            icon = Icons.Default.MoreVert,
            tint = Soft,
        )
    }
}

/** Shown beside the list on wide screens before a torrent is opened. */
@Composable
fun EmptyPane(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Mascot(Modifier.size(150.dp, 100.dp))
        Text(
            text = stringResource(R.string.select_torrent_title),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.titleLarge,
            color = Ink,
        )
        Caption(
            text = stringResource(R.string.select_torrent_hint),
            modifier = Modifier.padding(top = 6.dp).widthIn(max = 320.dp),
        )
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
        LaunchedEffect(Unit) { runCatching { startFocus.requestFocus() } }
    }
}
