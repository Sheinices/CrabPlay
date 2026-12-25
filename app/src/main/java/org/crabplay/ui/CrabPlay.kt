package org.crabplay.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.crabplay.BuildConfig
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
    val serverForm = if (page == Page.Server && client != null && model.connectionError == 0) {
        model.settings?.let { settings ->
            key(client.baseUrl, settings.admin, settings.smartStart != null) {
                rememberServerForm(settings)
            }
        }
    } else {
        null
    }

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
    val pageContentFocus = remember { FocusRequester() }
    val pageInitialFocus = remember { FocusRequester() }
    var contentFocusTrigger by remember { mutableIntStateOf(0) }
    var exit by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var returnToPrefs by remember { mutableStateOf(false) }
    var settingsSection by rememberSaveable { mutableStateOf(SettingsSection.Playback) }
    var railHasFocus by remember { mutableStateOf(false) }
    var railPinnedOpen by remember { mutableStateOf(false) }

    fun navigate(destination: Page) {
        if (model.busy) return

        fun openPage() {
            returnToPrefs = false
            contentFocusTrigger++
            model.navigate(destination)
        }

        if (serverForm != null && destination != page) {
            serverForm.leave(::openPage)
        } else {
            openPage()
        }
    }

    val requestExit: () -> Unit = {
        if (model.remote.isEmpty() && client != null) {
            exit = true
        } else {
            (context as Activity).finish()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenWidth = maxWidth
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
                    contentFocusTrigger++
                    model.navigate(Page.Preferences)
                }
                page != Page.Library -> navigate(Page.Library)
                else -> {
                    searching = false
                    model.clearFilters()
                }
            }
        }
        val hasFilters = searching || model.category != null || model.query.isNotEmpty()
        val railExpanded = wide && (railHasFocus || railPinnedOpen)
        BackHandler(page != Page.Library || hasFilters) { back() }
        BackHandler(railExpanded) {
            railPinnedOpen = false
            if (!pageContentFocus.tryFocus()) {
                pageInitialFocus.tryFocus()
            }
        }

        PlayTheme(wide = wide, theme = model.theme, isTv = isTv, focusColor = model.focusColor) {
            val player = rememberPlayerController(model)
            val inputModeManager = LocalInputModeManager.current
            LaunchedEffect(client) { player.cancel() }
            LaunchedEffect(model.autoPlay) {
                val pending = model.autoPlay ?: return@LaunchedEffect
                model.autoPlay = null
                val item = model.selected?.takeIf { it.hash == pending }
                    ?: model.torrents.firstOrNull { it.hash == pending }
                if (item != null) player.playNext(item)
            }
            // Move focus directly into newly opened pages when navigating with D-pad or keyboard.
            LaunchedEffect(base, contentFocusTrigger) {
                val keyboardNav = isTv || inputModeManager.inputMode == InputMode.Keyboard
                if (!wide || !keyboardNav) return@LaunchedEffect
                if (base == Page.Library || base == Page.Files) {
                    if (contentFocusTrigger == 0) return@LaunchedEffect
                    delay(120)
                    if (railHasFocus) {
                        pageContentFocus.tryFocus()
                    }
                    return@LaunchedEffect
                }
                delay(32)
                if (!pageInitialFocus.tryFocus() && !pageContentFocus.tryFocus()) {
                    delay(80)
                    if (!pageInitialFocus.tryFocus()) {
                        pageContentFocus.tryFocus()
                    }
                }
            }
            CompositionLocalProvider(
                LocalPlayer provides player,
                LocalPageInitialFocus provides pageInitialFocus,
            ) {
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
                            settingsSection = settingsSection,
                            returnToPrefs = returnToPrefs,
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
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .focusRequester(pageContentFocus)
                                .focusGroup(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            key(if (twoPane) "two-pane" else base) {
                                when (base) {
                                    Page.Library, Page.Files -> if (twoPane) {
                                        TwoPane(
                                            model = model,
                                            listState = listState,
                                            searching = searching,
                                            closeSearch = { searching = false },
                                            pickFile = pickFile,
                                            isTv = isTv,
                                            focusTrigger = contentFocusTrigger,
                                        )
                                    } else if (base == Page.Library) {
                                        Column(Modifier.fillMaxSize()) {
                                            Library(
                                                model = model,
                                                list = listState,
                                                searching = searching || model.query.isNotEmpty(),
                                                closeSearch = { searching = false },
                                                pickFile = pickFile,
                                                isTv = isTv,
                                                focusTrigger = contentFocusTrigger,
                                            )
                                        }
                                    } else {
                                        model.selected?.let { Files(model, it, isTv) }
                                    }
                                    Page.Add, Page.Edit -> ImportScreen(model, pickFile)
                                    Page.Categories -> Categories(model)
                                    Page.Server -> ServerScreen(model, serverForm)
                                    Page.Preferences -> Preferences(
                                        model = model,
                                        section = settingsSection,
                                        onSelectSection = { settingsSection = it },
                                        onOpenPlaylist = if (client != null) ({ playlist = true }) else null,
                                        onOpenSubPage = { destination ->
                                            returnToPrefs = true
                                            contentFocusTrigger++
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
                }

                if (wide) {
                    val collapsedWidth = navRailCollapsedWidthDp(isTv).dp
                    val expandedWidth = navRailExpandedWidthDp(screenWidth.value.toInt(), isTv).dp
                    val scrimAlpha by animateFloatAsState(
                        targetValue = if (railExpanded) 0.34f else 0f,
                        animationSpec = tween(180, easing = FastOutSlowInEasing),
                        label = "railScrimAlpha",
                    )
                    Box(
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
                        Row(Modifier.fillMaxSize()) {
                            Spacer(Modifier.width(collapsedWidth))
                            VerticalDivider(thickness = 1.dp, color = Hairline.copy(alpha = 0.7f))
                            contentArea(Modifier.weight(1f).fillMaxHeight())
                        }
                        if (scrimAlpha > 0.01f) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = scrimAlpha))
                                    .then(
                                        if (railExpanded) {
                                            Modifier.pointerInput(Unit) {
                                                detectTapGestures {
                                                    railPinnedOpen = false
                                                    pageContentFocus.tryFocus()
                                                }
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                        NavRail(
                            model = model,
                            collapsedWidth = collapsedWidth,
                            expandedWidth = expandedWidth,
                            expanded = railExpanded,
                            onFocusChange = { railHasFocus = it },
                            onToggleExpand = if (!isTv) ({ railPinnedOpen = !railPinnedOpen }) else null,
                            onExitRight = {
                                railPinnedOpen = false
                                if (!pageContentFocus.tryFocus()) {
                                    pageInitialFocus.tryFocus()
                                }
                            },
                            menuFocus = menuFocus,
                            modifier = Modifier.align(Alignment.CenterStart),
                        ) { destination ->
                            railPinnedOpen = false
                            searching = false
                            val samePage = destination == page
                            navigate(destination)
                            if (samePage) {
                                if (!pageContentFocus.tryFocus()) {
                                    pageInitialFocus.tryFocus()
                                }
                            }
                        }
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
                                onSelect = ::navigate,
                            )
                        }
                    }
                }

                if (addSheet) {
                    val sheetState = rememberModalBottomSheetState(
                        skipPartiallyExpanded = true,
                        confirmValueChange = { !model.busy },
                    )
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
    focusTrigger: Int = 0,
) {
    var selectionId by remember { mutableIntStateOf(0) }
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
                focusTrigger = focusTrigger,
                onSelect = { item ->
                    selectionId++
                    model.select(item)
                },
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
                    key(selected.hash) { Files(model, selected, isTv, selectionId) }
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
    settingsSection: SettingsSection,
    returnToPrefs: Boolean,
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
        } else if (wide && page == Page.Preferences) {
            TopBarBreadcrumb(
                parent = stringResource(R.string.preferences),
                current = stringResource(settingsSection.titleRes),
            )
        } else if (wide && returnToPrefs && page in listOf(Page.Updates, Page.Diagnostics)) {
            TopBarBreadcrumb(
                parent = stringResource(R.string.preferences),
                current = stringResource(page.title()),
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
private fun TopBarBreadcrumb(parent: String, current: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = parent,
            style = MaterialTheme.typography.labelMedium,
            color = Soft,
            maxLines = 1,
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Soft.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = current,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
                dotColor = if (model.appUpdate != null || model.serverUpdate != null) Accent else null,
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
            .pressable(
                shape = RoundedCornerShape(12.dp),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onClick = onClick,
            )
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

/** Expandable navigation rail for TV and tablets: compact icons at rest, full labels and versions on focus. */
@Composable
private fun NavRail(
    model: LibraryModel,
    collapsedWidth: Dp,
    expandedWidth: Dp,
    expanded: Boolean,
    onFocusChange: (Boolean) -> Unit,
    onToggleExpand: (() -> Unit)?,
    onExitRight: () -> Unit,
    menuFocus: FocusRequester,
    modifier: Modifier = Modifier,
    go: (Page) -> Unit,
) {
    val page = model.page
    val isTv = LocalIsTv.current
    val animatedWidth by animateDpAsState(
        targetValue = if (expanded) expandedWidth else collapsedWidth,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "navRailWidth",
    )
    val expandedAlpha by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (expanded) 160 else 90,
            delayMillis = if (expanded) 40 else 0,
            easing = FastOutSlowInEasing,
        ),
        label = "navRailContentAlpha",
    )
    val showExpanded = animatedWidth >= 136.dp
    val horizontalPad = 10.dp
    val iconSlotWidth = collapsedWidth - horizontalPad * 2

    val versionState = resolveRailVersionState(
        appVersionRaw = BuildConfig.VERSION_NAME,
        serverVersionRaw = model.version,
        localServerModuleVersion = model.serverModule?.versionName,
        remoteAddress = model.remote,
        connected = model.api != null && model.connectionError == 0,
        connecting = model.connecting,
        connectionError = model.connectionError,
        appUpdateRaw = model.appUpdate,
        serverUpdateRaw = model.serverUpdate,
    )
    val librarySubtitle = if (model.torrents.isNotEmpty()) {
        stringResource(R.string.rail_library_count, model.torrents.size)
    } else {
        stringResource(R.string.rail_library_empty)
    }
    val lanHost = model.lanUrl?.substringAfter("://")?.substringBefore(":")
    val serverSubtitle = when (versionState.serverStatus) {
        RailServerStatus.Connected -> when {
            lanHost != null -> stringResource(R.string.rail_server_lan, lanHost)
            versionState.remote -> model.api?.baseUrl?.substringAfter("://")?.substringBefore("/")
                ?: stringResource(R.string.server_remote_short)
            else -> stringResource(R.string.server_local_short)
        }
        RailServerStatus.Connecting -> stringResource(R.string.starting)
        RailServerStatus.Stopped -> stringResource(R.string.inactive)
        RailServerStatus.NotInstalled -> stringResource(R.string.version_server_missing)
        RailServerStatus.Offline -> stringResource(R.string.version_server_offline)
    }

    Row(
        modifier = modifier
            .width(animatedWidth)
            .fillMaxHeight()
            .shadow(if (expanded) 14.dp else 0.dp)
            .background(Panel)
            .clipToBounds()
            .onFocusChanged { onFocusChange(it.hasFocus) }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                    onExitRight()
                    true
                } else {
                    false
                }
            }
            .focusGroup(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            val compactHeight = maxHeight < 580.dp
            val tightHeight = maxHeight < 500.dp
            val railVerticalPad = when {
                tightHeight -> 10.dp
                compactHeight -> 12.dp
                else -> 14.dp
            }
            val sectionGap = if (tightHeight) 6.dp else 8.dp
            val itemGap = if (compactHeight) 4.dp else 6.dp
            val itemVerticalPad = when {
                tightHeight -> 8.dp
                compactHeight -> 9.dp
                else -> 11.dp
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPad, vertical = railVerticalPad),
                verticalArrangement = Arrangement.spacedBy(sectionGap),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (tightHeight) 2.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.width(iconSlotWidth),
                        contentAlignment = Alignment.Center,
                    ) {
                        Mascot(Modifier.size(if (tightHeight) 38.dp else 42.dp, if (tightHeight) 26.dp else 28.dp))
                    }
                    if (showExpanded) {
                        Text(
                            text = stringResource(R.string.app_name),
                            modifier = Modifier
                                .weight(1f)
                                .alpha(expandedAlpha),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onToggleExpand != null) {
                            RailToggleButton(
                                expanded = true,
                                onClick = onToggleExpand,
                                modifier = Modifier.alpha(expandedAlpha),
                            )
                        }
                    }
                }
                if (onToggleExpand != null && !showExpanded) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        RailToggleButton(expanded = false, onClick = onToggleExpand)
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(itemGap),
                ) {
                    RailItem(
                        label = stringResource(R.string.library),
                        subtitle = librarySubtitle,
                        selected = page in listOf(Page.Library, Page.Files, Page.Edit, Page.Categories),
                        expanded = showExpanded,
                        expandedAlpha = expandedAlpha,
                        iconSlotWidth = iconSlotWidth,
                        verticalPadding = itemVerticalPad,
                        modifier = Modifier.focusRequester(menuFocus),
                        onClick = { go(Page.Library) },
                    ) { Glyph(R.drawable.round_view_list_24) }
                    RailItem(
                        label = stringResource(R.string.add),
                        subtitle = stringResource(R.string.rail_add_subtitle),
                        selected = page == Page.Add,
                        expanded = showExpanded,
                        expandedAlpha = expandedAlpha,
                        iconSlotWidth = iconSlotWidth,
                        verticalPadding = itemVerticalPad,
                        onClick = { go(Page.Add) },
                    ) { Icon(Icons.Default.Add, null, Modifier.size(24.dp)) }
                    RailItem(
                        label = stringResource(R.string.server),
                        subtitle = serverSubtitle,
                        selected = page == Page.Server,
                        expanded = showExpanded,
                        expandedAlpha = expandedAlpha,
                        iconSlotWidth = iconSlotWidth,
                        dotColor = serverDot(model),
                        verticalPadding = itemVerticalPad,
                        onClick = { go(Page.Server) },
                    ) { Glyph(R.drawable.round_live_tv_24) }
                    RailItem(
                        label = stringResource(R.string.preferences),
                        subtitle = stringResource(R.string.rail_preferences_subtitle),
                        selected = page in listOf(Page.Preferences, Page.Diagnostics),
                        expanded = showExpanded,
                        expandedAlpha = expandedAlpha,
                        iconSlotWidth = iconSlotWidth,
                        verticalPadding = itemVerticalPad,
                        onClick = { go(Page.Preferences) },
                    ) { Icon(Icons.Default.Settings, null, Modifier.size(23.dp)) }
                }
                RailVersionCard(
                    model = model,
                    state = versionState,
                    selected = page == Page.Updates,
                    expanded = showExpanded,
                    expandedAlpha = expandedAlpha,
                    compact = tightHeight,
                    onClick = { go(Page.Updates) },
                )
            }
        }
        VerticalDivider(
            thickness = 1.dp,
            color = if (expanded) Hairline else Hairline.copy(alpha = 0.7f),
        )
    }
}

