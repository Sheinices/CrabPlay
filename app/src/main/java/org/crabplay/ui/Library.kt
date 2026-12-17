package org.crabplay.ui

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.Torrent

@Composable
fun ColumnScope.Library(
    model: LibraryModel,
    list: LazyListState,
    grid: LazyGridState,
    searching: Boolean,
    closeSearch: () -> Unit,
    pickFile: () -> Unit,
    isTv: Boolean,
) {
    val items = model.torrents
    val error = model.connectionError
    val add = { model.navigate(Page.Add) }
    val wide = LocalWide.current

    if (error != 0 && !model.connecting) {
        SurfaceGroup(
            modifier = Modifier.padding(vertical = 8.dp),
            padding = 16.dp,
            spacing = 14.dp,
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
                Action(stringResource(retry), model::reconnect, Modifier.weight(1f), primary = true)
                Action(stringResource(R.string.server), { model.navigate(Page.Server) }, Modifier.weight(1f))
            }
        }
        if (items.isEmpty()) return
    }
    if (model.api == null) return
    if (items.isEmpty()) {
        if (model.settings?.readOnly == true) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Caption(stringResource(R.string.no_results))
            }
        } else {
            EmptyLibrary(add, pickFile, isTv)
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

    if (searching) {
        val focus = remember { FocusRequester() }
        OutlinedTextField(
            value = query,
            onValueChange = { model.query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .focusRequester(focus),
            singleLine = true,
            shape = Corners,
            placeholder = { Text(stringResource(R.string.search_label)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                Tool(stringResource(R.string.close), {
                    model.query = ""
                    closeSearch()
                }, Icons.Default.Close)
            },
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
    }

    if (availableCategories.size > 1 || category != null) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(availableCategories, key = { it ?: "__all__" }) { cat ->
                val count = if (cat == null) items.size else (counts[cat] ?: 0)
                val selected = category == cat
                CategoryChip(
                    label = categoryLabel(cat),
                    count = count,
                    selected = selected,
                    onClick = { model.category = cat },
                )
            }
        }
    }

    val start = remember { FocusRequester() }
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
    } else if (wide) {
        val target = remember(grid, sorted.size) { grid.firstVisibleItemIndex.coerceAtMost(sorted.lastIndex) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (isTv) 350.dp else 320.dp),
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = grid,
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(sorted, key = { _, it -> it.hash }) { index, item ->
                val focus = if (index == target) Modifier.focusRequester(start) else Modifier
                TorrentCard(
                    item = item,
                    showCover = model.showCovers,
                    wide = true,
                    modifier = focus,
                    onClick = { model.select(item) },
                )
                if (index == target && isTv && !searching) {
                    LaunchedEffect(Unit) { start.requestFocus() }
                }
            }
        }
    } else {
        val target = remember(list, sorted.size) { list.firstVisibleItemIndex.coerceAtMost(sorted.lastIndex) }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = list,
            contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(sorted, key = { _, it -> it.hash }) { index, item ->
                val focus = if (index == target) Modifier.focusRequester(start) else Modifier
                TorrentCard(
                    item = item,
                    showCover = model.showCovers,
                    wide = false,
                    modifier = focus,
                    onClick = { model.select(item) },
                )
                if (index == target && isTv && !searching) {
                    LaunchedEffect(Unit) { start.requestFocus() }
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fill = if (selected) colors.primaryContainer else CardSurface
    val border = if (selected) {
        BorderStroke(1.dp, colors.primary.copy(alpha = 0.65f))
    } else {
        BorderStroke(1.dp, Hairline.copy(alpha = 0.8f))
    }
    Row(
        modifier = Modifier
            .semantics { this.selected = selected }
            .pressable(fill = fill, shape = PillShape, border = border, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.onPrimaryContainer else Ink,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = count.toString(),
            color = if (selected) colors.primary else Soft,
            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
            maxLines = 1,
        )
    }
}

@Composable
private fun TorrentCard(
    item: Torrent,
    showCover: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val statusText: String
    val statusColor: Color
    val statusBg: Color
    val statusDot: Color?
    when {
        item.stat == 1 -> {
            statusText = stringResource(R.string.metadata)
            statusColor = colors.onPrimaryContainer
            statusBg = colors.primaryContainer
            statusDot = colors.primary
        }
        item.stat == 4 -> {
            statusText = stringResource(R.string.failed_metadata)
            statusColor = colors.onErrorContainer
            statusBg = colors.errorContainer
            statusDot = colors.error
        }
        item.stat == 5 -> {
            statusText = stringResource(R.string.inactive)
            statusColor = Soft
            statusBg = Control
            statusDot = null
        }
        item.downloadSpeed > 0 -> {
            statusText = "↓ " + speed(item.downloadSpeed)
            statusColor = OnOnlineContainer
            statusBg = OnlineContainer
            statusDot = Online
        }
        else -> {
            statusText = stringResource(R.string.active)
            statusColor = OnOnlineContainer
            statusBg = OnlineContainer
            statusDot = Online
        }
    }

    val meta = buildList {
        if (item.size > 0) add(formatSize(item.size))
        if (item.category.isNotBlank()) add(categoryLabel(item.category))
        if (item.files.isNotEmpty()) add(stringResource(R.string.files_count, item.files.size))
    }.joinToString("  ·  ")

    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressable(
                fill = CardSurface,
                shape = CardCorners,
                border = BorderStroke(1.dp, Hairline.copy(alpha = 0.75f)),
                scaleOnFocus = wide,
                onClick = onClick,
            )
            .padding(if (wide) 14.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCover) {
            Cover(
                item = item,
                width = if (wide) 72.dp else 56.dp,
                height = if (wide) 104.dp else 80.dp,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = item.displayTitle,
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                    color = Soft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = statusText,
                color = statusColor,
                containerColor = statusBg,
                dotColor = statusDot,
            )
        }
        if (!wide) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Soft.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun EmptyLibrary(add: () -> Unit, pickFile: () -> Unit, isTv: Boolean) {
    val focus = remember { FocusRequester() }
    val wide = LocalWide.current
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
    if (isTv) LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
fun Cover(
    item: Torrent,
    width: Dp = 56.dp,
    height: Dp = 80.dp,
) {
    val fallbackTint = when (item.category) {
        "movie" -> Accent.copy(alpha = 0.8f)
        "tv" -> Online.copy(alpha = 0.85f)
        else -> Soft
    }
    Box(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(10.dp))
            .background(Control),
        contentAlignment = Alignment.Center,
    ) {
        val icon = when (item.category) {
            "tv" -> R.drawable.round_live_tv_24
            "music" -> R.drawable.round_music_note_24
            else -> R.drawable.round_movie_24
        }
        Icon(painterResource(icon), null, Modifier.size(26.dp), tint = fallbackTint)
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
