package org.crabplay.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.Torrent
import org.crabplay.player.PlaybackHistory
import org.crabplay.player.PlaybackProgress
import org.crabplay.player.episodeLabel
import org.crabplay.player.mediaFiles
import org.crabplay.player.nextTarget
import org.crabplay.player.resumePosition
import java.io.IOException

@Composable
fun ColumnScope.Library(
    model: LibraryModel,
    list: LazyListState,
    searching: Boolean,
    closeSearch: () -> Unit,
    pickFile: () -> Unit,
    isTv: Boolean,
    twoPane: Boolean = false,
    focusTrigger: Int = 0,
    onSelect: (Torrent) -> Unit = model::select,
) {
    val items = model.torrents
    val error = model.connectionError
    val add = { model.navigate(Page.Add) }
    val player = LocalPlayer.current
    val context = LocalContext.current

    if (error != 0 && !model.connecting) {
        ConnectionProblem(model, error)
        if (items.isEmpty()) return
    } else if (!twoPane) {
        ServerStrip(model, Modifier.padding(bottom = 10.dp))
    }
    if (model.api == null) return
    if (items.isEmpty()) {
        if (model.settings?.canEditLibrary == false) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Caption(stringResource(R.string.no_results))
            }
        } else {
            EmptyLibrary(add, pickFile, isTv, focusTrigger)
        }
        return
    }

    val query = model.query
    val category = model.category
    val counts = remember(items) { items.groupingBy { it.category }.eachCount() }
    val availableCategories = remember(counts, category) {
        buildList<String?> {
            add(null)
            val ordered = listOf("movie", "tv", "music", "other", "") + counts.keys.sorted()
            for (entry in ordered.distinct()) {
                if ((counts[entry] ?: 0) > 0 || category == entry) {
                    add(entry)
                }
            }
        }
    }
    val sorted = remember(items, query, category, model.alphabetical) {
        val filtered = items.filter {
            it.displayTitle.contains(query.trim(), ignoreCase = true) &&
                (category == null || it.category.equals(category, ignoreCase = true))
        }
        if (model.alphabetical) {
            filtered.sortedBy { it.displayTitle.lowercase() }
        } else {
            filtered.sortedByDescending { it.timestamp }
        }
    }
    val history = remember(items, player.revision) { PlaybackHistory.all(context) }

    // Typing with a remote is slow, so TV keeps the field behind the search button.
    if (!isTv || searching || query.isNotEmpty()) {
        SearchField(
            value = query,
            onValueChange = { model.query = it },
            onClear = {
                model.query = ""
                closeSearch()
            },
            focusOnStart = isTv && searching,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }
    if (availableCategories.size > 1 || category != null) {
        CategoryTabs(
            categories = availableCategories,
            counts = counts,
            total = items.size,
            selected = category,
            onSelect = { model.category = it },
        )
    }

    if (sorted.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Caption(stringResource(R.string.no_results), Modifier.padding(bottom = 16.dp))
            Action(stringResource(R.string.reset_filters), {
                model.clearFilters()
                closeSearch()
            }, primary = true)
        }
        return
    }

    val firstItemFocus = remember { FocusRequester() }
    val returnFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val inputModeManager = LocalInputModeManager.current
    val keyboardNav = isTv || inputModeManager.inputMode == InputMode.Keyboard
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var expandedStatus by remember(expanded, items, model.api) { mutableStateOf<Torrent?>(null) }
    var lastFocused by remember { mutableStateOf<String?>(null) }
    var initialFocused by remember { mutableStateOf(false) }
    val selectedTorrent = model.selected
    val selectedHash = selectedTorrent?.hash
    LaunchedEffect(selectedHash) {
        if (selectedHash != null) {
            lastFocused = selectedHash
        } else if (twoPane && lastFocused != null && keyboardNav) {
            // Back from the detail pane returns focus to the row it was opened from.
            delay(32)
            if (!returnFocus.tryFocus()) {
                firstItemFocus.tryFocus()
            }
        }
    }
    LaunchedEffect(focusTrigger, sorted.isNotEmpty(), keyboardNav) {
        if (sorted.isEmpty() || searching || !keyboardNav) return@LaunchedEffect
        val shouldFocus = focusTrigger > 0 || (isTv && !initialFocused && selectedHash == null)
        if (!shouldFocus) return@LaunchedEffect
        delay(48)
        val ok = (lastFocused != null && returnFocus.tryFocus()) || firstItemFocus.tryFocus()
        if (ok) {
            initialFocused = true
        } else if (focusTrigger > 0) {
            list.animateScrollToItem(0)
            delay(32)
            if (firstItemFocus.tryFocus()) initialFocused = true
        }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .focusProperties {
                onExit = {
                    val scrolled = list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
                    if (requestedFocusDirection == FocusDirection.Up && scrolled) {
                        scope.launch {
                            list.animateScrollToItem(0)
                            delay(32)
                            firstItemFocus.tryFocus()
                        }
                        cancelFocusChange()
                    }
                }
            }
            .focusGroup(),
        state = list,
        contentPadding = PaddingValues(top = 4.dp, bottom = if (isTv) 32.dp else 20.dp),
    ) {
        itemsIndexed(sorted, key = { _, it -> it.hash }) { index, item ->
            var focus: Modifier = Modifier
            if (index == 0) focus = focus.focusRequester(firstItemFocus)
            if (item.hash == lastFocused) focus = focus.focusRequester(returnFocus)
            val torrentHistory = history[item.hash.lowercase()].orEmpty()
            val isExpanded = !twoPane && expanded == item.hash
            // Opening the details activates a stopped torrent. Reuse its response
            // in the row until the next library refresh.
            val isSelected = twoPane && item.hash == selectedHash
            val details = when {
                isSelected -> selectedTorrent
                isExpanded -> expandedStatus
                else -> null
            }
            TorrentRow(
                item = details ?: item,
                history = torrentHistory,
                showCover = model.showCovers,
                selected = isSelected,
                expanded = isExpanded,
                showPlay = !twoPane,
                preparing = player.preparing == item.hash,
                modifier = focus,
                onFocused = { lastFocused = item.hash },
                onClick = {
                    if (twoPane) {
                        onSelect(details ?: item)
                    } else {
                        expanded = if (isExpanded) null else item.hash
                    }
                },
                onPlay = { player.playNext(item) },
            )
            if (isExpanded) {
                ExpandedFiles(model, item, torrentHistory) { expandedStatus = it }
            }
            if (index < sorted.lastIndex && !twoPane) {
                HorizontalDivider(thickness = 1.dp, color = Hairline.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
private fun ConnectionProblem(model: LibraryModel, error: Int) {
    SurfaceGroup(
        modifier = Modifier.padding(bottom = 10.dp),
        padding = 14.dp,
        spacing = 12.dp,
    ) {
        InlineBanner(text = stringResource(error), error = error != R.string.server_removed)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val retry = when (error) {
                R.string.server_removed -> R.string.install_server
                R.string.stopped -> R.string.start_server
                else -> R.string.retry
            }
            Action(stringResource(retry), model::reconnect, Modifier.weight(1f), primary = true, compact = true)
            Action(stringResource(R.string.server), { model.navigate(Page.Server) }, Modifier.weight(1f), compact = true)
        }
    }
}

/** One tappable line that says whether the server works and how fast it downloads. */
@Composable
fun ServerStrip(model: LibraryModel, modifier: Modifier = Modifier) {
    val ready = model.api != null && model.connectionError == 0
    val (fill, ink, dot) = when {
        model.connecting -> Triple(Control, Soft, Soft)
        ready -> Triple(OnlineContainer, OnOnlineContainer, Online)
        else -> Triple(DangerContainer, OnDangerContainer, Danger)
    }
    val host = model.api?.baseUrl?.substringAfter("://")
    val networkHost = model.lanUrl?.substringAfter("://")
    val label = when {
        model.connecting -> stringResource(R.string.starting)
        !ready -> stringResource(R.string.stopped)
        networkHost != null -> stringResource(R.string.server_strip_lan, networkHost)
        model.remote.isEmpty() -> stringResource(R.string.server_strip_local)
        else -> stringResource(R.string.server_strip_remote, host.orEmpty())
    }
    val totalSpeed = model.torrents.sumOf { it.downloadSpeed }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .pressable(fill = fill, shape = RoundedCornerShape(12.dp), onClick = { model.navigate(Page.Server) })
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = ink,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (ready && totalSpeed > 0) {
            Text(
                text = "↓ " + speed(totalSpeed),
                color = ink,
                style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
                maxLines = 1,
            )
        } else {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = ink.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    focusOnStart: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .dpadTextField(value.isEmpty())
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink),
        cursorBrush = SolidColor(palette.ring),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        decorationBox = { field ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (LocalIsTv.current) 50.dp else 46.dp)
                    .clip(shape)
                    .background(if (focused) palette.surfaceFill else Control, shape)
                    .drawFocusRing(
                        focused = focused,
                        shape = shape,
                        border = BorderStroke(1.dp, Hairline.copy(alpha = 0.6f)),
                    )
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = if (focused) palette.ring else Soft)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            stringResource(R.string.search_label),
                            color = Soft,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                        )
                    }
                    field()
                }
                if (value.isNotEmpty()) {
                    Tool(stringResource(R.string.close), onClear, Icons.Default.Close, tint = Soft)
                } else {
                    Spacer(Modifier.height(44.dp))
                }
            }
        },
    )
    if (focusOnStart) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

