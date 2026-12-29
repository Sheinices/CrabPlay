package org.crabplay.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.crabplay.BuildConfig
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.diagnostics.DiagnosticsContent
import org.crabplay.server.LanServer
import org.crabplay.server.LanServerDiscovery
import org.crabplay.updates.UpdatesContent
import java.io.IOException

@Composable
internal fun ServerScreen(model: LibraryModel, form: ServerForm?) {
    val local = model.remote.isEmpty()
    val client = model.api
    val busy = model.busy || model.connecting
    var showLocal by rememberSaveable(local) { mutableStateOf(local) }
    var address by rememberSaveable(model.lastRemote, client) { mutableStateOf(model.lastRemote) }
    val active = local == showLocal && (local || address.trim() == model.remote)
    val pending = form?.takeIf { active && it.changed }
    val isTv = LocalIsTv.current
    val optionsFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    var optionsFocused by remember { mutableStateOf(false) }
    var savingFromBar by remember { mutableStateOf(false) }

    fun beforeLeaving(action: () -> Unit) {
        if (pending == null) {
            action()
        } else {
            pending.leave(action)
        }
    }

    LaunchedEffect(pending) {
        if (pending != null) {
            when (model.message) {
                R.string.settings_saved, R.string.options_refreshed -> model.message = 0
            }
        } else if (model.message == R.string.options_not_confirmed) {
            model.message = 0
        }
    }

    // The switches cannot receive focus until the save finishes and Compose enables them again.
    LaunchedEffect(savingFromBar, busy) {
        if (savingFromBar && !busy) {
            savingFromBar = false
            if (pending != null) {
                saveFocus.tryFocus()
            } else if (active && form != null && !optionsFocus.restoreFocusedChild()) {
                optionsFocus.tryFocus()
            }
        }
    }

    val optionsModifier = if (isTv) {
        Modifier
            .focusRequester(optionsFocus)
            .onFocusChanged { optionsFocused = it.hasFocus }
            .onPreviewKeyEvent { event ->
                val right = event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight
                if (right && pending?.valid == true && !busy) {
                    optionsFocus.saveFocusedChild()
                    saveFocus.tryFocus()
                } else {
                    false
                }
            }
            .focusGroup()
    } else {
        Modifier
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Form(Modifier.weight(1f)) {
            ConnectionStatus(model)
            SegmentedRow(
                labels = listOf(stringResource(R.string.local), stringResource(R.string.remote)),
                selectedIndex = if (showLocal) 0 else 1,
                onSelect = { index ->
                    val target = index == 0
                    if (target != showLocal) {
                        beforeLeaving { showLocal = target }
                    }
                },
                enabled = !busy,
                initialFocus = LocalPageInitialFocus.current,
            )
            if (active && client != null) {
                if (form != null) {
                    key(client.baseUrl, form.settings.admin, form.settings.smartStart != null) {
                        ServerOptions(
                            form = form,
                            local = local,
                            busy = busy,
                            onRefresh = model::refreshSettings,
                            onUpdateIndex = model::updateIndex,
                            modifier = optionsModifier,
                        )
                    }
                } else if (!busy) {
                    Action(stringResource(R.string.retry), model::reconnect, Modifier.fillMaxWidth(), primary = true)
                }
            }
            if (showLocal) {
                LocalOptions(model, !busy, ::beforeLeaving)
            } else {
                RemoteConnection(model, address, !busy && pending == null) { address = it }
            }
        }
        if (pending != null) {
            ServerSaveBar(
                form = pending,
                busy = busy,
                showShortcut = isTv && optionsFocused,
                saveFocus = saveFocus,
                optionsFocus = optionsFocus,
                onSave = {
                    val leave = pending.pendingExit
                    pending.dismissPrompt()
                    savingFromBar = isTv && leave == null
                    model.saveSettings(pending.draft, leave ?: {})
                },
            )
        }
    }
}

