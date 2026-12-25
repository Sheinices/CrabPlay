package org.crabplay.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.crabplay.R
import org.crabplay.api.MIB
import org.crabplay.api.ServerNumber
import org.crabplay.api.ServerSettings
import org.crabplay.api.VideoPreload
import java.text.NumberFormat

@Composable
fun ServerOptions(
    settings: ServerSettings,
    local: Boolean,
    busy: Boolean,
    onApply: (ServerSettings) -> Unit,
    onRefresh: () -> Unit,
    onUpdateIndex: () -> Unit,
) {
    val editable = !busy && settings.canEditSettings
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
    val cacheError = cache.invalid || ahead.invalid
    val rateError = peers.invalid || timeout.invalid || down.invalid || (sharing && up.invalid)
    val networkError = options.invalidTransport || (settings.editablePeerPort && port.invalid)
    val valid = !preload.invalid && !cacheError && !rateError && !networkError

    // Recover server capabilities from the live response after Android restores form state.
    val draft = options.copy(
        cacheSize = cache.parsed ?: settings.cacheSize,
        preloadCache = preload.parsed?.toInt(),
        readAhead = ahead.parsed?.toInt(),
        connectionsLimit = peers.parsed?.toInt() ?: settings.connectionsLimit,
        disconnectTimeout = timeout.parsed?.toInt(),
        downloadRateLimit = down.parsed,
        uploadRateLimit = if (sharing) up.parsed else settings.uploadRateLimit,
        peersListenPort = if (settings.editablePeerPort) port.parsed?.toInt() else settings.peersListenPort,
        hasTorznabSources = settings.hasTorznabSources,
        readOnly = settings.readOnly,
        role = settings.role,
        offline = settings.offline,
        memoryMiB = settings.memoryMiB,
        fixedPeerPort = settings.fixedPeerPort,
        tcpOnly = settings.tcpOnly,
    )
    val playbackOnly = valid && draft != settings && settings.copy(
        smartStart = draft.smartStart,
        responsiveMode = draft.responsiveMode,
        adaptivePreload = draft.adaptivePreload,
        preloadCache = draft.preloadCache,
        trackTimecode = draft.trackTimecode,
    ) == draft

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            settings.readOnly -> InlineBanner(text = stringResource(R.string.options_read_only))
            settings.settingsRestricted -> InlineBanner(text = stringResource(R.string.options_admin_only))
        }

        if (
            settings.smartStart != null || settings.responsiveMode != null ||
            settings.preloadCache != null || settings.adaptivePreload != null || settings.trackTimecode != null
        ) {
            val limits = if (cache.invalid) null else draft.videoPreload(memoryLimit)
            val playbackSummary = buildList {
                when {
                    options.responsiveMode == true -> add(stringResource(R.string.advanced_responsive))
                    options.smartStart == true -> add(stringResource(R.string.options_smart_on))
                    options.smartStart == false -> add(stringResource(R.string.options_smart_off))
                }
                if (preload.parsed != null) {
                    add(stringResource(R.string.option_preload_short, preload.text))
                }
            }.joinToString(if (LocalWide.current) "  ·  " else "\n")
            OptionGroup(R.string.playback, preload.invalid, summary = playbackSummary) {
                PlaybackOptions(options, preload, limits, editable) { options = it }
            }
        }
        // Keep Save within reach of the remote after changing only playback options.
        if (playbackOnly) {
            SaveServerSettings(settings, draft, valid, busy, onApply)
        }

        val cacheSummary = buildList {
            if (cache.present && !cache.invalid && cache.text.isNotBlank()) {
                add(stringResource(R.string.option_cache_mib, cache.text))
            }
            options.useDisk?.let { disk ->
                add(stringResource(if (disk) R.string.option_storage_disk else R.string.option_storage_ram))
            }
        }.joinToString("  ·  ")
        OptionGroup(R.string.options_cache_title, cacheError, summary = cacheSummary) {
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
            NumberOption(R.string.advanced_ahead, ahead, editable, R.string.advanced_ahead_error)
            OptionalSwitch(R.string.advanced_merge_m3u, options.mergeAllM3u, editable) {
                options = options.copy(mergeAllM3u = it)
            }
            OptionalSwitch(R.string.advanced_active_only, options.activeFilesOnly, editable) {
                options = options.copy(activeFilesOnly = it)
            }
        }

        val rateSummary = buildList {
            if (peers.present && !peers.invalid && peers.text.isNotBlank()) {
                add(stringResource(R.string.option_connections_short, peers.text))
            }
            if (down.present && !down.invalid && (down.parsed ?: 0L) > 0L) {
                add(stringResource(R.string.option_limit_kib, down.text))
            }
        }.joinToString("  ·  ")
        OptionGroup(R.string.options_network, rateError, summary = rateSummary) {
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
            val networkSummary = buildList {
                if (settings.offline || settings.tcpOnly) {
                    add("TCP")
                } else {
                    if (options.disableTcp == false) add("TCP")
                    if (options.disableUtp == false) add("uTP")
                }
                if (options.enableIpv6 == true) add("IPv6")
            }.joinToString("  ·  ")
            OptionGroup(R.string.advanced_network, networkError, summary = networkSummary) {
                NetworkOptions(settings, options, port, editable) { options = it }
            }
        }
        if (settings.disableDht != null || settings.enableLpd != null || settings.retrackersMode != null) {
            val peerSummary = if (settings.offline) {
                stringResource(R.string.option_offline_short)
            } else {
                buildList {
                    if (options.disableDht == false) add("DHT")
                    if (options.disablePex == false) add("PEX")
                    if (options.enableLpd == true) add("LPD")
                }.joinToString("  ·  ")
            }
            OptionGroup(R.string.advanced_peers, summary = peerSummary) {
                PeerOptions(settings, options, editable) { options = it }
            }
        }
        if (settings.enableRutorSearch != null || settings.hasTorznabSources) {
            val searchSummary = buildList {
                if (options.enableRutorSearch == true) add("RuTor")
                if (settings.hasTorznabSources && options.enableTorznabSearch == true) add("Torznab")
            }.joinToString("  ·  ").ifEmpty { stringResource(R.string.status_off) }
            OptionGroup(R.string.options_search, summary = searchSummary) {
                SearchOptions(settings, options, editable, onUpdateIndex) { options = it }
            }
        }

        if (!settings.canEditSettings || (valid && draft == settings)) {
            Action(
                label = stringResource(R.string.options_refresh),
                onClick = onRefresh,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
            )
        } else if (!playbackOnly) {
            SaveServerSettings(settings, draft, valid, busy, onApply)
        }
    }
}

