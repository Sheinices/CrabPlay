package org.crabplay.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.crabplay.ImportDraft
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.updates.ModuleInstaller
import org.crabplay.updates.UpdatePrompt
import org.crabplay.updates.UpdatesScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrabPlay(model: LibraryModel) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val page = model.page
    val client = model.api
    val hash = model.selected?.hash
    val isTv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK ==
        Configuration.UI_MODE_TYPE_TELEVISION
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (model.page == Page.Add) {
                model.draft = model.draft.copy(link = "", uri = uri)
            } else {
                model.beginImport(ImportDraft(uri = uri))
            }
        }
    }
    val pickFile = {
        try {
            openDocument.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            model.message = R.string.no_handler
        }
    }

    val menuFocus = remember { FocusRequester() }
    var exit by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var returnToPrefs by remember { mutableStateOf(false) }

    val requestExit: () -> Unit = {
        if (model.remote.isEmpty() && client != null) {
            exit = true
        } else {
            (context as Activity).finish()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isTv || (maxWidth >= 800.dp && maxHeight >= 480.dp)
        // Wide screens keep the list and the opened torrent side by side.
        val twoPane = wide && page in listOf(Page.Library, Page.Files)
        // On phones "Add" is a sheet over the library rather than a page of its own.
        val addSheet = !wide && page == Page.Add
        val base = if (addSheet) Page.Library else page

        LaunchedEffect(owner, client, page, hash, model.refreshId) {
            if (client != null && page in listOf(Page.Library, Page.Files)) {
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    model.observe(client, page, hash)
                }
            }
        }
        LaunchedEffect(owner, client, twoPane, page, model.refreshId) {
            if (client != null && twoPane && page == Page.Files) {
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    model.observe(client, Page.Library, null)
                }
            }
        }

        val back: () -> Unit = {
            when {
                page == Page.Edit -> model.navigate(Page.Files)
                returnToPrefs && page in listOf(Page.Updates, Page.Diagnostics) -> {
                    returnToPrefs = false
                    model.navigate(Page.Preferences)
                }
                page != Page.Library -> {
                    returnToPrefs = false
                    model.navigate(Page.Library)
                }
                else -> {
                    searching = false
                    model.clearFilters()
                }
            }
        }
        val hasFilters = searching || model.category != null || model.query.isNotEmpty()
        BackHandler(page != Page.Library || hasFilters) { back() }

        PlayTheme(wide = wide, theme = model.theme, isTv = isTv) {
            val player = rememberPlayerController(model)
            LaunchedEffect(model.autoPlay) {
                val pending = model.autoPlay ?: return@LaunchedEffect
                model.autoPlay = null
                val item = model.selected?.takeIf { it.hash == pending }
                    ?: model.torrents.firstOrNull { it.hash == pending }
                if (item != null) player.playNext(item)
            }
            CompositionLocalProvider(LocalPlayer provides player) {
                val listState = rememberLazyListState()
                val isPhonePrimary = !wide && base in listOf(Page.Library, Page.Server, Page.Preferences)

                val contentArea: @Composable (Modifier) -> Unit = { areaModifier ->
                    Column(
                        areaModifier
                            .padding(horizontal = if (isTv) 32.dp else if (wide) 24.dp else 16.dp)
                            .padding(top = if (isTv) 22.dp else if (wide) 16.dp else 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TopBar(
                            model = model,
                            page = base,
                            wide = wide,
                            isTv = isTv,
                            isPhonePrimary = isPhonePrimary,
                            twoPane = twoPane,
                            searching = searching,
                            onToggleSearch = {
                                if (searching || model.query.isNotEmpty()) {
                                    searching = false
                                    model.query = ""
                                } else {
                                    searching = true
                                }
                            },
                            onPlaylist = if (client != null) ({ playlist = true }) else null,
                            onBack = back,
                            onExit = requestExit,
                        )
                        if (model.busy || model.connecting) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                                    .height(3.dp)
                                    .clip(PillShape),
                                color = Accent,
                                trackColor = Control,
                                strokeCap = StrokeCap.Round,
                            )
                        }
                        if (model.message != 0 && !addSheet) {
                            InlineBanner(
                                text = stringResource(model.message),
                                modifier = Modifier.padding(bottom = 10.dp),
                                onDismiss = { model.message = 0 },
                            )
                        }
                        key(if (twoPane) "two-pane" else base) {
                            when (base) {
                                Page.Library, Page.Files -> if (twoPane) {
                                    TwoPane(model, listState, searching, { searching = false }, pickFile, isTv)
                                } else if (base == Page.Library) {
                                    Library(
                                        model = model,
                                        list = listState,
                                        searching = searching || model.query.isNotEmpty(),
                                        closeSearch = { searching = false },
                                        pickFile = pickFile,
                                        isTv = isTv,
                                    )
                                } else {
                                    model.selected?.let { Files(model, it, isTv) }
                                }
                                Page.Add, Page.Edit -> ImportScreen(model, pickFile)
                                Page.Categories -> Categories(model)
                                Page.Server -> ServerScreen(model)
                                Page.Preferences -> Preferences(
                                    model = model,
                                    onOpenPlaylist = if (client != null) ({ playlist = true }) else null,
                                    onOpenSubPage = { destination ->
                                        returnToPrefs = true
                                        model.navigate(destination)
                                    },
                                    onExit = requestExit,
                                )
                                Page.Updates -> UpdatesScreen { LocalComponents(model, it) }
                                Page.Diagnostics -> org.crabplay.diagnostics.DiagnosticsScreen(model)
                            }
                        }
                    }
                }

                if (wide) {
                    Row(
                        Modifier
                            .fillMaxSize()
                            .background(Night)
                            .safeDrawingPadding()
                            .imePadding()
                            .onPreviewKeyEvent {
                                if (it.key == Key.Menu && it.type == KeyEventType.KeyDown) {
                                    runCatching { menuFocus.requestFocus() }
                                    true
                                } else {
                                    false
                                }
                            },
                    ) {
                        NavRail(model = model, menuFocus = menuFocus) { destination ->
                            returnToPrefs = false
                            searching = false
                            model.navigate(destination)
                        }
                        VerticalDivider(thickness = 1.dp, color = Hairline.copy(alpha = 0.7f))
                        contentArea(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(Night)
                            .safeDrawingPadding()
                            .imePadding(),
                    ) {
                        contentArea(Modifier.weight(1f).fillMaxWidth())
                        if (isPhonePrimary) {
                            PhoneBottomBar(
                                model = model,
                                onSelect = { destination ->
                                    returnToPrefs = false
                                    model.navigate(destination)
                                },
                            )
                        }
                    }
                }

                if (addSheet) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ModalBottomSheet(
                        onDismissRequest = { model.navigate(Page.Library) },
                        sheetState = sheetState,
                        containerColor = Panel,
                        contentColor = Ink,
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            Text(
                                text = stringResource(R.string.add_torrent),
                                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            if (model.message != 0) {
                                InlineBanner(
                                    text = stringResource(model.message),
                                    modifier = Modifier.padding(top = 10.dp),
                                    onDismiss = { model.message = 0 },
                                )
                            }
                            if (model.busy) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp)
                                        .height(3.dp)
                                        .clip(PillShape),
                                    color = Accent,
                                    trackColor = Control,
                                    strokeCap = StrokeCap.Round,
                                )
                            }
                            ImportScreen(model, pickFile)
                        }
                    }
                }

                ModuleInstaller(model)
                UpdatePrompt(model, visible = page == Page.Library && !exit && !playlist && !searching)
                if (playlist && client != null) {
                    Playlist(client.baseUrl) { playlist = false }
                }
                if (exit) {
                    Confirm(
                        title = stringResource(R.string.exit_message),
                        label = stringResource(R.string.exit),
                        dismiss = { exit = false },
                        destructive = true,
                    ) {
                        model.stopLocal()
                        (context as Activity).finish()
                    }
                }
            }
        }
    }
}

