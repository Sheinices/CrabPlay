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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import org.crabplay.server.LanServer
import org.crabplay.server.LanServerDiscovery
import java.io.IOException

@Composable
fun ServerScreen(model: LibraryModel) {
    val local = model.remote.isEmpty()
    val client = model.api
    val busy = model.busy || model.connecting
    var showLocal by rememberSaveable(local) { mutableStateOf(local) }
    var address by rememberSaveable(model.lastRemote, client) { mutableStateOf(model.lastRemote) }

    Form {
        ConnectionStatus(model)
        SegmentedRow(
            labels = listOf(stringResource(R.string.local), stringResource(R.string.remote)),
            selectedIndex = if (showLocal) 0 else 1,
            onSelect = { showLocal = it == 0 },
            modifier = LocalPageInitialFocus.current?.let { Modifier.focusRequester(it) } ?: Modifier,
            enabled = !busy,
        )
        if (showLocal) {
            LocalOptions(model, !busy)
        } else {
            RemoteConnection(model, address, !busy) { address = it }
        }

        val active = local == showLocal && (local || address.trim() == model.remote)
        if (active && client != null) {
            val options = model.settings
            if (model.connectionError != 0 || options == null) {
                if (!busy) {
                    Action(stringResource(R.string.retry), model::reconnect, Modifier.fillMaxWidth(), primary = true)
                }
            } else {
                key(client.baseUrl) {
                    ServerOptions(
                        settings = options,
                        local = local,
                        busy = busy,
                        onApply = model::saveSettings,
                        onUpdateIndex = model::updateIndex,
                    )
                }
            }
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

@Composable
fun Preferences(
    model: LibraryModel,
    onOpenPlaylist: (() -> Unit)? = null,
    onOpenSubPage: (Page) -> Unit = model::navigate,
    onExit: (() -> Unit)? = null,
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

        SectionHeader(R.string.android_system)
        SurfaceGroup(padding = 4.dp) {
            NotificationRow { model.message = R.string.no_handler }
            GroupDivider(inset = 12.dp)
            AndroidOptions(model)
        }

        SectionHeader(R.string.about)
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