@Composable
private fun SaveServerSettings(
    settings: ServerSettings,
    draft: ServerSettings,
    valid: Boolean,
    busy: Boolean,
    onApply: (ServerSettings) -> Unit,
) {
    if (!settings.canEditSettings) return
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
        enabled = !busy && valid && draft != settings,
    )
}

@Composable
private fun PlaybackOptions(
    options: ServerSettings,
    preload: NumberField,
    limits: VideoPreload?,
    editable: Boolean,
    update: (ServerSettings) -> Unit,
) {
    when {
        !options.admin -> Caption(stringResource(R.string.options_smart_admin))
        options.smartStart == null -> Caption(stringResource(R.string.options_smart_upgrade))
        else -> {
            ToggleOption(R.string.options_smart_start, options.smartStart, editable) {
                update(options.copy(smartStart = it))
            }
            Caption(stringResource(R.string.options_smart_hint))
        }
    }

    if (options.admin && options.responsiveMode != null) {
        ToggleOption(R.string.advanced_responsive, options.responsiveMode, editable) {
            update(options.copy(responsiveMode = it))
        }
        if (options.smartStart == true && options.responsiveMode) {
            InlineBanner(text = stringResource(R.string.options_responsive_priority))
        } else {
            Caption(stringResource(R.string.advanced_responsive_hint))
        }
    }

    OptionalSwitch(R.string.options_adaptive_preload, options.adaptivePreload, editable) {
        update(options.copy(adaptivePreload = it))
    }
    if (options.smartStart == true && options.adaptivePreload == false) {
        Caption(stringResource(R.string.options_smart_adaptive))
    } else if (options.adaptivePreload == true) {
        Caption(stringResource(R.string.options_adaptive_hint))
    }
    NumberOption(R.string.options_preload, preload, editable, R.string.options_preload_error)
    if (limits != null) {
        PreloadHint(limits)
    }
    OptionalSwitch(R.string.options_track_time, options.trackTimecode, editable) {
        update(options.copy(trackTimecode = it))
    }
}