@Composable
private fun CategoryTabs(
    categories: List<String?>,
    counts: Map<String, Int>,
    total: Int,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        HorizontalDivider(
            modifier = Modifier.align(Alignment.BottomStart),
            thickness = 1.dp,
            color = Hairline.copy(alpha = 0.8f),
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(categories, key = { it ?: "__all__" }) { cat ->
                val isSelected = selected == cat
                val count = if (cat == null) total else (counts[cat] ?: 0)
                var focused by remember { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .semantics { this.selected = isSelected }
                        .pressable(
                            shape = RoundedCornerShape(10.dp),
                            role = if (isSelected) FocusRole.Selected else FocusRole.Surface,
                            onFocusChange = { focused = it },
                            onClick = { onSelect(cat) },
                        )
                        .padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.padding(top = 10.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = if (cat == null) stringResource(R.string.all_short) else categoryLabel(cat),
                            color = if (isSelected || focused) Ink else Soft,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isSelected || focused) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        Text(
                            text = count.toString(),
                            color = if (isSelected || focused) colors.primary else Soft.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                            maxLines = 1,
                        )
                    }
                    Box(
                        Modifier
                            .height(3.dp)
                            .width(28.dp)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(if (isSelected) colors.primary else Color.Transparent),
                    )
                }
            }
        }
    }
}

