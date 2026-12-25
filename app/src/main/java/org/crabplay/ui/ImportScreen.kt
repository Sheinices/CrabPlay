package org.crabplay.ui

import android.content.ClipboardManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.crabplay.DetectedLink
import org.crabplay.ImportDraft
import org.crabplay.LibraryModel
import org.crabplay.detectLink
import org.crabplay.guessCategory
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.CrabApi
import org.crabplay.api.SearchResult
import java.io.IOException

@Composable
fun ImportScreen(model: LibraryModel, pickFile: () -> Unit) {
    val draft = model.draft
    val editing = model.page == Page.Edit
    val api = model.api
    val settings = model.settings
    val readOnly = settings?.canEditLibrary == false
    val enabled = !readOnly && !model.busy
    val ready = api != null && !model.connecting && enabled
    val canSubmit = if (editing) {
        model.selected != null
    } else {
        draft.uri != null || draft.link.isNotBlank()
    }
    val focus = LocalFocusManager.current
    var expanded by rememberSaveable(editing) {
        mutableStateOf(draft.title.isNotBlank() || draft.category.isNotBlank() || draft.poster.isNotBlank())
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    val sources = remember(settings) {
        buildList<Index> {
            if (settings?.enableRutorSearch == true) {
                add(Index.RuTor)
            }
            if (settings?.enableTorznabSearch == true && settings.hasTorznabSources) {
                add(Index.Torznab)
            }
        }
    }

    Form {
        if (model.remote.isNotEmpty()) {
            InlineBanner(text = stringResource(R.string.import_remote, model.remote))
        }
        if (readOnly) {
            InlineBanner(text = stringResource(R.string.import_read_only), error = true)
        }
        if (!editing) {
            if (ready && draft.uri == null && draft.link.isBlank()) {
                ClipboardSuggestion(model)
            }
            SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
                ImportSource(model, enabled, pickFile)
            }
            if (sources.isNotEmpty() && ready) {
                SurfaceGroup(padding = 4.dp) {
                    SettingRow(
                        label = stringResource(R.string.sources),
                        subtitle = sources.joinToString(" + ") { it.name },
                        onClick = {
                            focus.clearFocus()
                            searching = true
                        },
                        icon = { Icon(Icons.Default.Search, null, Modifier.size(20.dp)) },
                    )
                }
            }
            SurfaceGroup(padding = 4.dp) {
                ListButton(
                    label = stringResource(R.string.optional),
                    onClick = { expanded = !expanded },
                    icon = {
                        val icon = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
                        Icon(icon, null)
                    },
                )
                if (expanded) {
                    GroupDivider(inset = 12.dp)
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MetadataFields(model, enabled)
                    }
                }
            }
        } else {
            SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
                MetadataFields(model, enabled)
            }
        }

        if (api == null && !model.connecting) {
            SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
                if (model.connectionError != 0) {
                    InlineBanner(text = stringResource(model.connectionError), error = true)
                }
                Action(stringResource(R.string.retry), model::reconnect, Modifier.fillMaxWidth())
            }
        }

        if (editing) {
            Action(
                label = stringResource(R.string.save),
                onClick = {
                    focus.clearFocus()
                    model.submit(model.draft)
                },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = ready && canSubmit,
                leading = { Icon(Icons.Default.Check, null, Modifier.size(20.dp)) },
            )
        } else {
            val wide = LocalWide.current
            val watch: @Composable (Modifier) -> Unit = { modifier ->
                Action(
                    label = stringResource(R.string.add_and_watch),
                    onClick = {
                        focus.clearFocus()
                        model.submit(model.draft, watch = true)
                    },
                    modifier = modifier,
                    primary = true,
                    enabled = ready && canSubmit,
                    leading = { Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)) },
                )
            }
            val addOnly: @Composable (Modifier) -> Unit = { modifier ->
                Action(
                    label = stringResource(if (wide) R.string.add else R.string.add_only),
                    onClick = {
                        focus.clearFocus()
                        model.submit(model.draft)
                    },
                    modifier = modifier,
                    enabled = ready && canSubmit,
                    leading = { Icon(Icons.Default.Add, null, Modifier.size(20.dp)) },
                )
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    watch(Modifier.weight(1.4f))
                    addOnly(Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    watch(Modifier.fillMaxWidth())
                    addOnly(Modifier.fillMaxWidth())
                }
            }
        }
    }

    if (searching && api != null && ready && !editing && sources.isNotEmpty()) {
        SearchDialog(api, sources, dismiss = { searching = false }) { result ->
            model.draft = draft.copy(
                link = result.link,
                uri = null,
                title = draft.title.ifBlank { result.title },
                category = draft.category.ifBlank { result.category.normalizedCategory() },
            )
            expanded = true
            searching = false
        }
    }
}