@Composable
private fun TwoPane(
    model: LibraryModel,
    listState: androidx.compose.foundation.lazy.LazyListState,
    searching: Boolean,
    closeSearch: () -> Unit,
    pickFile: () -> Unit,
    isTv: Boolean,
) {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(0.42f).fillMaxHeight()) {
            Library(
                model = model,
                list = listState,
                searching = searching || model.query.isNotEmpty(),
                closeSearch = closeSearch,
                pickFile = pickFile,
                isTv = isTv,
                twoPane = true,
            )
        }
        if (model.torrents.isNotEmpty()) {
            VerticalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                thickness = 1.dp,
                color = Hairline.copy(alpha = 0.7f),
            )
            Box(Modifier.weight(0.58f).fillMaxHeight()) {
                val selected = model.selected
                if (selected != null) {
                    key(selected.hash) { Files(model, selected, isTv) }
                } else {
                    EmptyPane(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    model: LibraryModel,
    page: Page,
    wide: Boolean,
    isTv: Boolean,
    isPhonePrimary: Boolean,
    twoPane: Boolean,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    onPlaylist: (() -> Unit)?,
    onBack: () -> Unit,
    onExit: () -> Unit,
) {
    val client = model.api
    val libraryHeader = page == Page.Library || twoPane
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = if (wide) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!libraryHeader && !isPhonePrimary) {
            Tool(stringResource(R.string.back), onBack, Icons.AutoMirrored.Filled.ArrowBack)
        }
        if (libraryHeader) {
            Heading(
                text = stringResource(R.string.library),
                modifier = Modifier.padding(start = 2.dp),
            )
            if (model.torrents.isNotEmpty()) {
                Text(
                    text = model.torrents.size.toString(),
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                    style = MaterialTheme.typography.titleMedium.merge(TabularStyle),
                    color = Soft,
                )
            }
            Spacer(Modifier.weight(1f))
        } else if (page == Page.Files) {
            Spacer(Modifier.weight(1f))
        } else {
            Heading(
                text = stringResource(page.title()),
                modifier = Modifier.weight(1f).padding(start = if (isPhonePrimary) 2.dp else 4.dp),
            )
        }

        if (libraryHeader) {
            if (model.torrents.isNotEmpty()) {
                if (isTv) {
                    Tool(
                        label = stringResource(R.string.search),
                        onClick = onToggleSearch,
                        icon = Icons.Default.Search,
                        active = searching || model.query.isNotEmpty(),
                    )
                }
                Tool(
                    label = stringResource(if (model.alphabetical) R.string.sort_date else R.string.sort_title),
                    onClick = model::toggleOrder,
                    icon = R.drawable.round_sort_24,
                    active = model.alphabetical,
                )
            }
            if (wide) {
                Tool(
                    label = stringResource(R.string.refresh),
                    onClick = if (client == null) model::reconnect else model::refresh,
                    icon = Icons.Default.Refresh,
                )
            } else {
                LibraryMenu(
                    onRefresh = if (client == null) model::reconnect else model::refresh,
                    onPlaylist = onPlaylist,
                )
            }
        } else if (!wide && page == Page.Preferences) {
            Tool(
                label = stringResource(R.string.exit),
                onClick = onExit,
                icon = R.drawable.ic_outline_exit_to_app,
                tint = Soft,
            )
        }
    }
}

