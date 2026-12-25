package org.crabplay.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import org.crabplay.LibraryModel
import org.crabplay.Page
import org.crabplay.R
import org.crabplay.api.ServerLogin
import org.crabplay.server.LanState
import org.crabplay.server.localPorts
import org.crabplay.updates.ModuleKind
import org.crabplay.updates.UpdateCheck
import org.crabplay.updates.installedModule
import java.io.IOException

// Passwords live in the current form only. Do not put them in the saved state bundle.
internal class LoginDraft(private val saved: Boolean) {
    var enabled by mutableStateOf(saved)
    var replace by mutableStateOf(false)
    var user by mutableStateOf("")
    var password by mutableStateOf("")
    val reuse get() = enabled && saved && !replace
    val changed get() = enabled != saved || (enabled && replace)
    val valid get() = !enabled || reuse || (user.isNotBlank() && ':' !in user && password.isNotEmpty())

    fun login() = if (enabled && !reuse) ServerLogin(user.trim(), password) else null
}

@Composable
internal fun LoginFields(draft: LoginDraft, editable: Boolean) {
    ToggleOption(R.string.server_auth, draft.enabled, editable) {
        draft.enabled = it
        if (!it) draft.password = ""
    }
    if (!draft.enabled) return

    if (draft.reuse) {
        Action(
            stringResource(R.string.new_login),
            { draft.replace = true },
            Modifier.fillMaxWidth(),
            enabled = editable,
            compact = true,
        )
        return
    }
    OutlinedTextField(
        value = draft.user,
        onValueChange = { draft.user = it },
        label = { Text(stringResource(R.string.login_user)) },
        modifier = Modifier.fillMaxWidth().dpadTextField(draft.user.isEmpty()),
        shape = Corners,
        colors = appTextFieldColors(),
        singleLine = true,
        enabled = editable,
        isError = ':' in draft.user,
        supportingText = if (':' in draft.user) {
            { Text(stringResource(R.string.username_invalid)) }
        } else null,
    )
    OutlinedTextField(
        value = draft.password,
        onValueChange = { draft.password = it },
        label = { Text(stringResource(R.string.login_password)) },
        modifier = Modifier.fillMaxWidth().dpadTextField(draft.password.isEmpty()),
        shape = Corners,
        colors = appTextFieldColors(),
        singleLine = true,
        enabled = editable,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}

@Composable
internal fun LocalOptions(
    model: LibraryModel,
    editable: Boolean,
    beforeLeaving: (() -> Unit) -> Unit,
) {
    if (!model.localInstalled) {
        SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
            InlineBanner(text = stringResource(R.string.server_removed))
            Action(
                stringResource(R.string.install_server),
                model::installServer,
                Modifier.fillMaxWidth(),
                primary = true,
                enabled = editable,
            )
        }
        return
    }

    val local = model.remote.isEmpty()
    val address = model.api?.baseUrl?.takeIf { local }
    val running = address != null
    val label = when {
        running -> R.string.stop_server
        local -> R.string.start_server
        else -> R.string.use_local
    }

    SurfaceGroup(padding = 16.dp, spacing = 10.dp) {
        Caption(stringResource(R.string.local_hint))
        Action(
            label = stringResource(label),
            onClick = {
                beforeLeaving(if (running) model::stopLocal else model::useLocal)
            },
            modifier = Modifier.fillMaxWidth(),
            primary = !running,
            danger = running,
            enabled = editable,
        )
        GroupDivider(inset = 0.dp)
        ToggleOption(R.string.share_lan, model.shareLan, editable, model::shareOnNetwork)
        val networkHint = when {
            running && model.lanState == LanState.Failed -> R.string.lan_failed
            !model.shareLan -> R.string.lan_off
            running && model.lanState == LanState.UpdateRequired -> R.string.lan_update
            running && model.lanState == LanState.Waiting -> R.string.lan_waiting
            model.localAuth -> R.string.lan_protected
            else -> R.string.lan_hint
        }
        Caption(stringResource(networkHint))
        if (model.shareLan && model.lanState != LanState.UpdateRequired) {
            ToggleOption(R.string.bonjour, model.bonjour, editable, model::setDiscoverable)
            Caption(stringResource(R.string.bonjour_hint))
        }
        GroupDivider(inset = 0.dp)
        ToggleOption(R.string.start_on_open, model.startOnOpen, editable, model::autoStart)
        ToggleOption(R.string.start_on_boot, model.startOnBoot, editable, model::bootStart)
        if (!local) Caption(stringResource(R.string.auto_local_only))
    }

    SectionHeader(R.string.local_access)
    SurfaceGroup(padding = 16.dp, spacing = 10.dp) {
        var portText by remember(model.preferredPort) {
            mutableStateOf(model.preferredPort.takeIf { it != 0 }?.toString().orEmpty())
        }
        val port = portText.toIntOrNull() ?: 0
        val portValid = portText.isEmpty() || port in localPorts
        val requested = model.preferredPort.takeIf { it != 0 } ?: 8090

        val actual = address?.toUri()?.port
        if (actual != null && actual != requested) {
            Caption(stringResource(R.string.local_port_fallback, requested, actual))
        }
        fun acceptsPort(value: String) = value.length <= 5 && value.all { it in '0'..'9' }
        if (LocalIsTv.current) {
            TvNumberSetting(
                label = stringResource(R.string.local_port),
                value = portText,
                enabled = editable,
                keyboardType = KeyboardType.Number,
                accepts = ::acceptsPort,
                valid = { it.isEmpty() || (it.toIntOrNull() ?: 0) in localPorts },
                error = stringResource(R.string.local_port_invalid),
                placeholder = stringResource(R.string.local_port_auto),
                hint = stringResource(R.string.local_port_hint),
                onChange = { portText = it },
            )
        } else {
            OutlinedTextField(
                value = portText,
                onValueChange = { value ->
                    if (acceptsPort(value)) portText = value
                },
                label = { Text(stringResource(R.string.local_port)) },
                placeholder = { Text(stringResource(R.string.local_port_auto)) },
                supportingText = {
                    val hint = if (portValid) R.string.local_port_hint else R.string.local_port_invalid
                    Text(stringResource(hint))
                },
                modifier = Modifier.fillMaxWidth().dpadTextField(portText.isEmpty()),
                shape = Corners,
                colors = appTextFieldColors(),
                singleLine = true,
                enabled = editable,
                isError = !portValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }

        var prisma by remember(model.prisma) { mutableStateOf(model.prisma) }
        ToggleOption(R.string.allow_prisma, prisma, editable) { prisma = it }
        Caption(stringResource(R.string.prisma_hint))

        var dav by remember(model.webDav) { mutableStateOf(model.webDav) }
        ToggleOption(R.string.start_webdav, dav, editable) { dav = it }
        if (model.webDav && address != null) {
            val link = "$address/dav/"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Corners)
                    .background(Control)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = link,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                    color = Soft,
                )
                CopyButton(link)
            }
        }
        val draft = remember(model.localAuth, model.api, model.webDav) { LoginDraft(model.localAuth) }
        LoginFields(draft, editable)
        val accessChanged = dav != model.webDav || prisma != model.prisma || port != model.preferredPort
        if (draft.changed || accessChanged) {
            if (running) InlineBanner(text = stringResource(R.string.restart_hint))
            Action(
                label = stringResource(if (running) R.string.apply_restart else R.string.save),
                onClick = {
                    beforeLeaving {
                        model.configureLocal(
                            dav = dav,
                            allowPrisma = prisma,
                            port = port,
                            login = draft.login(),
                            reuse = draft.reuse,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = editable && draft.valid && portValid,
            )
        }
    }

    SurfaceGroup(padding = 4.dp) {
        SettingRow(
            label = stringResource(R.string.components),
            subtitle = stringResource(R.string.updates_subtitle),
            onClick = {
                beforeLeaving { model.navigate(Page.Updates) }
            },
            icon = { Icon(Icons.Default.Refresh, null, Modifier.size(20.dp)) },
        )
    }
}

@Composable
internal fun LocalComponents(model: LibraryModel, catalog: UpdateCheck) {
    val enabled = !model.busy && !model.connecting
    var removing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val uninstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && context.installedModule(ModuleKind.SERVER) == null) {
            model.removeServer()
        }
        model.refreshModules()
    }
    val server = model.serverModule
    val probe = model.probeModule

    SectionHeader(R.string.local_server)
    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = server?.let { "CrabServer ${it.versionName}" } ?: "CrabServer",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            StatusPill(
                text = stringResource(if (model.localInstalled) R.string.status_on else R.string.status_off),
                color = if (model.localInstalled) OnOnlineContainer else Soft,
                containerColor = if (model.localInstalled) OnlineContainer else Control,
            )
        }
        Caption(stringResource(R.string.server_packaged))
        if (!model.localInstalled) {
            Action(
                stringResource(R.string.install_server),
                model::installServer,
                Modifier.fillMaxWidth(),
                primary = true,
                enabled = enabled,
            )
        } else {
            val update = catalog.releases[ModuleKind.SERVER]
            if (update != null && server != null && update.versionCode > server.versionCode) {
                Action(
                    stringResource(R.string.module_update, update.versionName),
                    model::installServer,
                    Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = enabled,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(
                    stringResource(R.string.server),
                    { model.navigate(Page.Server) },
                    Modifier.weight(1f),
                    enabled = enabled,
                )
                Action(
                    stringResource(R.string.remove_server),
                    { removing = true },
                    Modifier.weight(1f),
                    danger = true,
                    enabled = enabled,
                )
            }
        }
    }

    if (removing) {
        Confirm(
            title = stringResource(R.string.remove_local_warning),
            label = stringResource(R.string.remove),
            dismiss = { removing = false },
            destructive = true,
        ) {
            removing = false
            val uri = Uri.fromParts("package", ModuleKind.SERVER.packageId, null)
            try {
                uninstall.launch(Intent(Intent.ACTION_DELETE, uri).putExtra(Intent.EXTRA_RETURN_RESULT, true))
            } catch (_: ActivityNotFoundException) {
                model.message = R.string.no_handler
            } catch (_: SecurityException) {
                model.message = R.string.updates_blocked
            }
        }
    }

    if (!model.localInstalled) return

    SurfaceGroup(padding = 16.dp, spacing = 12.dp) {
        val client = model.api?.takeIf { model.remote.isEmpty() }
        var available by remember(client, model.ffprobe) { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(client, model.ffprobe) {
            if (client != null && model.ffprobe) {
                available = try {
                    client.probeAvailable()
                } catch (_: IOException) {
                    false
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = probe?.let { "ffprobe · FFmpeg ${it.versionName}" } ?: "ffprobe",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            if (model.ffprobe) {
                when (available) {
                    true -> StatusPill(
                        text = stringResource(R.string.probe_ready),
                        color = OnOnlineContainer,
                        containerColor = OnlineContainer,
                        dotColor = Online,
                    )
                    false -> StatusPill(
                        text = stringResource(R.string.status_off),
                        color = OnDangerContainer,
                        containerColor = DangerContainer,
                        dotColor = Danger,
                    )
                    null -> StatusPill(
                        text = stringResource(if (client == null) R.string.status_on else R.string.starting),
                    )
                }
            } else {
                StatusPill(text = stringResource(R.string.status_off))
            }
        }
        Caption(stringResource(R.string.probe_details))
        val update = catalog.releases[ModuleKind.PROBE]
        if (update != null && probe != null && update.versionCode > probe.versionCode) {
            Action(
                stringResource(R.string.module_update, update.versionName),
                { model.moduleRequest = ModuleKind.PROBE },
                Modifier.fillMaxWidth(),
                primary = true,
                enabled = enabled,
            )
        }
        if (model.ffprobe && available == false) {
            InlineBanner(text = stringResource(R.string.probe_failed), error = true)
        } else if (model.ffprobe && available == null && client == null) {
            Caption(stringResource(R.string.next_start))
        }
        if (client != null) {
            Caption(stringResource(R.string.restart_hint))
        }
        val probeAction = when {
            model.ffprobe -> R.string.disable_probe
            probe != null -> R.string.enable_probe
            else -> R.string.install_probe
        }
        Action(
            label = stringResource(probeAction),
            onClick = { model.enableProbe(!model.ffprobe) },
            modifier = Modifier.fillMaxWidth(),
            primary = !model.ffprobe,
            enabled = enabled,
        )
    }
}
