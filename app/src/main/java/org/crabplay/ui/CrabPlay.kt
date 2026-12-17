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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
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
    LaunchedEffect(owner, client, page, hash, model.refreshId) {
        if (client != null && page in listOf(Page.Library, Page.Files)) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.observe(client, page, hash)
            }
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
        val compactSidebar = maxHeight < 620.dp
        val back: () -> Unit = {
            when {
                page == Page.Edit -> model.navigate(Page.Files)
                !wide && returnToPrefs && page in listOf(Page.Updates, Page.Diagnostics) -> {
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
            val listState = rememberLazyListState()
            val gridState = rememberLazyGridState()
            val isPhonePrimary = !wide && page in listOf(Page.Library, Page.Add, Page.Server, Page.Preferences)

            val contentArea: @Composable (Modifier) -> Unit = { areaModifier ->
                Column(
                    areaModifier
                        .padding(horizontal = if (isTv) 32.dp else if (wide) 28.dp else 16.dp)
                        .padding(top = if (isTv) 22.dp else if (wide) 18.dp else 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TopBar(
                        model = model,
                        page = page,
                        wide = wide,
                        isPhonePrimary = isPhonePrimary,
                        searching = searching,
                        onToggleSearch = {
                            if (searching || model.query.isNotEmpty()) {
                                searching = false
                                model.query = ""
                            } else {
                                searching = true
                            }
                        },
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
                    if (model.message != 0) {
                        InlineBanner(
                            text = stringResource(model.message),
                            modifier = Modifier.padding(bottom = 10.dp),
                            onDismiss = { model.message = 0 },
                        )
                    }
                    key(page) {
                        when (page) {
                            Page.Library -> Library(
                                model = model,
                                list = listState,
                                grid = gridState,
                                searching = searching || model.query.isNotEmpty(),
                                closeSearch = { searching = false },
                                pickFile = pickFile,
                                isTv = isTv,
                            )
                            Page.Add, Page.Edit -> ImportScreen(model, pickFile)
                            Page.Categories -> Categories(model)
                            Page.Files -> model.selected?.let { Files(model, it, isTv) }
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
                                menuFocus.requestFocus()
                                true
                            } else {
                                false
                            }
                        },
                ) {
                    SidebarNavigation(
                        model = model,
                        menuFocus = menuFocus,
                        compact = compactSidebar,
                        playlist = { playlist = true },
                        exit = requestExit,
                    )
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

@Composable
private fun TopBar(
    model: LibraryModel,
    page: Page,
    wide: Boolean,
    isPhonePrimary: Boolean,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    onBack: () -> Unit,
    onExit: () -> Unit,
) {
    val client = model.api
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = if (wide) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!wide && page == Page.Library) {
            Brand(compact = true)
            Spacer(Modifier.weight(1f))
        } else {
            if (!isPhonePrimary && page != Page.Library) {
                Tool(stringResource(R.string.back), onBack, Icons.AutoMirrored.Filled.ArrowBack)
            }
            Heading(
                text = stringResource(page.title()),
                modifier = Modifier.weight(1f).padding(start = if (isPhonePrimary || page == Page.Library) 2.dp else 4.dp),
            )
        }

        if (page == Page.Library) {
            if (model.torrents.isNotEmpty()) {
                Tool(
                    label = stringResource(R.string.search),
                    onClick = onToggleSearch,
                    icon = Icons.Default.Search,
                    active = searching || model.query.isNotEmpty(),
                )
                Tool(
                    label = stringResource(if (model.alphabetical) R.string.sort_date else R.string.sort_title),
                    onClick = model::toggleOrder,
                    icon = R.drawable.round_sort_24,
                    active = model.alphabetical,
                )
            }
            Tool(
                label = stringResource(R.string.refresh),
                onClick = if (client == null) model::reconnect else model::refresh,
                icon = Icons.Default.Refresh,
            )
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
private fun PhoneBottomBar(
    model: LibraryModel,
    onSelect: (Page) -> Unit,
) {
    val ready = model.api != null && model.connectionError == 0
    val statusDot = when {
        model.connecting -> Soft
        ready -> Online
        else -> Danger
    }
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
                dotColor = statusDot,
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
            Box {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides fg,
                ) {
                    icon()
                }
                if (dotColor != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Panel)
                            .padding(1.5.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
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
private fun Brand(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Mascot(if (compact) Modifier.size(42.dp, 28.dp) else Modifier.size(48.dp, 32.dp))
        Spacer(Modifier.width(7.dp))
        val size = if (compact) 20.sp else 22.sp
        Text("Crab", color = Accent, fontSize = size, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp)
        Text("Play", color = Ink, fontSize = size, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
    }
}

@Composable
private fun SidebarNavigation(
    model: LibraryModel,
    menuFocus: FocusRequester,
    compact: Boolean,
    playlist: () -> Unit,
    exit: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val dense = compact

    fun go(page: Page) {
        model.navigate(page)
    }

    Column(
        Modifier
            .width(if (isTv) 256.dp else 244.dp)
            .fillMaxHeight()
            .background(Panel)
            .padding(horizontal = 14.dp, vertical = if (dense) 12.dp else 18.dp),
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 4.dp),
        ) {
            Row(Modifier.padding(start = 10.dp, top = 4.dp, bottom = if (dense) 10.dp else 16.dp)) {
                Brand()
            }
            Action(
                label = stringResource(R.string.add),
                onClick = { go(Page.Add) },
                modifier = Modifier.fillMaxWidth().focusRequester(menuFocus),
                primary = true,
            ) { Icon(Icons.Default.Add, null, Modifier.size(20.dp)) }

            Spacer(Modifier.height(if (dense) 6.dp else 10.dp))
            if (!dense) {
                SidebarSectionLabel(R.string.nav_library_section)
            }
            ListButton(
                label = stringResource(R.string.library),
                onClick = { go(Page.Library) },
                icon = { Glyph(R.drawable.round_view_list_24) },
                selected = model.page in listOf(Page.Library, Page.Files, Page.Edit),
                compact = dense,
            ) {
                if (model.torrents.isNotEmpty()) {
                    StatusPill(
                        text = model.torrents.size.toString(),
                        color = if (model.page == Page.Library) MaterialTheme.colorScheme.onPrimaryContainer else Soft,
                        containerColor = if (model.page == Page.Library) Accent.copy(alpha = 0.2f) else Control,
                    )
                }
            }
            ListButton(
                label = stringResource(R.string.categories),
                onClick = { go(Page.Categories) },
                icon = { Glyph(R.drawable.round_filter_list_24) },
                selected = model.page == Page.Categories,
                compact = dense,
            )
            if (model.api != null) {
                ListButton(
                    label = stringResource(R.string.playlist),
                    onClick = playlist,
                    icon = { Glyph(R.drawable.ic_outline_playlist_play) },
                    compact = dense,
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = if (dense) 4.dp else 8.dp, horizontal = 8.dp),
                color = Hairline.copy(alpha = 0.65f),
            )
            if (!dense) {
                SidebarSectionLabel(R.string.nav_system_section)
            }
            ListButton(
                label = stringResource(R.string.page_diagnostics),
                onClick = { go(Page.Diagnostics) },
                icon = { Glyph(R.drawable.player_chart) },
                selected = model.page == Page.Diagnostics,
                compact = dense,
            )
            ListButton(
                label = stringResource(R.string.page_updates),
                onClick = { go(Page.Updates) },
                icon = { Icon(Icons.Default.Refresh, null, Modifier.size(22.dp)) },
                selected = model.page == Page.Updates,
                compact = dense,
            )
            ListButton(
                label = stringResource(R.string.preferences),
                onClick = { go(Page.Preferences) },
                icon = { Icon(Icons.Default.Settings, null, Modifier.size(22.dp)) },
                selected = model.page == Page.Preferences,
                compact = dense,
            )
            ListButton(
                label = stringResource(R.string.exit),
                onClick = exit,
                icon = { Glyph(R.drawable.ic_outline_exit_to_app) },
                compact = dense,
            )
        }
        Spacer(Modifier.height(8.dp))
        ServerStatusCard(model = model, selected = model.page == Page.Server) { go(Page.Server) }
    }
}

@Composable
private fun SidebarSectionLabel(resId: Int) {
    Text(
        text = stringResource(resId).uppercase(),
        modifier = Modifier.padding(start = 14.dp, top = 4.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Soft.copy(alpha = 0.8f),
        letterSpacing = 0.8.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
fun Glyph(icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(22.dp))
}

@Composable
private fun ServerStatusCard(model: LibraryModel, selected: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ready = model.api != null && model.connectionError == 0
    val dot = when {
        model.connecting -> Soft
        ready -> Online
        else -> Danger
    }
    val address = model.api?.baseUrl?.substringAfter("://")
    val subtitle = address ?: stringResource(if (model.connecting) R.string.starting else R.string.stopped)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .pressable(
                fill = if (selected) colors.primaryContainer else CardSurface,
                border = BorderStroke(1.dp, if (selected) colors.primary.copy(alpha = 0.5f) else Hairline.copy(alpha = 0.7f)),
                onClick = click,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dot.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = if (!ready || model.version.isBlank()) stringResource(R.string.server) else model.version,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) colors.onPrimaryContainer else Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
                color = Soft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