@Composable
private fun RailToggleButton(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(if (expanded) R.string.rail_collapse else R.string.rail_expand)
    val icon = if (expanded) {
        Icons.AutoMirrored.Filled.KeyboardArrowLeft
    } else {
        Icons.AutoMirrored.Filled.KeyboardArrowRight
    }
    Box(
        modifier = modifier
            .size(34.dp)
            .pressable(
                fill = Control.copy(alpha = 0.6f),
                shape = CircleShape,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(20.dp), tint = Soft)
    }
}

internal enum class RailServerStatus {
    Connected,
    Connecting,
    Stopped,
    NotInstalled,
    Offline,
}

internal data class RailVersionState(
    val appVersion: String,
    val appUpdate: String?,
    val serverVersion: String?,
    val serverUpdate: String?,
    val serverStatus: RailServerStatus,
    val remote: Boolean,
) {
    val hasUpdate: Boolean get() = appUpdate != null || serverUpdate != null
}

internal fun navRailCollapsedWidthDp(isTv: Boolean): Int = if (isTv) 76 else 72

internal fun navRailExpandedWidthDp(screenWidthDp: Int, isTv: Boolean): Int = when {
    isTv -> 244
    screenWidthDp >= 1040 -> 240
    else -> 228
}

internal fun resolveRailVersionState(
    appVersionRaw: String,
    serverVersionRaw: String,
    localServerModuleVersion: String?,
    remoteAddress: String,
    connected: Boolean,
    connecting: Boolean,
    connectionError: Int,
    appUpdateRaw: String?,
    serverUpdateRaw: String?,
): RailVersionState {
    val remote = remoteAddress.isNotEmpty()
    val resolvedServerRaw = when {
        serverVersionRaw.isNotBlank() -> serverVersionRaw
        !remote -> localServerModuleVersion.orEmpty()
        else -> ""
    }
    val serverVersion = resolvedServerRaw
        .takeIf { it.isNotBlank() }
        ?.let(::formatVersionTag)
        ?.takeUnless { it == "—" }
    val serverStatus = when {
        connecting -> RailServerStatus.Connecting
        connected -> RailServerStatus.Connected
        !remote && localServerModuleVersion.isNullOrBlank() -> RailServerStatus.NotInstalled
        !remote && (connectionError == 0 || connectionError == R.string.stopped) -> RailServerStatus.Stopped
        else -> RailServerStatus.Offline
    }
    return RailVersionState(
        appVersion = formatVersionTag(appVersionRaw),
        appUpdate = appUpdateRaw
            ?.takeIf { it.isNotBlank() }
            ?.let(::formatVersionTag)
            ?.takeUnless { it == "—" },
        serverVersion = serverVersion,
        serverUpdate = serverUpdateRaw
            ?.takeIf { it.isNotBlank() }
            ?.let(::formatVersionTag)
            ?.takeUnless { it == "—" },
        serverStatus = serverStatus,
        remote = remote,
    )
}