@Composable
private fun PreloadHint(limits: VideoPreload) {
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
    @Composable
    fun size(bytes: Long): String {
        val amount = bytes.toDouble() / MIB
        val value = if (amount < 0.01) "< " + format.format(0.01) else format.format(amount)
        return stringResource(R.string.option_cache_mib, value)
    }

    val hint = when {
        limits.internalBytes == 0L -> stringResource(R.string.options_preload_off)
        limits.externalBytes < limits.internalBytes -> stringResource(
            R.string.options_preload_players,
            size(limits.internalBytes),
            size(limits.externalBytes),
        )
        else -> stringResource(R.string.options_preload_limit, size(limits.internalBytes))
    }
    Caption(hint)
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
            var focused by remember { mutableStateOf(false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .focusableRow(
                        focused = focused,
                        onFocusChange = { focused = it },
                        role = if (selected) FocusRole.Selected else FocusRole.Surface,
                    )
                    .selectable(selected, enabled = editable, role = Role.RadioButton) {
                        update(options.copy(retrackersMode = index))
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected, onClick = null, enabled = editable)
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (focused || selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (editable) Ink else Soft,
                )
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
    summary: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val arrow = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
    val badgeBg by animateColorAsState(
        targetValue = when {
            invalid -> colors.errorContainer
            focused -> colors.primary
            expanded -> colors.primaryContainer
            else -> Control
        },
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "optionGroupBadge",
    )
    val arrowTint by animateColorAsState(
        targetValue = when {
            invalid -> colors.error
            focused -> colors.onPrimary
            expanded -> colors.primary
            else -> Soft
        },
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "optionGroupArrow",
    )
    SurfaceGroup(padding = 4.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(
                    shape = RoundedCornerShape(12.dp),
                    role = if (invalid) FocusRole.Danger else FocusRole.Surface,
                    onFocusChange = { focused = it },
                    onClick = { expanded = !expanded },
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stringResource(label),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (invalid) Danger else Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = when {
                    invalid -> stringResource(R.string.option_check_values)
                    !expanded && !summary.isNullOrBlank() -> summary
                    else -> null
                }
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
                        color = if (invalid) Danger else Soft,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(arrow, null, Modifier.size(20.dp), tint = arrowTint)
            }
        }
        if (expanded) {
            GroupDivider(inset = 12.dp)
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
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
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusableRow(
                focused = focused,
                onFocusChange = { focused = it },
                shape = RoundedCornerShape(12.dp),
            )
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = appSwitchColors(focused),
        )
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
    val keyboard = if (decimal) KeyboardType.Decimal else KeyboardType.Number
    fun accepts(input: String): Boolean {
        return input.length <= 24 && input.all { it in '0'..'9' || decimal && it in ".," }
    }

    if (LocalIsTv.current) {
        TvNumberSetting(
            label = stringResource(label),
            value = field.text,
            enabled = enabled,
            keyboardType = keyboard,
            accepts = ::accepts,
            valid = { field.type.parse(it) != null },
            error = stringResource(error),
            onChange = { field.text = it },
        )
        return
    }
    OutlinedTextField(
        value = field.text,
        onValueChange = { input ->
            if (accepts(input)) field.text = input
        },
        modifier = Modifier.fillMaxWidth().dpadTextField(field.text.isEmpty()),
        enabled = enabled,
        label = { Text(stringResource(label)) },
        shape = Corners,
        colors = appTextFieldColors(),
        singleLine = true,
        isError = field.invalid,
        supportingText = if (field.invalid) {
            { Text(stringResource(error)) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
    )
}
