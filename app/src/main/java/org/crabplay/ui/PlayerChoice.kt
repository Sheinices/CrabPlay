package org.crabplay.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.crabplay.LibraryModel
import org.crabplay.R

private data class PlayerOption(val id: String, val label: String)

@Suppress("DEPRECATION")
private fun Context.videoPlayers(): List<PlayerOption> {
    val result = mutableMapOf<String, PlayerOption>()
    val schemes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        listOf("http", "https", "content")
    } else {
        listOf("http", "https")
    }
    for (scheme in schemes) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType("$scheme://127.0.0.1/stream/video.mp4".toUri(), "video/*")
        val activities = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        for (match in activities) {
            val info = match.activityInfo
            if (!info.exported || info.packageName == packageName) continue
            val component = ComponentName(info.packageName, info.name).flattenToString()
            result.putIfAbsent(info.packageName, PlayerOption(component, match.loadLabel(packageManager).toString()))
        }
    }
    return result.values.sortedBy { it.label }
}

@Composable
private fun choices(ask: Boolean): List<PlayerOption> {
    val context = LocalContext.current
    var installed by remember { mutableStateOf(emptyList<PlayerOption>()) }
    LifecycleResumeEffect(context) {
        installed = context.videoPlayers()
        onPauseOrDispose { }
    }
    val builtIn = PlayerOption("internal", stringResource(R.string.player_builtin))
    val android = PlayerOption("external", stringResource(R.string.player_default))
    val prompt = PlayerOption("ask", stringResource(R.string.player_ask))
    return if (ask) listOf(prompt, builtIn, android) + installed else listOf(builtIn, android) + installed
}

@Composable
internal fun PlayerPreference(model: LibraryModel) {
    var open by remember { mutableStateOf(false) }
    val label = choices(ask = true).find { it.id == model.playerChoice }?.label
    SurfaceGroup(padding = 4.dp) {
        SettingRow(
            label = stringResource(R.string.player_choose),
            subtitle = label ?: stringResource(R.string.player_missing),
            onClick = { open = true },
            icon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp)) },
        )
        if (model.playerChoice != "ask") {
            GroupDivider(inset = 12.dp)
            Row(Modifier.fillMaxWidth().padding(10.dp)) {
                Action(
                    label = stringResource(R.string.player_reset),
                    onClick = { model.choosePlayer("ask") },
                    modifier = Modifier.fillMaxWidth(),
                    compact = true,
                )
            }
        }
    }
    if (model.api?.authenticated == true) {
        Caption(stringResource(R.string.player_password), Modifier.padding(horizontal = 4.dp))
    }
    BuiltInPlayerSettings()
    if (open) {
        PlayerPicker(model, true, { open = false }) {
            model.choosePlayer(it)
            open = false
        }
    }
}

