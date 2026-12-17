package org.crabplay.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.crabplay.R
import org.crabplay.api.MIB
import org.crabplay.api.ServerNumber
import org.crabplay.api.ServerSettings

@Composable
fun ServerOptions(
    settings: ServerSettings,
    local: Boolean,
    busy: Boolean,
    onApply: (ServerSettings) -> Unit,
    onUpdateIndex: () -> Unit,
) {
    val editable = !busy && !settings.readOnly
    val memoryLimit = settings.memoryMiB ?: if (local) 64 else null
    var options by rememberOption(settings, settings)
    val cache = rememberNumber(settings, ServerNumber.Cache, settings.cacheSize)
    val preload = rememberNumber(settings, ServerNumber.Preload, settings.preloadCache)
    val ahead = rememberNumber(settings, ServerNumber.ReadAhead, settings.readAhead)
    val peers = rememberNumber(settings, ServerNumber.Connections, settings.connectionsLimit)
    val timeout = rememberNumber(settings, ServerNumber.Timeout, settings.disconnectTimeout)
    val down = rememberNumber(settings, ServerNumber.Rate, settings.downloadRateLimit)
    val up = rememberNumber(settings, ServerNumber.Rate, settings.uploadRateLimit)
    val port = rememberNumber(settings, ServerNumber.Port, settings.peersListenPort)

    val sharing = options.disableUpload == false
    val cacheError = cache.invalid || preload.invalid || ahead.invalid
    val rateError = peers.invalid || timeout.invalid || down.invalid || (sharing && up.invalid)
    val networkError = options.invalidTransport || (settings.editablePeerPort && port.invalid)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (settings.readOnly) {
            InlineBanner(text = stringResource(R.string.options_read_only))
        }
        OptionGroup(R.string.options_cache_title, cacheError) {
            OptionalSwitch(R.string.options_disk, options.useDisk, editable) {
                options = options.copy(useDisk = it)
            }
            if (settings.admin && options.useDisk == true) {
                OptionalSwitch(R.string.advanced_clear_cache, options.removeCacheOnDrop, editable) {
                    options = options.copy(removeCacheOnDrop = it)
                }
            }
            NumberOption(R.string.options_cache, cache, editable, R.string.options_cache_error)
            if (options.useDisk == false && memoryLimit != null) {
                Caption(stringResource(R.string.options_memory_limit, memoryLimit))
            }
            NumberOption(R.string.options_preload, preload, editable, R.string.options_preload_error)
            NumberOption(R.string.advanced_ahead, ahead, editable, R.string.advanced_ahead_error)
            if (settings.admin && options.responsiveMode != null) {
                OptionalSwitch(R.string.advanced_responsive, options.responsiveMode, editable) {
                    options = options.copy(responsiveMode = it)
                }
                Caption(stringResource(R.string.advanced_responsive_hint))
            }
            OptionalSwitch(R.string.options_track_time, options.trackTimecode, editable) {
                options = options.copy(trackTimecode = it)
            }
            OptionalSwitch(R.string.advanced_merge_m3u, options.mergeAllM3u, editable) {
                options = options.copy(mergeAllM3u = it)
            }
            OptionalSwitch(R.string.advanced_active_only, options.activeFilesOnly, editable) {
                options = options.copy(activeFilesOnly = it)
            }
        }

        OptionGroup(R.string.options_network, rateError) {
            NumberOption(R.string.options_connections, peers, editable, R.string.options_connections_error)
            NumberOption(R.string.advanced_timeout, timeout, editable, R.string.advanced_timeout_error)
            NumberOption(R.string.options_download, down, editable, R.string.options_rate_error)
            if (settings.admin) {
                ToggleOption(R.string.options_share, sharing, editable) {
                    options = options.copy(disableUpload = !it)
                }
                if (sharing) {
                    NumberOption(R.string.options_upload, up, editable, R.string.options_rate_error)
                }
            }
            if (down.present || (sharing && up.present)) {
                Caption(stringResource(R.string.options_unlimited))
            }
        }

        if (settings.enableIpv6 != null || settings.disableTcp != null || settings.peersListenPort != null) {
            OptionGroup(R.string.advanced_network, networkError) {
                NetworkOptions(settings, options, port, editable) { options = it }
            }
        }
        if (settings.disableDht != null || settings.enableLpd != null || settings.retrackersMode != null) {
            OptionGroup(R.string.advanced_peers) {
                PeerOptions(settings, options, editable) { options = it }
            }
        }
        if (settings.enableRutorSearch != null || settings.hasTorznabSources) {
            OptionGroup(R.string.options_search) {
                SearchOptions(settings, options, editable, onUpdateIndex) { options = it }
            }
        }

        if (!settings.readOnly) {
            // Recover server capabilities from the live response after Android restores form state.
            val draft = options.copy(
                cacheSize = cache.parsed ?: settings.cacheSize,
                preloadCache = preload.parsed?.toInt(),
                readAhead = ahead.parsed?.toInt(),
                connectionsLimit = peers.parsed?.toInt() ?: settings.connectionsLimit,
                disconnectTimeout = timeout.parsed?.toInt(),
                downloadRateLimit = down.parsed,
                uploadRateLimit = if (sharing) up.parsed else settings.uploadRateLimit,
                peersListenPort = if (settings.editablePeerPort) {
                    port.parsed?.toInt()
                } else {
                    settings.peersListenPort
                },
                hasTorznabSources = settings.hasTorznabSources,
                offline = settings.offline,
                memoryMiB = settings.memoryMiB,
                fixedPeerPort = settings.fixedPeerPort,
                tcpOnly = settings.tcpOnly,
            )
            val valid = !cacheError && !rateError && !networkError
            if (!valid) {
                InlineBanner(text = stringResource(R.string.advanced_invalid), error = true)
            } else if (draft.resetsStreams(settings)) {
                InlineBanner(text = stringResource(R.string.options_restart))
            }
            Action(
                label = stringResource(R.string.options_save),
                onClick = { onApply(draft) },
                modifier = Modifier.fillMaxWidth(),
                primary = true,
                enabled = editable && valid && draft != settings,
            )
        }
    }
}