/** Last unfinished position of a torrent on this device. */
internal fun latestUnfinished(history: Map<Int, PlaybackProgress>): PlaybackProgress? =
    history.values.maxByOrNull { it.updatedAt }?.takeIf { !it.completed && it.positionMs > 0 }

@Composable
private fun TorrentRow(
    item: Torrent,
    history: Map<Int, PlaybackProgress>,
    showCover: Boolean,
    selected: Boolean,
    expanded: Boolean,
    showPlay: Boolean,
    preparing: Boolean,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    val wide = LocalWide.current
    val resume = latestUnfinished(history)
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = modifier
                .weight(1f)
                .semantics { this.selected = selected }
                .pressable(
                    fill = if (selected) colors.primaryContainer else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                    role = if (selected) FocusRole.Selected else FocusRole.Surface,
                    onFocusChange = {
                        focused = it
                        if (it) onFocused()
                    },
                    onClick = onClick,
                )
                .padding(horizontal = if (wide) 10.dp else 4.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCover) {
                Cover(
                    item = item,
                    width = if (wide) 44.dp else 40.dp,
                    height = if (wide) 64.dp else 58.dp,
                    corner = 7.dp,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) colors.onPrimaryContainer else Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                StatusLine(item)
                if (resume != null) {
                    ResumeLine(resume)
                }
            }
            if (!showPlay && (focused || selected)) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (focused) palette.ring else colors.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (showPlay) {
            if (expanded) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pressable(
                            fill = Control,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, Hairline),
                            onClick = onClick,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.KeyboardArrowUp, null, Modifier.size(22.dp), tint = Ink)
                }
            } else {
                PlayButton(
                    filled = resume != null,
                    preparing = preparing,
                    enabled = item.stat != 4,
                    label = stringResource(if (resume != null) R.string.resume_short else R.string.watch),
                    onClick = onPlay,
                )
            }
        }
    }
}