@Composable
private fun RailVersionCard(
    model: LibraryModel,
    state: RailVersionState,
    selected: Boolean,
    expanded: Boolean,
    expandedAlpha: Float,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    val dark = LocalDarkTheme.current
    var focused by remember { mutableStateOf(false) }

    val dot = serverDot(model)
    val hasUpdate = state.hasUpdate

    val cardFill = when {
        selected -> colors.primaryContainer
        dark -> CardSurface
        else -> Control.copy(alpha = 0.55f)
    }
    val borderColor = when {
        selected -> colors.primary.copy(alpha = 0.55f)
        hasUpdate -> colors.primary.copy(alpha = 0.5f)
        else -> Hairline.copy(alpha = 0.75f)
    }
    val dividerColor = if (selected) {
        colors.onPrimaryContainer.copy(alpha = 0.18f)
    } else {
        Hairline.copy(alpha = 0.55f)
    }
    val labelColor = when {
        selected -> colors.onPrimaryContainer.copy(alpha = 0.75f)
        focused -> Ink.copy(alpha = 0.78f)
        else -> Soft
    }
    val primaryValueColor = if (selected) colors.onPrimaryContainer else Ink
    val mutedValueColor = when {
        selected -> colors.onPrimaryContainer.copy(alpha = 0.8f)
        focused -> Ink.copy(alpha = 0.82f)
        else -> Soft
    }
    val updateTextColor = if (selected || focused) colors.onPrimaryContainer else colors.primary

    val serverPrimaryText: String
    val serverEmphasized: Boolean
    val serverValueColor: Color
    val serverStatusNote: String?
    val serverStatusNoteColor: Color
    when (state.serverStatus) {
        RailServerStatus.Connected -> {
            serverPrimaryText = state.serverVersion ?: stringResource(R.string.connected)
            serverEmphasized = state.serverVersion != null
            serverValueColor = primaryValueColor
            serverStatusNote = null
            serverStatusNoteColor = labelColor
        }
        RailServerStatus.Connecting -> {
            serverPrimaryText = stringResource(R.string.starting)
            serverEmphasized = false
            serverValueColor = mutedValueColor
            serverStatusNote = null
            serverStatusNoteColor = labelColor
        }
        RailServerStatus.Stopped -> {
            if (state.serverVersion != null) {
                serverPrimaryText = state.serverVersion
                serverEmphasized = true
                serverValueColor = mutedValueColor
                serverStatusNote = stringResource(R.string.inactive)
                serverStatusNoteColor = if (selected) colors.onPrimaryContainer.copy(alpha = 0.8f) else Soft
            } else {
                serverPrimaryText = stringResource(R.string.inactive)
                serverEmphasized = false
                serverValueColor = mutedValueColor
                serverStatusNote = null
                serverStatusNoteColor = labelColor
            }
        }
        RailServerStatus.NotInstalled -> {
            serverPrimaryText = stringResource(R.string.version_server_missing)
            serverEmphasized = false
            serverValueColor = if (selected) colors.onPrimaryContainer else Danger
            serverStatusNote = null
            serverStatusNoteColor = labelColor
        }
        RailServerStatus.Offline -> {
            if (state.serverVersion != null) {
                serverPrimaryText = state.serverVersion
                serverEmphasized = true
                serverValueColor = mutedValueColor
                serverStatusNote = stringResource(R.string.version_server_offline)
                serverStatusNoteColor = if (selected) colors.onPrimaryContainer.copy(alpha = 0.85f) else Danger
            } else {
                serverPrimaryText = stringResource(R.string.version_server_offline)
                serverEmphasized = false
                serverValueColor = if (selected) colors.onPrimaryContainer else Danger
                serverStatusNote = null
                serverStatusNoteColor = labelColor
            }
        }
    }

    val headerPillBg by animateColorAsState(
        targetValue = if (selected || focused) colors.primary else colors.primaryContainer,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "railUpdateHeaderBg",
    )
    val headerPillFg by animateColorAsState(
        targetValue = if (selected || focused) colors.onPrimary else colors.onPrimaryContainer,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "railUpdateHeaderFg",
    )
    val headerPillBorder by animateColorAsState(
        targetValue = if (selected || focused) Color.Transparent else colors.primary.copy(alpha = 0.3f),
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "railUpdateHeaderBorder",
    )
    val quietHeaderFg by animateColorAsState(
        targetValue = when {
            selected -> colors.primary
            focused -> Ink
            else -> Soft
        },
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "railQuietHeaderFg",
    )
    val quietChevronTint by animateColorAsState(
        targetValue = when {
            selected -> colors.primary
            focused -> palette.ring
            else -> Soft
        },
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "railQuietChevronTint",
    )

    val updatesLabel = stringResource(if (hasUpdate) R.string.version_update_action else R.string.page_updates)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                this.selected = selected
                if (!expanded) {
                    this.contentDescription = "$updatesLabel. ${state.appVersion}, $serverPrimaryText"
                }
            }
            .pressable(
                fill = cardFill,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, borderColor),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = { focused = it },
                onClick = onClick,
            ),
    ) {
        if (!expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasUpdate) {
                    Box(
                        modifier = Modifier
                            .clip(PillShape)
                            .background(headerPillBg)
                            .border(1.dp, headerPillBorder, PillShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "↑",
                            color = headerPillFg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = null,
                        tint = quietHeaderFg,
                        modifier = Modifier.size(18.dp),
                    )
                }
                VersionStatusDot(
                    color = dot,
                    halo = state.serverStatus != RailServerStatus.Connecting,
                )
            }
        } else {
            val cardVerticalPad = if (compact) 8.dp else 10.dp
            val blockGap = if (compact) 6.dp else 7.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(expandedAlpha)
                    .padding(horizontal = 11.dp, vertical = cardVerticalPad),
                verticalArrangement = Arrangement.spacedBy(blockGap),
            ) {
                if (hasUpdate) {
                    val pillShape = RoundedCornerShape(8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(pillShape)
                            .background(headerPillBg)
                            .border(1.dp, headerPillBorder, pillShape)
                            .padding(horizontal = 8.dp, vertical = if (compact) 4.dp else 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "↑ ${stringResource(R.string.version_update_action)}",
                            modifier = Modifier.weight(1f),
                            color = headerPillFg,
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = headerPillFg,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.page_updates),
                            modifier = Modifier.weight(1f),
                            color = quietHeaderFg,
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = quietChevronTint,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    HorizontalDivider(thickness = 1.dp, color = dividerColor)
                }

                ExpandedVersionRow(
                    label = stringResource(R.string.version_app_label),
                    value = state.appVersion,
                    valueColor = primaryValueColor,
                    labelColor = labelColor,
                    updateTag = state.appUpdate,
                    updateColor = updateTextColor,
                )

                HorizontalDivider(thickness = 1.dp, color = dividerColor)

                ExpandedVersionRow(
                    label = stringResource(R.string.server),
                    value = serverPrimaryText,
                    valueColor = serverValueColor,
                    labelColor = labelColor,
                    updateTag = state.serverUpdate,
                    updateColor = updateTextColor,
                    statusDot = dot,
                    statusDotHalo = state.serverStatus != RailServerStatus.Connecting,
                    statusNote = serverStatusNote,
                    statusNoteColor = serverStatusNoteColor,
                    emphasizedValue = serverEmphasized,
                )
            }
        }
    }
}