@Composable
private fun ImportSource(model: LibraryModel, enabled: Boolean, pickFile: () -> Unit) {
    val context = LocalContext.current
    val draft = model.draft
    val uri = draft.uri
    if (uri == null) {
        OutlinedTextField(
            value = draft.link,
            onValueChange = { model.draft = model.draft.copy(link = it) },
            modifier = Modifier.fillMaxWidth().dpadTextField(draft.link.isEmpty()),
            label = { Text(stringResource(R.string.link)) },
            placeholder = { Text(stringResource(R.string.link_hint)) },
            trailingIcon = {
                if (draft.link.isNotEmpty() && enabled) {
                    Tool(
                        label = stringResource(R.string.import_clear),
                        onClick = { model.draft = model.draft.copy(link = "") },
                        icon = Icons.Default.Close,
                    )
                }
            },
            enabled = enabled,
            shape = Corners,
            colors = appTextFieldColors(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        )
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners)
                .background(Control)
                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Glyph(R.drawable.twotone_folder_16)
            Text(
                text = fileDisplayName(uri),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (enabled) {
                Tool(
                    label = stringResource(R.string.import_clear),
                    onClick = { model.draft = model.draft.copy(uri = null) },
                    icon = Icons.Default.Close,
                )
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action(
            label = stringResource(R.string.paste),
            onClick = {
                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val text = (item?.text ?: item?.uri)?.toString().orEmpty().trim()
                if (text.isBlank()) {
                    model.message = R.string.clipboard_empty
                } else {
                    model.message = 0
                    model.draft = model.draft.copy(link = text, uri = null)
                }
            },
            modifier = Modifier.weight(1f),
            enabled = enabled,
        ) { Glyph(R.drawable.ic_outline_content_copy) }
        Action(
            label = stringResource(R.string.pick_file),
            onClick = pickFile,
            modifier = Modifier.weight(1.2f),
            enabled = enabled,
        ) { Glyph(R.drawable.twotone_folder_16) }
    }
    Caption(stringResource(R.string.input_hint))
}

@Composable
private fun fileDisplayName(uri: Uri): String {
    val resolver = LocalContext.current.contentResolver
    val name by produceState<String?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
                resolver.query(uri, columns, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                // Some document providers allow reading the stream but do not expose a name.
                null
            }
        }
    }
    return name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.file_chosen)
}