@Composable
private fun StatusLine(item: Torrent) {
    val colors = MaterialTheme.colorScheme
    val (status, color) = when {
        item.stat == 1 -> stringResource(R.string.metadata) to colors.primary
        item.stat == 4 -> stringResource(R.string.failed_metadata) to colors.error
        item.stat == 5 -> stringResource(R.string.inactive) to Soft
        item.downloadSpeed > 0 -> ("↓ " + speed(item.downloadSpeed)) to Online
        else -> stringResource(R.string.active) to Online
    }
    val extra = buildList {
        if (item.size > 0) add(formatSize(item.size))
        if (item.category.isNotBlank()) add(categoryLabel(item.category))
    }
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium)) { append(status) }
            for (part in extra) {
                append("  ·  ")
                append(part)
            }
        },
        style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
        color = Soft,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ResumeLine(progress: PlaybackProgress) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LinearProgressIndicator(
            progress = { progress.fraction },
            modifier = Modifier.width(56.dp).height(3.dp).clip(PillShape),
            color = colors.primary,
            trackColor = Control,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        val time = stringResource(R.string.resume_from, DateUtils.formatElapsedTime(progress.positionMs / 1000))
        val episode = episodeLabel(progress.name)
        Text(
            text = if (episode != null) "$episode · $time" else time,
            color = colors.primary,
            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun PlayButton(
    filled: Boolean,
    preparing: Boolean,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val colors = MaterialTheme.colorScheme
    val fill = if (filled) colors.primary else Control
    val ink = if (filled) colors.onPrimary else Ink
    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = label }
            .pressable(
                fill = fill,
                enabled = enabled,
                shape = CircleShape,
                border = if (filled) null else BorderStroke(1.dp, Hairline),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (preparing) {
            CircularProgressIndicator(
                modifier = Modifier.size(size * 0.45f),
                color = ink,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(size * 0.5f), tint = ink)
        }
    }
}

/** Files of a torrent shown in place, starting around the next file to watch. */
@Composable
private fun ExpandedFiles(
    model: LibraryModel,
    item: Torrent,
    history: Map<Int, PlaybackProgress>,
    onLoaded: (Torrent) -> Unit,
) {
    val client = model.api ?: return
    val player = LocalPlayer.current
    var loaded by remember(item.hash, client) { mutableStateOf(item.takeIf { it.files.isNotEmpty() }) }
    var failed by remember(item.hash, client) { mutableStateOf(false) }
    val updateStatus by rememberUpdatedState(onLoaded)
    // The library summary has no file lists. Expanding a row opens the torrent like its page does.
    LaunchedEffect(item.hash, client) {
        while (loaded?.files.isNullOrEmpty() && !failed) {
            try {
                val next = client.get(item.hash)
                loaded = next
                updateStatus(next)
                if (next.files.isEmpty() && (next.stat == 4 || next.error != null)) failed = true
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                failed = true
            }
            if (loaded?.files.isNullOrEmpty() && !failed) delay(1_500)
        }
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, bottom = 10.dp)
            .clip(shape)
            .background(CardSurface)
            .border(1.dp, Hairline.copy(alpha = 0.8f), shape)
            .padding(6.dp),
    ) {
        val full = loaded
        val media = remember(full) { full?.let { mediaFiles(it.files) }.orEmpty() }
        when {
            failed -> Caption(
                stringResource(R.string.failed_metadata),
                Modifier.padding(10.dp),
                color = MaterialTheme.colorScheme.error,
            )
            full == null || full.files.isEmpty() -> Column(
                Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Caption(stringResource(R.string.loading_files))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(PillShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Control,
                )
            }
            media.isEmpty() -> Caption(stringResource(R.string.no_media), Modifier.padding(10.dp))
            else -> {
                val target = remember(full, history) { nextTarget(full.files, history) }
                val index = media.indexOf(target?.file).coerceAtLeast(0)
                val first = (index - 1).coerceIn(0, (media.size - 4).coerceAtLeast(0))
                for (file in media.subList(first, (first + 4).coerceAtMost(media.size))) {
                    FileLine(
                        name = file.name,
                        size = formatSize(file.length),
                        progress = history[file.id],
                        current = file == target?.file,
                        onClick = { player.play(item.hash, file, resumePosition(file, history, emptyMap())) },
                    )
                }
            }
        }
        if (full != null && !failed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .pressable(shape = RoundedCornerShape(10.dp), onClick = { model.select(full) })
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.all_files, full.files.size),
                    color = Soft,
                    style = MaterialTheme.typography.labelLarge,
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = Soft,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun FileLine(
    name: String,
    size: String,
    progress: PlaybackProgress?,
    current: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val watched = progress?.completed == true
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pressable(shape = RoundedCornerShape(10.dp), onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(if (current) colors.primary else Control),
            contentAlignment = Alignment.Center,
        ) {
            val tint = when {
                current -> colors.onPrimary
                watched -> Online
                else -> Ink
            }
            Icon(
                if (watched && !current) Icons.Default.Check else Icons.Default.PlayArrow,
                contentDescription = if (watched) stringResource(R.string.watched) else null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = name,
            modifier = Modifier.weight(1f),
            color = if (watched && !current) Soft else Ink,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val trailing = if (progress != null && !watched && progress.positionMs > 0) {
            DateUtils.formatElapsedTime(progress.positionMs / 1000)
        } else {
            size
        }
        Text(
            text = trailing,
            color = if (current) colors.primary else Soft,
            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
            maxLines = 1,
        )
    }
}

@Composable
private fun EmptyLibrary(add: () -> Unit, pickFile: () -> Unit, isTv: Boolean, focusTrigger: Int = 0) {
    val focus = remember { FocusRequester() }
    val wide = LocalWide.current
    val inputModeManager = LocalInputModeManager.current
    val keyboardNav = isTv || inputModeManager.inputMode == InputMode.Keyboard
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(if (wide) 256.dp else 216.dp, if (wide) 172.dp else 146.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Accent.copy(alpha = 0.16f), Color.Transparent),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Mascot(if (wide) Modifier.size(216.dp, 144.dp) else Modifier.size(180.dp, 120.dp))
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = stringResource(R.string.first_title),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.headlineMedium,
            color = Ink,
        )
        Text(
            text = stringResource(R.string.first_hint),
            modifier = Modifier
                .widthIn(max = if (wide) 440.dp else 320.dp)
                .padding(top = 8.dp, bottom = 26.dp),
            textAlign = TextAlign.Center,
            color = Soft,
            style = MaterialTheme.typography.bodyLarge,
        )
        val size = if (wide) Modifier else Modifier.widthIn(max = 310.dp).fillMaxWidth()
        val buttons: @Composable () -> Unit = {
            Action(stringResource(R.string.add_link), add, size.focusRequester(focus), primary = true) {
                Icon(Icons.Default.Add, null, Modifier.size(20.dp))
            }
            Action(stringResource(R.string.pick_file), pickFile, size) {
                Glyph(R.drawable.twotone_folder_16)
            }
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { buttons() }
        }
        if (isTv) {
            Spacer(Modifier.height(24.dp))
            Caption(stringResource(R.string.tv_nav_hint))
        }
    }
    LaunchedEffect(focusTrigger, keyboardNav) {
        if (keyboardNav) {
            delay(48)
            runCatching { focus.requestFocus() }
        }
    }
}

@Composable
fun Cover(
    item: Torrent,
    width: Dp = 56.dp,
    height: Dp = 80.dp,
    corner: Dp = 10.dp,
) {
    val fallbackTint = when (item.category) {
        "movie" -> Accent.copy(alpha = 0.8f)
        "tv" -> Online.copy(alpha = 0.85f)
        else -> Soft
    }
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(corner))
            .background(Control),
        contentAlignment = Alignment.Center,
    ) {
        val icon = when (item.category) {
            "tv" -> R.drawable.round_live_tv_24
            "music" -> R.drawable.round_music_note_24
            else -> R.drawable.round_movie_24
        }
        Icon(painterResource(icon), null, Modifier.size(if (width < 50.dp) 20.dp else 26.dp), tint = fallbackTint)
        if (item.poster.startsWith("https://") || item.poster.startsWith("http://")) {
            AsyncImage(
                model = item.poster,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
fun categoryLabel(value: String?): String = when (value) {
    null -> stringResource(R.string.all)
    "" -> stringResource(R.string.none)
    "movie" -> stringResource(R.string.movie)
    "tv" -> stringResource(R.string.tv)
    "music" -> stringResource(R.string.music)
    "other" -> stringResource(R.string.other)
    else -> value
}

@Composable
fun formatSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
fun speed(bytes: Long) = stringResource(R.string.rate, formatSize(bytes))

@Composable
fun Categories(model: LibraryModel) {
    val groups = model.torrents.groupingBy { it.category }.eachCount()
    val categories = (listOf(null, "movie", "tv", "music", "other", "") + groups.keys.sorted()).distinct()
    Form {
        SurfaceGroup(padding = 6.dp) {
            categories.forEachIndexed { index, category ->
                ListButton(
                    label = categoryLabel(category),
                    onClick = {
                        model.query = ""
                        model.category = category
                        model.navigate(Page.Library)
                    },
                    icon = {
                        Glyph(
                            when (category) {
                                null -> R.drawable.round_view_list_24
                                "movie" -> R.drawable.round_movie_24
                                "tv" -> R.drawable.round_live_tv_24
                                "music" -> R.drawable.round_music_note_24
                                else -> R.drawable.twotone_folder_16
                            }
                        )
                    },
                    selected = model.category == category,
                ) {
                    val count = if (category == null) model.torrents.size else (groups[category] ?: 0)
                    StatusPill(text = count.toString())
                }
                if (index < categories.lastIndex) {
                    GroupDivider(inset = 12.dp)
                }
            }
        }
    }
}