@Composable
private fun ExpandedVersionRow(
    label: String,
    value: String,
    valueColor: Color,
    labelColor: Color,
    updateTag: String?,
    updateColor: Color,
    statusDot: Color? = null,
    statusDotHalo: Boolean = false,
    statusNote: String? = null,
    statusNoteColor: Color = labelColor,
    emphasizedValue: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (statusDot != null) {
                VersionStatusDot(color = statusDot, halo = statusDotHalo)
            }
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                color = labelColor,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                color = valueColor,
                style = if (emphasizedValue) {
                    MaterialTheme.typography.titleSmall.merge(TabularStyle)
                } else {
                    MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp).merge(TabularStyle)
                },
                fontWeight = if (emphasizedValue) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (statusNote != null || updateTag != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (statusNote != null) {
                    Text(
                        text = statusNote,
                        color = statusNoteColor,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (updateTag != null) {
                    Text(
                        text = "↑ $updateTag",
                        color = updateColor,
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.1.sp).merge(TabularStyle),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun VersionStatusDot(color: Color, halo: Boolean) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(if (halo) color.copy(alpha = 0.22f) else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
    }
}

internal fun formatVersionTag(raw: String): String {
    val cleaned = raw.trim().removePrefix("CrabServer").trim()
    if (cleaned.isEmpty()) return "—"
    val stripped = cleaned.removePrefix("v").removePrefix("V")
    return if (stripped.firstOrNull()?.isDigit() == true) "v$stripped" else cleaned
}

@Composable
private fun RailItem(
    label: String,
    subtitle: String,
    selected: Boolean,
    expanded: Boolean,
    expandedAlpha: Float,
    iconSlotWidth: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    verticalPadding: Dp = 10.dp,
    icon: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    var focused by remember { mutableStateOf(false) }
    val ringBg = when {
        focused && selected -> palette.selectedFill
        focused -> palette.surfaceFill
        selected -> colors.primaryContainer
        else -> Panel
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                this.selected = selected
                if (!expanded) {
                    this.contentDescription = "$label. $subtitle"
                }
            }
            .pressable(
                fill = if (selected) colors.primaryContainer else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = { focused = it },
                onClick = onClick,
            )
            .padding(
                top = verticalPadding,
                bottom = verticalPadding,
                end = if (expanded) 10.dp else 0.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(iconSlotWidth),
            contentAlignment = Alignment.Center,
        ) {
            StatusIcon(
                tint = when {
                    selected -> colors.primary
                    focused -> palette.ring
                    else -> Soft
                },
                dotColor = dotColor,
                ring = ringBg,
                icon = icon,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(expandedAlpha),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = label,
                    color = when {
                        selected -> colors.onPrimaryContainer
                        focused -> Ink
                        else -> Soft
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = when {
                        selected -> colors.onPrimaryContainer.copy(alpha = 0.74f)
                        focused -> Ink.copy(alpha = 0.72f)
                        else -> Soft.copy(alpha = 0.85f)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