@Composable
private fun ConnectionStatus(model: LibraryModel) {
    val address = model.api?.baseUrl ?: model.remote
    val network = model.lanUrl
    val error = model.connectionError
    val status = when {
        model.connecting -> R.string.starting
        error != 0 -> error
        model.api != null -> R.string.connected
        else -> R.string.stopped
    }
    val pillColor = when (status) {
        R.string.connected -> OnOnlineContainer
        R.string.starting, R.string.stopped -> Soft
        else -> OnDangerContainer
    }
    val pillBg = when (status) {
        R.string.connected -> OnlineContainer
        R.string.starting, R.string.stopped -> Control
        else -> DangerContainer
    }
    val dotColor = when (status) {
        R.string.connected -> Online
        R.string.starting, R.string.stopped -> Soft
        else -> Danger
    }
    SurfaceGroup(padding = 16.dp, spacing = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = stringResource(status),
                        color = pillColor,
                        containerColor = pillBg,
                        dotColor = dotColor,
                    )
                    StatusPill(
                        text = stringResource(
                            if (model.remote.isEmpty()) R.string.server_local_short else R.string.server_remote_short
                        ),
                    )
                }
                if (model.version.isNotBlank()) {
                    Text(
                        text = model.version,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (network == null && address.isNotBlank()) {
                    Text(
                        text = address,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                        color = Soft,
                        maxLines = 2,
                    )
                }
            }
            if (network == null && address.isNotBlank()) {
                CopyButton(address)
            }
        }
        if (network != null) {
            ConnectionAddress(stringResource(R.string.lan_address), network)
            GroupDivider(inset = 0.dp)
            ConnectionAddress(stringResource(R.string.local_address), address)
        }
    }
}

@Composable
private fun ConnectionAddress(label: String, address: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Caption(label)
            Text(
                text = address,
                style = MaterialTheme.typography.bodyLarge.merge(TabularStyle),
                fontWeight = FontWeight.Medium,
            )
        }
        CopyButton(address, stringResource(R.string.copy_address, label))
    }
}

@Composable
private fun RemoteConnection(
    model: LibraryModel,
    address: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val saved = model.remoteAuth && address.isNotBlank() && address.trim() == model.lastRemote
    var draft by remember(saved, model.api) { mutableStateOf(LoginDraft(saved)) }
    val connectButton = remember { FocusRequester() }
    val tv = LocalIsTv.current

    fun connect() {
        if (!enabled || !draft.valid) return
        focus.clearFocus()
        val input = address.trim()
        val url = (if ("://" in input) input else "http://$input").toHttpUrlOrNull()
        val local = model.api?.baseUrl?.takeIf { model.remote.isEmpty() }?.toHttpUrlOrNull()
        when {
            url == null -> model.message = R.string.invalid_address
            // Connecting to a remote host stops the embedded server after the handshake.
            url.port == local?.port && (url.host in listOf("127.0.0.1", "localhost", "::1") ||
                url.host == model.lanUrl?.toHttpUrlOrNull()?.host) ->
                model.message = R.string.server_self
            else -> model.useRemote(input, draft.login(), draft.reuse)
        }
    }

    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        FindServer(enabled, model.lanUrl) { server ->
            if (server.url != address.trim()) {
                draft = LoginDraft(model.remoteAuth && server.url == model.lastRemote)
                onChange(server.url)
            }
            if (tv) connectButton.requestFocus()
        }
        OutlinedTextField(
            value = address,
            onValueChange = onChange,
            label = { Text(stringResource(R.string.address)) },
            placeholder = { Text("http://192.168.1.10:8090") },
            modifier = Modifier.fillMaxWidth().dpadTextField(address.isEmpty()),
            enabled = enabled,
            shape = Corners,
            colors = appTextFieldColors(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { connect() }),
        )
        Caption(stringResource(R.string.remote_hint))
        LoginFields(draft, enabled)
        if (draft.enabled && !address.trim().startsWith("https://", ignoreCase = true)) {
            InlineBanner(text = stringResource(R.string.http_warning), error = true)
        }
        Action(
            label = stringResource(R.string.connect),
            onClick = ::connect,
            modifier = Modifier.fillMaxWidth().focusRequester(connectButton),
            primary = true,
            enabled = enabled && draft.valid,
        )
    }
}