@Composable
private fun BuiltInPlayerSettings() {
    val context = LocalContext.current
    val store = remember(context) { org.crabplay.player.PlayerPreferences(context) }
    var prefs by remember(store) { mutableStateOf(store.load()) }
    val capabilities = remember(context) { org.crabplay.player.MediaCapabilities.detect(context) }
    LifecycleResumeEffect(store) {
        prefs = store.load()
        onPauseOrDispose { }
    }
    fun update(next: org.crabplay.player.PlayerSettings) {
        prefs = next
        store.save(next)
    }

    SectionHeader(R.string.player_builtin_settings)
    SurfaceGroup(padding = 4.dp) {
        val decoders = listOf(
            org.crabplay.player.VideoDecoderPref.AUTO to R.string.player_decoder_auto,
            org.crabplay.player.VideoDecoderPref.HARDWARE to R.string.player_decoder_hw,
            org.crabplay.player.VideoDecoderPref.SOFTWARE to R.string.player_decoder_sw,
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Caption(stringResource(R.string.player_decoder))
            SegmentedRow(
                labels = decoders.map { stringResource(it.second) },
                selectedIndex = decoders.indexOfFirst { it.first == prefs.decoder }.coerceAtLeast(0),
                onSelect = { idx -> update(prefs.copy(decoder = decoders[idx].first)) },
            )
        }
        GroupDivider(inset = 12.dp)
        val dv7Options = listOf(
            org.crabplay.player.Dv7Mode.AUTO to R.string.player_dv7_auto,
            org.crabplay.player.Dv7Mode.HDR10_FALLBACK to R.string.player_dv7_hdr10,
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Caption(stringResource(R.string.player_dv7_mode))
            SegmentedRow(
                labels = dv7Options.map { stringResource(it.second) },
                selectedIndex = dv7Options.indexOfFirst { it.first == prefs.dv7Mode }.coerceAtLeast(0),
                onSelect = { idx -> update(prefs.copy(dv7Mode = dv7Options[idx].first)) },
            )
        }
        GroupDivider(inset = 12.dp)
        ToggleOption(
            label = R.string.player_audio_passthrough,
            checked = prefs.passthrough,
            enabled = true,
            onChange = { update(prefs.copy(passthrough = it)) },
        )
        GroupDivider(inset = 12.dp)
        ToggleOption(
            label = R.string.player_auto_forced_subs,
            checked = prefs.autoForcedSubtitles,
            enabled = true,
            onChange = { update(prefs.copy(autoForcedSubtitles = it)) },
        )
        GroupDivider(inset = 12.dp)
        ToggleOption(
            label = R.string.player_frame_rate,
            checked = prefs.frameRateMatching,
            enabled = true,
            onChange = { update(prefs.copy(frameRateMatching = it)) },
        )
        GroupDivider(inset = 12.dp)
        ToggleOption(
            label = R.string.player_show_info_panel,
            checked = prefs.showInfoPanel,
            enabled = true,
            onChange = { update(prefs.copy(showInfoPanel = it)) },
        )
        GroupDivider(inset = 12.dp)
        val steps = org.crabplay.player.PlayerPreferences.VALID_SEEK_STEPS
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Caption(stringResource(R.string.player_seek_step))
            SegmentedRow(
                labels = steps.map { stringResource(R.string.player_seek_step_value, it) },
                selectedIndex = steps.indexOf(prefs.seekStepSeconds).coerceAtLeast(0),
                onSelect = { idx -> update(prefs.copy(seekStepSeconds = steps[idx])) },
            )
        }
    }
    val hdrText = if (capabilities.hdrTypes.isNotEmpty()) {
        stringResource(R.string.player_device_hdr, capabilities.hdrTypes.joinToString(", "))
    } else {
        stringResource(R.string.player_device_sdr)
    }
    val audioText = if (capabilities.passthroughFormats.isNotEmpty()) {
        stringResource(R.string.player_audio_sink_formats, capabilities.passthroughFormats.joinToString(", "))
    } else {
        stringResource(R.string.player_audio_sink_pcm_only)
    }
    Caption("$hdrText  ·  $audioText", Modifier.padding(horizontal = 4.dp))
}

@Composable
internal fun PlayerPicker(
    model: LibraryModel,
    preference: Boolean,
    dismiss: () -> Unit,
    select: (String) -> Unit,
) {
    val options = choices(ask = preference)
    var selected by rememberSaveable { mutableStateOf(model.playerChoice) }
    val ready = options.any { it.id == selected }
    val start = remember { FocusRequester() }
    val confirm = remember { FocusRequester() }
    var selectedByUser by remember { mutableStateOf(false) }
    LaunchedEffect(ready, selectedByUser) {
        if (ready && selectedByUser && !preference) {
            runCatching { confirm.requestFocus() }
            selectedByUser = false
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = Panel,
        shape = CardCorners,
        title = { Text(stringResource(R.string.player_choose), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (model.api?.authenticated == true) {
                    Caption(stringResource(R.string.player_password), Modifier.padding(bottom = 6.dp))
                }
                LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
                for (option in options) {
                    val current = selected == option.id
                    ListButton(
                        label = option.label,
                        onClick = {
                            if (preference) {
                                select(option.id)
                            } else {
                                selected = option.id
                                selectedByUser = true
                            }
                        },
                        icon = { RadioButton(selected = current, onClick = null) },
                        selected = current,
                        modifier = if (option == options.first()) Modifier.focusRequester(start) else Modifier,
                    )
                }
            }
        },
        confirmButton = {
            if (preference) {
                Action(stringResource(R.string.cancel), dismiss, compact = true)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(
                        stringResource(R.string.play_once),
                        { select(selected) },
                        Modifier.weight(1f).focusRequester(confirm),
                        enabled = ready,
                        compact = true,
                    )
                    Action(
                        stringResource(R.string.play_always),
                        {
                            model.choosePlayer(selected)
                            select(selected)
                        },
                        Modifier.weight(1f),
                        primary = true,
                        enabled = ready,
                        compact = true,
                    )
                }
            }
        },
    )
}