@Composable
private fun LibraryMenu(onRefresh: () -> Unit, onPlaylist: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tool(stringResource(R.string.more), { open = true }, Icons.Default.MoreVert)
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = Corners,
            containerColor = Panel,
            border = BorderStroke(1.dp, Hairline),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.refresh), style = MaterialTheme.typography.bodyLarge) },
                leadingIcon = { Icon(Icons.Default.Refresh, null, Modifier.size(20.dp), tint = Soft) },
                onClick = {
                    open = false
                    onRefresh()
                },
            )
            if (onPlaylist != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlist), style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_outline_playlist_play), null, Modifier.size(20.dp), tint = Soft)
                    },
                    onClick = {
                        open = false
                        onPlaylist()
                    },
                )
            }
        }
    }
}

@Composable
private fun PhoneBottomBar(
    model: LibraryModel,
    onSelect: (Page) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 1.dp, color = Hairline.copy(alpha = 0.8f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomTab(
                label = stringResource(R.string.library),
                selected = model.page in listOf(Page.Library, Page.Files, Page.Edit, Page.Categories),
                onClick = { onSelect(Page.Library) },
                modifier = Modifier.weight(1f),
            ) {
                Glyph(R.drawable.round_view_list_24)
            }
            BottomTab(
                label = stringResource(R.string.add),
                selected = model.page == Page.Add,
                onClick = { onSelect(Page.Add) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Add, null, Modifier.size(24.dp))
            }
            BottomTab(
                label = stringResource(R.string.server),
                selected = model.page == Page.Server,
                onClick = { onSelect(Page.Server) },
                modifier = Modifier.weight(1f),
                dotColor = serverDot(model),
            ) {
                Glyph(R.drawable.round_live_tv_24)
            }
            BottomTab(
                label = stringResource(R.string.preferences),
                selected = model.page in listOf(Page.Preferences, Page.Diagnostics, Page.Updates),
                onClick = { onSelect(Page.Preferences) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Settings, null, Modifier.size(23.dp))
            }
        }
    }
}