@Composable
private fun FindServer(enabled: Boolean, localUrl: String?, onSelect: (LanServer) -> Unit) {
    val context = LocalContext.current
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<LanServer>?>(null) }
    var failed by remember { mutableStateOf(false) }

    fun clear() {
        searching = false
        results = null
        failed = false
    }

    BackHandler(searching || results != null || failed) { clear() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { clear() }
    LaunchedEffect(searching, enabled, localUrl) {
        if (!enabled) {
            clear()
        } else if (searching) {
            try {
                results = LanServerDiscovery(context).search().filterNot { it.url == localUrl }
            } catch (_: IOException) {
                failed = true
            }
            searching = false
        }
    }

    Action(
        label = stringResource(if (searching) R.string.stop_discovery else R.string.find_server),
        onClick = {
            val start = !searching
            clear()
            searching = start
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
    )
    when {
        searching -> Caption(stringResource(R.string.finding_servers))
        failed -> InlineBanner(text = stringResource(R.string.discovery_error), error = true)
        results?.isEmpty() == true -> Caption(stringResource(R.string.no_servers))
        results != null -> {
            Caption(stringResource(R.string.choose_server))
            results.orEmpty().forEach { server ->
                key(server.url) {
                    SettingRow(
                        label = server.name,
                        subtitle = server.url,
                        enabled = enabled,
                        onClick = {
                            clear()
                            onSelect(server)
                        },
                    )
                }
            }
        }
    }
}

enum class SettingsSection(@get:StringRes val titleRes: Int) {
    Playback(R.string.playback),
    Appearance(R.string.appearance),
    ServerAndTools(R.string.tools_and_server),
    Diagnostics(R.string.page_diagnostics),
    Updates(R.string.page_updates),
    System(R.string.settings_system_exit),
}

@Composable
fun Preferences(
    model: LibraryModel,
    section: SettingsSection = SettingsSection.Playback,
    onSelectSection: (SettingsSection) -> Unit = {},
    onOpenPlaylist: (() -> Unit)? = null,
    onOpenSubPage: (Page) -> Unit = model::navigate,
    onExit: (() -> Unit)? = null,
) {
    if (LocalWide.current) {
        WidePreferences(
            model = model,
            section = section,
            onSelectSection = onSelectSection,
            onOpenPlaylist = onOpenPlaylist,
            onExit = onExit,
        )
    } else {
        PhonePreferences(
            model = model,
            onOpenPlaylist = onOpenPlaylist,
            onOpenSubPage = onOpenSubPage,
            onExit = onExit,
        )
    }
}

@Composable
private fun WidePreferences(
    model: LibraryModel,
    section: SettingsSection,
    onSelectSection: (SettingsSection) -> Unit,
    onOpenPlaylist: (() -> Unit)?,
    onExit: (() -> Unit)?,
) {
    val isTv = LocalIsTv.current
    val inputModeManager = LocalInputModeManager.current
    val keyboardNav = isTv || inputModeManager.inputMode == InputMode.Keyboard
    val detailFocus = remember { FocusRequester() }
    var enterSection by remember { mutableStateOf<SettingsSection?>(null) }

    fun openSection(target: SettingsSection, focusDetails: Boolean) {
        if (section != target) onSelectSection(target)
        if (focusDetails) enterSection = target
    }

    // A fast Right press can arrive before the newly selected form replaces the old one.
    LaunchedEffect(section, enterSection) {
        if (enterSection == section) {
            detailFocus.tryFocus()
            enterSection = null
        }
    }

    val initialFocus = LocalPageInitialFocus.current
    val ready = model.api != null && model.connectionError == 0
    val serverStatusDot = when {
        model.connecting -> Soft
        ready -> Online
        else -> Danger
    }
    val availableUpdate = model.appUpdate ?: model.serverUpdate
    val primarySections = remember {
        listOf(
            SettingsSection.Playback,
            SettingsSection.Appearance,
            SettingsSection.ServerAndTools,
            SettingsSection.Diagnostics,
            SettingsSection.Updates,
        )
    }

    Row(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .width(if (isTv) 252.dp else 224.dp)
                .fillMaxHeight()
                .focusGroup()
                .verticalScroll(rememberScrollState())
                .padding(top = 6.dp, bottom = if (isTv) 32.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            primarySections.forEach { item ->
                val active = item == section
                SettingsCategoryRow(
                    section = item,
                    selected = active,
                    modifier = Modifier
                        .then(if (active && initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                                openSection(item, focusDetails = true)
                                true
                            } else {
                                false
                            }
                        },
                    onFocused = {
                        if (keyboardNav && section != item) onSelectSection(item)
                    },
                    onClick = { openSection(item, keyboardNav) },
                    trailing = {
                        when (item) {
                            SettingsSection.ServerAndTools -> {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(serverStatusDot.copy(alpha = 0.22f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(serverStatusDot))
                                }
                            }
                            SettingsSection.Updates -> {
                                if (availableUpdate != null) {
                                    val colors = MaterialTheme.colorScheme
                                    Text(
                                        text = "↑ ${formatVersionTag(availableUpdate)}",
                                        color = if (active) colors.onPrimaryContainer else colors.primary,
                                        style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                            else -> Unit
                        }
                    },
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                thickness = 1.dp,
                color = Hairline.copy(alpha = 0.65f),
            )
            val systemActive = section == SettingsSection.System
            SettingsCategoryRow(
                section = SettingsSection.System,
                selected = systemActive,
                modifier = Modifier
                    .then(if (systemActive && initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                            openSection(SettingsSection.System, focusDetails = true)
                            true
                        } else {
                            false
                        }
                    },
                onFocused = {
                    if (keyboardNav && section != SettingsSection.System) onSelectSection(SettingsSection.System)
                },
                onClick = { openSection(SettingsSection.System, keyboardNav) },
            )
        }
        VerticalDivider(
            modifier = Modifier.padding(horizontal = if (isTv) 22.dp else 16.dp),
            thickness = 1.dp,
            color = Hairline.copy(alpha = 0.7f),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .focusRequester(detailFocus)
                .focusGroup(),
            contentAlignment = Alignment.TopStart,
        ) {
            key(section) {
                Form {
                    when (section) {
                        SettingsSection.Playback -> PlayerPreference(model)
                        SettingsSection.Appearance -> Appearance(model, showHeader = false)
                        SettingsSection.ServerAndTools -> ServerToolsSection(model, onOpenPlaylist)
                        SettingsSection.Diagnostics -> DiagnosticsContent(model)
                        SettingsSection.Updates -> UpdatesContent { LocalComponents(model, it) }
                        SettingsSection.System -> {
                            SystemPreferences(model)
                            SectionHeader(R.string.about)
                            AboutAndExitCard(model, onExit)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(
    section: SettingsSection,
    selected: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val palette = LocalFocusPalette.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (LocalIsTv.current) 52.dp else 46.dp)
            .semantics { this.selected = selected }
            .pressable(
                fill = if (selected) colors.primaryContainer else Color.Transparent,
                shape = shape,
                border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.4f)) else null,
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onFocusChange = {
                    focused = it
                    if (it) onFocused()
                },
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        val iconTint = when {
            selected -> colors.primary
            focused -> palette.ring
            else -> Soft
        }
        CompositionLocalProvider(LocalContentColor provides iconTint) {
            SettingsCategoryIcon(section)
        }
        Text(
            text = stringResource(section.titleRes),
            modifier = Modifier.weight(1f),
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
        trailing()
    }
}

@Composable
private fun SettingsCategoryIcon(section: SettingsSection) {
    when (section) {
        SettingsSection.Playback -> Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp))
        SettingsSection.Appearance -> Glyph(R.drawable.ic_lightbulb)
        SettingsSection.ServerAndTools -> Glyph(R.drawable.round_live_tv_24)
        SettingsSection.Diagnostics -> Glyph(R.drawable.player_chart)
        SettingsSection.Updates -> Icon(Icons.Default.Refresh, null, Modifier.size(20.dp))
        SettingsSection.System -> Icon(Icons.Default.Settings, null, Modifier.size(20.dp))
    }
}

@Composable
private fun ServerToolsSection(
    model: LibraryModel,
    onOpenPlaylist: (() -> Unit)?,
) {
    val ready = model.api != null && model.connectionError == 0
    SurfaceGroup(padding = 4.dp) {
        SettingRow(
            label = stringResource(R.string.server),
            subtitle = model.api?.baseUrl?.substringAfter("://")
                ?: stringResource(if (model.connecting) R.string.starting else R.string.stopped),
            onClick = { model.navigate(Page.Server) },
            enabled = !model.busy,
            icon = { Glyph(R.drawable.round_live_tv_24) },
            badge = {
                StatusPill(
                    text = stringResource(if (ready) R.string.connected else R.string.stopped),
                    color = if (ready) OnOnlineContainer else Soft,
                    containerColor = if (ready) OnlineContainer else Control,
                    dotColor = if (ready) Online else Danger,
                )
            },
        )
        if (onOpenPlaylist != null) {
            GroupDivider(inset = 12.dp)
            SettingRow(
                label = stringResource(R.string.playlist),
                subtitle = stringResource(R.string.playlist_subtitle),
                onClick = onOpenPlaylist,
                icon = { Glyph(R.drawable.ic_outline_playlist_play) },
            )
        }
    }
}

@Composable
private fun AboutAndExitCard(
    model: LibraryModel,
    onExit: (() -> Unit)?,
) {
    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Mascot(Modifier.size(54.dp, 36.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (model.version.isNotBlank()) {
                    Caption(model.version)
                }
            }
        }
        if (onExit != null) {
            Action(
                label = stringResource(R.string.exit),
                onClick = onExit,
                modifier = Modifier.fillMaxWidth(),
                danger = model.remote.isEmpty() && model.api != null,
                compact = true,
            ) { Glyph(R.drawable.ic_outline_exit_to_app) }
        }
    }
}

@Composable
private fun PhonePreferences(
    model: LibraryModel,
    onOpenPlaylist: (() -> Unit)?,
    onOpenSubPage: (Page) -> Unit,
    onExit: (() -> Unit)?,
) {
    val ready = model.api != null && model.connectionError == 0
    Form {
        SectionHeader(R.string.playback)
        PlayerPreference(model)

        Appearance(model)

        SectionHeader(R.string.tools_and_server)
        SurfaceGroup(padding = 4.dp) {
            SettingRow(
                label = stringResource(R.string.server),
                subtitle = model.api?.baseUrl?.substringAfter("://")
                    ?: stringResource(if (model.connecting) R.string.starting else R.string.stopped),
                onClick = { model.navigate(Page.Server) },
                enabled = !model.busy,
                icon = { Glyph(R.drawable.round_live_tv_24) },
                badge = {
                    StatusPill(
                        text = stringResource(if (ready) R.string.connected else R.string.stopped),
                        color = if (ready) OnOnlineContainer else Soft,
                        containerColor = if (ready) OnlineContainer else Control,
                        dotColor = if (ready) Online else Danger,
                    )
                },
            )
            if (onOpenPlaylist != null) {
                GroupDivider(inset = 12.dp)
                SettingRow(
                    label = stringResource(R.string.playlist),
                    subtitle = stringResource(R.string.playlist_subtitle),
                    onClick = onOpenPlaylist,
                    icon = { Glyph(R.drawable.ic_outline_playlist_play) },
                )
            }
            GroupDivider(inset = 12.dp)
            SettingRow(
                label = stringResource(R.string.page_diagnostics),
                subtitle = stringResource(R.string.diagnostics_subtitle),
                onClick = { onOpenSubPage(Page.Diagnostics) },
                icon = { Glyph(R.drawable.player_chart) },
            )
            GroupDivider(inset = 12.dp)
            val availableUpdate = model.appUpdate ?: model.serverUpdate
            SettingRow(
                label = stringResource(R.string.page_updates),
                subtitle = stringResource(R.string.updates_subtitle),
                onClick = { onOpenSubPage(Page.Updates) },
                icon = { Icon(Icons.Default.Refresh, null, Modifier.size(20.dp)) },
                badge = if (availableUpdate != null) {
                    {
                        StatusPill(
                            text = "↑ ${formatVersionTag(availableUpdate)}",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            dotColor = Accent,
                        )
                    }
                } else {
                    null
                },
            )
        }

        SystemPreferences(model)

        SectionHeader(R.string.about)
        AboutAndExitCard(model, onExit)
    }
}

@Composable
private fun SystemPreferences(model: LibraryModel) {
    BackgroundOptions(model)
    SectionHeader(R.string.android_system)
    SurfaceGroup(padding = 4.dp) {
        NotificationRow { model.message = R.string.no_handler }
        GroupDivider(inset = 12.dp)
        AndroidOptions(model)
    }
}

@Composable
private fun NotificationRow(unavailable: () -> Unit) {
    val context = LocalContext.current
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
    }
    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requested &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    val label = if (needsPermission) R.string.notify else R.string.notification_settings
    SettingRow(
        label = stringResource(label),
        subtitle = stringResource(R.string.notify_hint),
        onClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && needsPermission) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (!context.openNotificationSettings()) {
                unavailable()
            }
        },
        icon = { Icon(Icons.Default.Notifications, null, Modifier.size(20.dp)) },
    )
}

@Composable
internal fun NotificationAction(unavailable: () -> Unit) {
    val context = LocalContext.current
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
    }
    val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requested &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    val label = if (needsPermission) R.string.notify else R.string.notification_settings
    Action(
        label = stringResource(label),
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && needsPermission) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (!context.openNotificationSettings()) {
                unavailable()
            }
        },
    )
}

private fun Context.openNotificationSettings(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (tryLaunch(intent)) return true
    }
    val app = Uri.fromParts("package", packageName, null)
    return tryLaunch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app))
}

@Composable
fun Playlist(baseUrl: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val url = "${baseUrl.trimEnd('/')}/playlistall/all.m3u"
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Panel,
        shape = CardCorners,
        title = { Text(stringResource(R.string.playlist), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Caption(stringResource(R.string.playlist_desc))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners)
                        .background(Control)
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = url,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                    )
                    CopyButton(url)
                }
            }
        },
        dismissButton = { Action(stringResource(R.string.close), dismiss, compact = true) },
        confirmButton = {
            Action(
                label = stringResource(R.string.open_playlist),
                primary = true,
                compact = true,
                onClick = {
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(url.toUri(), "audio/x-mpegurl")
                    if (context.tryLaunch(view)) {
                        dismiss()
                    } else {
                        Toast.makeText(context, R.string.no_handler, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        },
    )
}

@Composable
internal fun CopyButton(url: String, label: String = stringResource(R.string.copy)) {
    val context = LocalContext.current
    Tool(label, { context.copyLink(url) }, R.drawable.ic_outline_content_copy)
}

internal fun Context.tryLaunch(intent: Intent): Boolean {
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