@Composable
private fun MetadataFields(model: LibraryModel, enabled: Boolean) {
    val draft = model.draft
    OutlinedTextField(
        value = draft.title,
        onValueChange = { model.draft = model.draft.copy(title = it) },
        modifier = Modifier.fillMaxWidth().dpadTextField(draft.title.isEmpty()),
        enabled = enabled,
        label = { Text(stringResource(R.string.name)) },
        shape = Corners,
        colors = appTextFieldColors(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    )

    val presets = listOf(
        "" to R.string.none,
        "movie" to R.string.movie,
        "tv" to R.string.tv,
        "music" to R.string.music,
        "other" to R.string.other,
    )
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(presets, key = { it.first }) { (value, labelRes) ->
            val selected = draft.category == value
            val colors = MaterialTheme.colorScheme
            Box(
                modifier = Modifier
                    .semantics { this.selected = selected }
                    .pressable(
                        fill = if (selected) colors.primaryContainer else Control,
                        enabled = enabled,
                        shape = PillShape,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primary.copy(alpha = 0.65f) else Hairline.copy(alpha = 0.7f),
                        ),
                        onClick = { model.draft = model.draft.copy(category = value) },
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(labelRes),
                    color = if (selected) colors.onPrimaryContainer else Ink,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }

    OutlinedTextField(
        value = draft.category,
        onValueChange = { model.draft = model.draft.copy(category = it) },
        modifier = Modifier.fillMaxWidth().dpadTextField(draft.category.isEmpty()),
        enabled = enabled,
        label = { Text(stringResource(R.string.category)) },
        shape = Corners,
        colors = appTextFieldColors(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = draft.poster,
            onValueChange = { model.draft = model.draft.copy(poster = it) },
            modifier = Modifier.weight(1f).dpadTextField(draft.poster.isEmpty()),
            enabled = enabled,
            label = { Text(stringResource(R.string.poster)) },
            shape = Corners,
            colors = appTextFieldColors(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        )
        if (draft.poster.startsWith("https://") || draft.poster.startsWith("http://")) {
            Box(
                modifier = Modifier
                    .size(44.dp, 60.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Control),
            ) {
                AsyncImage(
                    model = draft.poster,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}

private fun String.normalizedCategory(): String = when {
    contains("movie", ignoreCase = true) -> "movie"
    contains("series", ignoreCase = true) || equals("tvshow", ignoreCase = true) -> "tv"
    else -> lowercase()
}

private enum class Index { RuTor, Torznab }

@Composable
private fun SearchDialog(
    api: CrabApi,
    sources: List<Index>,
    dismiss: () -> Unit,
    select: (SearchResult) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var revision by rememberSaveable { mutableIntStateOf(0) }
    var sortBySeeds by rememberSaveable { mutableStateOf(false) }
    val responses = remember(api, submitted, revision) {
        mutableStateMapOf<Index, List<SearchResult>?>()
    }

    // Keep an available index usable even when another tracker is slow or unreachable.
    if (submitted.isNotBlank()) {
        for (index in sources) {
            LaunchedEffect(api, index, submitted, revision) {
                responses[index] = try {
                    api.search(submitted, torznab = index == Index.Torznab)
                } catch (_: IOException) {
                    null
                }
            }
        }
    }

    val pending = submitted.isNotBlank() && sources.any { it !in responses }
    val failed = sources.filter { it in responses && responses[it] == null }
    val hits = sources.flatMap { responses[it].orEmpty() }.distinctBy { it.link }
    val results = if (sortBySeeds) hits.sortedByDescending { it.seeds } else hits
    val tooLong = query.trim().toByteArray().size > 1024

    Dialog(onDismissRequest = dismiss) {
        val keyboard = LocalSoftwareKeyboardController.current
        val search = {
            if (query.isNotBlank() && !tooLong) {
                keyboard?.hide()
                submitted = query.trim()
                revision += 1
            }
        }

        Surface(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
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
                        text = sources.joinToString(" + ") { it.name },
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Tool(stringResource(R.string.close), dismiss, Icons.Default.Close)
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        submitted = ""
                    },
                    modifier = Modifier.fillMaxWidth().dpadTextField(query.isEmpty()),
                    label = { Text(stringResource(R.string.search)) },
                    placeholder = { Text(stringResource(R.string.import_query), maxLines = 1) },
                    singleLine = true,
                    isError = tooLong,
                    shape = Corners,
                    colors = appTextFieldColors(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    trailingIcon = {
                        Tool(stringResource(R.string.search), search, Icons.Default.Search)
                    },
                )

                if (tooLong) {
                    InlineBanner(text = stringResource(R.string.import_query_too_long), error = true)
                }
                if (pending) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(PillShape),
                        color = Accent,
                        trackColor = Control,
                        strokeCap = StrokeCap.Round,
                    )
                }
                if (failed.isNotEmpty()) {
                    InlineBanner(text = stringResource(R.string.import_search_failed, failed.joinToString()), error = true)
                }
                if (submitted.isNotBlank() && !pending && failed.isEmpty() && results.isEmpty()) {
                    Caption(stringResource(R.string.no_results))
                }
                if (results.isNotEmpty()) {
                    val order = if (sortBySeeds) R.string.import_sort_seeds else R.string.import_sort_default
                    val nextOrder = if (sortBySeeds) R.string.import_sort_default else R.string.import_sort_seeds
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Caption(stringResource(order), Modifier.weight(1f))
                        Tool(
                            label = stringResource(nextOrder),
                            onClick = { sortBySeeds = !sortBySeeds },
                            icon = R.drawable.round_sort_24,
                            active = sortBySeeds,
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(results, key = { it.link }) { item ->
                            SearchHit(item, onClick = { select(item) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHit(item: SearchResult, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .pressable(
                fill = CardSurface,
                shape = Corners,
                border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f)),
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.tracker.isNotBlank()) {
                StatusPill(text = item.tracker)
            }
            if (item.size.isNotBlank()) {
                StatusPill(text = item.size)
            }
            StatusPill(
                text = stringResource(R.string.seeds, item.seeds),
                color = if (item.seeds > 0) OnOnlineContainer else Soft,
                containerColor = if (item.seeds > 0) OnlineContainer else Control,
            )
        }
    }
}

/** Offers the torrent link the user just copied, so adding it takes one tap. */
@Composable
private fun ClipboardSuggestion(model: LibraryModel) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val found by produceState<DetectedLink?>(null) {
        value = try {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            (item?.text ?: item?.uri)?.toString()?.let(::detectLink)
        } catch (_: SecurityException) {
            null
        }
    }
    val link = found ?: return
    val existing = link.hash?.let { hash -> model.torrents.firstOrNull { it.hash.equals(hash, ignoreCase = true) } }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.primaryContainer)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Glyph(R.drawable.ic_outline_content_copy)
            Text(
                text = stringResource(if (existing != null) R.string.clip_in_library else R.string.clip_found),
                color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(
            text = existing?.displayTitle ?: link.name ?: link.link,
            modifier = Modifier.padding(top = 4.dp),
            color = Ink,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (existing == null && link.name != null) {
            Text(
                text = link.link,
                color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (existing != null) {
                Action(
                    label = stringResource(R.string.open),
                    onClick = { model.select(existing) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                    compact = true,
                )
            } else {
                val draft = ImportDraft(link = link.link, category = guessCategory(link.name))
                Action(
                    label = stringResource(R.string.add_and_watch),
                    onClick = { model.submit(draft, watch = true) },
                    modifier = Modifier.weight(1f),
                    primary = true,
                    compact = true,
                    leading = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)) },
                )
                val addOnly = stringResource(R.string.add_only)
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .semantics { contentDescription = addOnly }
                        .pressable(
                            fill = colors.surfaceContainer,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
                            onClick = { model.submit(draft) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(22.dp), tint = colors.onPrimaryContainer)
                }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        androidx.compose.material3.HorizontalDivider(Modifier.weight(1f), color = Hairline)
        Text(stringResource(R.string.or_divider), color = Soft, style = MaterialTheme.typography.labelMedium)
        androidx.compose.material3.HorizontalDivider(Modifier.weight(1f), color = Hairline)
    }
}