@Composable
private fun serverDot(model: LibraryModel): Color {
    val ready = model.api != null && model.connectionError == 0
    return when {
        model.connecting -> Soft
        ready -> Online
        else -> Danger
    }
}

@Composable
private fun BottomTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fg = if (selected) colors.primary else Soft
    val pillBg = if (selected) colors.primaryContainer else Color.Transparent
    Column(
        modifier = modifier
            .semantics { this.selected = selected }
            .pressable(shape = RoundedCornerShape(12.dp), onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(PillShape)
                .background(pillBg)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            StatusIcon(fg, dotColor, Panel, icon)
        }
        Text(
            text = label,
            color = if (selected) Ink else Soft,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusIcon(tint: Color, dotColor: Color?, ring: Color, icon: @Composable () -> Unit) {
    Box {
        CompositionLocalProvider(LocalContentColor provides tint) {
            icon()
        }
        if (dotColor != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(ring)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}

/** Narrow navigation for TV and tablets. Labels stay visible, so icons never need guessing. */
@Composable
private fun NavRail(
    model: LibraryModel,
    menuFocus: FocusRequester,
    go: (Page) -> Unit,
) {
    val page = model.page
    Column(
        Modifier
            .width(if (LocalIsTv.current) 96.dp else 88.dp)
            .fillMaxHeight()
            .background(Panel)
            .padding(horizontal = 8.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Mascot(Modifier.padding(bottom = 10.dp).size(54.dp, 36.dp))
        RailItem(
            label = stringResource(R.string.library),
            selected = page in listOf(Page.Library, Page.Files, Page.Edit, Page.Categories),
            modifier = Modifier.focusRequester(menuFocus),
            onClick = { go(Page.Library) },
        ) { Glyph(R.drawable.round_view_list_24) }
        RailItem(
            label = stringResource(R.string.add),
            selected = page == Page.Add,
            onClick = { go(Page.Add) },
        ) { Icon(Icons.Default.Add, null, Modifier.size(24.dp)) }
        Spacer(Modifier.weight(1f))
        RailItem(
            label = stringResource(R.string.server),
            selected = page == Page.Server,
            dotColor = serverDot(model),
            onClick = { go(Page.Server) },
        ) { Glyph(R.drawable.round_live_tv_24) }
        RailItem(
            label = stringResource(R.string.preferences),
            selected = page in listOf(Page.Preferences, Page.Diagnostics, Page.Updates),
            onClick = { go(Page.Preferences) },
        ) { Icon(Icons.Default.Settings, null, Modifier.size(23.dp)) }
    }
}

@Composable
private fun RailItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .pressable(shape = RoundedCornerShape(14.dp), onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(PillShape)
                .background(if (selected) colors.primaryContainer else Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            StatusIcon(if (selected) colors.primary else Soft, dotColor, Panel, icon)
        }
        Text(
            text = label,
            color = if (selected) Ink else Soft,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Page.title() = when (this) {
    Page.Library -> R.string.library
    Page.Add -> R.string.add_torrent
    Page.Edit -> R.string.edit
    Page.Files -> R.string.files
    Page.Categories -> R.string.categories
    Page.Server -> R.string.server
    Page.Preferences -> R.string.preferences
    Page.Updates -> R.string.page_updates
    Page.Diagnostics -> R.string.page_diagnostics
}

@Composable
fun Mascot(modifier: Modifier) {
    Image(
        painter = painterResource(R.drawable.crabplay_mascot),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}

@Composable
fun Glyph(icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(22.dp))
}