@Composable
private fun NetworkOptions(
    settings: ServerSettings,
    options: ServerSettings,
    port: NumberField,
    editable: Boolean,
    update: (ServerSettings) -> Unit,
) {
    if (settings.offline || settings.tcpOnly) {
        Caption(stringResource(R.string.advanced_tcp_only))
    } else {
        OptionalSwitch(R.string.advanced_tcp, options.disableTcp?.not(), editable) {
            update(options.copy(disableTcp = !it))
        }
        OptionalSwitch(R.string.advanced_utp, options.disableUtp?.not(), editable) {
            update(options.copy(disableUtp = !it))
        }
        if (options.invalidTransport) {
            InlineBanner(text = stringResource(R.string.advanced_transport_error), error = true)
        }
    }
    OptionalSwitch(R.string.advanced_ipv6, options.enableIpv6, editable) {
        update(options.copy(enableIpv6 = it))
    }
    if (!settings.admin) return

    if (settings.fixedPeerPort != null) {
        Caption(stringResource(R.string.advanced_fixed_port, settings.fixedPeerPort))
    } else if (!settings.offline && port.present) {
        NumberOption(R.string.advanced_port, port, editable, R.string.advanced_port_error)
        Caption(stringResource(R.string.advanced_port_hint))
    }
    if (!settings.offline) {
        OptionalSwitch(R.string.advanced_upnp, options.disableUpnp?.not(), editable) {
            update(options.copy(disableUpnp = !it))
        }
    }
    OptionalSwitch(R.string.advanced_encryption, options.forceEncrypt, editable) {
        update(options.copy(forceEncrypt = it))
    }
    if (!settings.tcpOnly && !settings.offline && options.enableWebTorrent != null) {
        if (options.forceEncrypt == true) {
            Caption(stringResource(R.string.advanced_webtorrent_disabled))
        } else {
            OptionalSwitch(R.string.advanced_webtorrent, options.enableWebTorrent, editable) {
                update(options.copy(enableWebTorrent = it))
            }
        }
    }
}

@Composable
private fun PeerOptions(
    settings: ServerSettings,
    options: ServerSettings,
    editable: Boolean,
    update: (ServerSettings) -> Unit,
) {
    if (settings.offline) {
        Caption(stringResource(R.string.advanced_peers_offline))
        return
    }
    OptionalSwitch(R.string.advanced_dht, options.disableDht?.not(), editable) {
        update(options.copy(disableDht = !it))
    }
    OptionalSwitch(R.string.advanced_pex, options.disablePex?.not(), editable) {
        update(options.copy(disablePex = !it))
    }
    OptionalSwitch(R.string.advanced_lpd, options.enableLpd, editable) {
        update(options.copy(enableLpd = it))
    }
    if (options.enableLpd == true && options.enableIpv6 == true) {
        OptionalSwitch(R.string.advanced_lpd_ipv6, options.lpdIpv6, editable) {
            update(options.copy(lpdIpv6 = it))
        }
    }
    if (!settings.admin || options.retrackersMode == null) return

    SectionHeader(R.string.advanced_trackers)
    Caption(stringResource(R.string.advanced_trackers_hint))
    val modes = stringArrayResource(R.array.advanced_tracker_modes)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        modes.forEachIndexed { index, label ->
            val selected = index == options.retrackersMode
            Row(
                Modifier
                    .fillMaxWidth()
                    .optionFocus()
                    .selectable(selected, enabled = editable, role = Role.RadioButton) {
                        update(options.copy(retrackersMode = index))
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected, onClick = null, enabled = editable)
                Text(label, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (options.retrackersMode == 1 || options.retrackersMode == 3) {
        OptionalSwitch(R.string.advanced_mirrors, options.useTrackerMirrors, editable) {
            update(options.copy(useTrackerMirrors = it))
        }
    }
}

@Composable
private fun SearchOptions(
    settings: ServerSettings,
    options: ServerSettings,
    editable: Boolean,
    onUpdateIndex: () -> Unit,
    update: (ServerSettings) -> Unit,
) {
    val manage = editable && settings.admin
    if (!settings.admin) {
        Caption(stringResource(R.string.options_restricted))
    }
    OptionalSwitch(R.string.options_rutor, options.enableRutorSearch, manage) {
        update(options.copy(enableRutorSearch = it))
    }
    if (settings.admin && options.enableRutorSearch == true) {
        if (!settings.offline) {
            OptionalSwitch(R.string.advanced_auto_update, options.rutorAutoUpdate, editable) {
                update(options.copy(rutorAutoUpdate = it))
            }
        }
        when {
            settings.offline -> Caption(stringResource(R.string.options_offline))
            settings.readOnly -> Unit
            settings.enableRutorSearch != true -> Caption(stringResource(R.string.options_save_first))
            else -> Action(
                label = stringResource(R.string.options_update_index),
                onClick = onUpdateIndex,
                modifier = Modifier.fillMaxWidth(),
                enabled = editable,
                compact = true,
            )
        }
    }
    if (settings.hasTorznabSources) {
        OptionalSwitch(R.string.options_torznab, options.enableTorznabSearch, manage) {
            update(options.copy(enableTorznabSearch = it))
        }
    }
}

@Composable
private fun OptionGroup(
    @StringRes label: Int,
    invalid: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrow = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
    SurfaceGroup(padding = 4.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(onClick = { expanded = !expanded })
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(label),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = if (invalid) Danger else Ink,
            )
            Icon(arrow, null, tint = if (invalid) Danger else Soft)
        }
        if (expanded) {
            GroupDivider(inset = 12.dp)
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun <T : Any> rememberOption(settings: ServerSettings, initial: T) =
    rememberSaveable(settings) { mutableStateOf(initial) }

private class NumberField(
    val type: ServerNumber,
    val present: Boolean,
    state: MutableState<String>,
) {
    var text by state
    val parsed = if (present) type.parse(text) else null
    val invalid = present && parsed == null
}

@Composable
private fun rememberNumber(settings: ServerSettings, type: ServerNumber, value: Number?): NumberField {
    val text = when {
        value == null -> ""
        type != ServerNumber.Cache -> value.toString()
        value.toLong() % MIB == 0L -> (value.toLong() / MIB).toString()
        else -> (value.toDouble() / MIB).toString()
    }
    return NumberField(type, value != null, rememberOption(settings, text))
}

private fun ServerSettings.resetsStreams(previous: ServerSettings): Boolean {
    // These controls do not reset live readers in Library.update_settings.
    return this != previous.copy(
        preloadCache = preloadCache,
        trackTimecode = trackTimecode,
        mergeAllM3u = mergeAllM3u,
        activeFilesOnly = activeFilesOnly,
        enableRutorSearch = enableRutorSearch,
        rutorAutoUpdate = rutorAutoUpdate,
        enableTorznabSearch = enableTorznabSearch,
    )
}

@Composable
private fun OptionalSwitch(
    @StringRes label: Int,
    checked: Boolean?,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    if (checked != null) {
        ToggleOption(label, checked, enabled, onChange)
    }
}

@Composable
private fun Modifier.optionFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val borderColor = if (focused) Accent else Color.Transparent
    val bg = if (focused) Control else Color.Transparent
    return onFocusChanged { focused = it.isFocused }
        .clip(Corners)
        .background(bg, Corners)
        .border(if (LocalIsTv.current) 2.5.dp else 2.dp, borderColor, Corners)
}

@Composable
internal fun SectionTitle(@StringRes title: Int) {
    SectionHeader(title)
}

@Composable
internal fun ToggleOption(
    @StringRes label: Int,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .optionFocus()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
        )
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun NumberOption(
    @StringRes label: Int,
    field: NumberField,
    enabled: Boolean,
    @StringRes error: Int,
) {
    if (!field.present) return
    val decimal = field.type == ServerNumber.Cache
    OutlinedTextField(
        value = field.text,
        onValueChange = { input ->
            if (input.length <= 24 && input.all { it in '0'..'9' || decimal && it in ".," }) {
                field.text = input
            }
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(label)) },
        shape = Corners,
        singleLine = true,
        isError = field.invalid,
        supportingText = if (field.invalid) {
            { Text(stringResource(error)) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = ImeAction.Done,
        ),
    )
}
