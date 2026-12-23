package org.crabplay.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.crabplay.R
import org.crabplay.player.AudioTrackOption
import org.crabplay.player.DeviceMediaCapabilities
import org.crabplay.player.Dv7Mode
import org.crabplay.player.PlayerPreferences
import org.crabplay.player.PlayerSettings
import org.crabplay.player.SubtitleMode
import org.crabplay.player.SubtitleTextScale
import org.crabplay.player.SubtitleTrackOption
import org.crabplay.player.VideoDecoderPref
import org.crabplay.player.VideoScaleMode
import org.crabplay.player.disc.DiscTitle
import org.crabplay.player.disc.PlayerChapter
import org.crabplay.ui.Accent
import org.crabplay.ui.Control
import org.crabplay.ui.FocusRole
import org.crabplay.ui.Hairline
import org.crabplay.ui.Ink
import org.crabplay.ui.LocalIsTv
import org.crabplay.ui.LocalWide
import org.crabplay.ui.Online
import org.crabplay.ui.OnlineContainer
import org.crabplay.ui.OnOnlineContainer
import org.crabplay.ui.Panel
import org.crabplay.ui.PillShape
import org.crabplay.ui.Soft
import org.crabplay.ui.TabularStyle
import org.crabplay.ui.appSwitchColors
import org.crabplay.ui.pressable
import org.crabplay.ui.tryFocus
import kotlin.math.roundToLong

internal enum class PlayerPanel { AUDIO, SUBTITLES, CHAPTERS, SPEED, ASPECT, SETTINGS }

private val PanelSurface = Color(0xF2121721)
private val PanelCard = Color(0xFF1A2230)
private val PanelBorder = Color(0xFF2B374B)

@Composable
internal fun PlayerSidePanelHost(
    panel: PlayerPanel,
    audioTracks: List<AudioTrackOption>,
    subtitleTracks: List<SubtitleTrackOption>,
    subtitleMode: SubtitleMode,
    subtitleDelayMs: Long,
    chapters: List<PlayerChapter>,
    discTitles: List<DiscTitle>,
    activeDiscTitleIndex: Int,
    currentPositionMs: Long,
    playbackSpeed: Float,
    settings: PlayerSettings,
    capabilities: DeviceMediaCapabilities,
    onSelectAudio: (AudioTrackOption) -> Unit,
    onTogglePassthrough: (Boolean) -> Unit,
    onSelectSubtitleMode: (SubtitleMode) -> Unit,
    onSelectSubtitleTrack: (SubtitleTrackOption) -> Unit,
    onChangeSubtitleDelay: (Long) -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onSelectSubtitleScale: (SubtitleTextScale) -> Unit,
    onSeekToChapter: (PlayerChapter) -> Unit,
    onSelectDiscTitle: (Int) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectAspect: (VideoScaleMode) -> Unit,
    onUpdateSettings: (PlayerSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val wide = LocalWide.current
    val isTv = LocalIsTv.current
    val initialFocus = remember(panel) { FocusRequester() }

    LaunchedEffect(panel) {
        delay(60)
        initialFocus.tryFocus()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.44f)),
    ) {
        // Click outside dismisses panel.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onDismiss),
        )

        val panelAlignment = if (wide) Alignment.CenterEnd else Alignment.BottomCenter
        val panelShape = if (wide) {
            RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
        } else {
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        }
        val panelModifier = if (wide) {
            Modifier
                .align(panelAlignment)
                .fillMaxHeight()
                .width(if (isTv) 420.dp else 380.dp)
        } else {
            Modifier
                .align(panelAlignment)
                .fillMaxWidth()
                .heightIn(max = 520.dp)
        }

        Column(
            modifier = panelModifier
                .clip(panelShape)
                .background(PanelSurface)
                .border(1.dp, PanelBorder, panelShape)
                .safeDrawingPadding()
                .focusGroup()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val titleRes = when (panel) {
                PlayerPanel.AUDIO -> R.string.player_audio
                PlayerPanel.SUBTITLES -> R.string.player_subtitles
                PlayerPanel.CHAPTERS -> if (discTitles.size > 1 && chapters.isEmpty()) {
                    R.string.player_titles
                } else {
                    R.string.player_chapters
                }
                PlayerPanel.SPEED -> R.string.player_speed
                PlayerPanel.ASPECT -> R.string.player_aspect
                PlayerPanel.SETTINGS -> R.string.player_settings
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.titleLarge,
                    color = Ink,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressable(
                            fill = PanelCard,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, PanelBorder),
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = Ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = PanelBorder)

            when (panel) {
                PlayerPanel.AUDIO -> AudioPanelContent(
                    tracks = audioTracks,
                    passthrough = settings.passthrough,
                    capabilities = capabilities,
                    initialFocus = initialFocus,
                    onSelectTrack = onSelectAudio,
                    onTogglePassthrough = onTogglePassthrough,
                )
                PlayerPanel.SUBTITLES -> SubtitlesPanelContent(
                    tracks = subtitleTracks,
                    mode = subtitleMode,
                    delayMs = subtitleDelayMs,
                    textScale = settings.subtitleTextScale,
                    initialFocus = initialFocus,
                    onSelectMode = onSelectSubtitleMode,
                    onSelectTrack = onSelectSubtitleTrack,
                    onChangeDelay = onChangeSubtitleDelay,
                    onPickExternal = onPickExternalSubtitle,
                    onSelectScale = onSelectSubtitleScale,
                )
                PlayerPanel.CHAPTERS -> ChaptersPanelContent(
                    chapters = chapters,
                    discTitles = discTitles,
                    activeTitleIndex = activeDiscTitleIndex,
                    currentPositionMs = currentPositionMs,
                    initialFocus = initialFocus,
                    onSelectChapter = onSeekToChapter,
                    onSelectTitle = onSelectDiscTitle,
                )
                PlayerPanel.SPEED -> SpeedPanelContent(
                    currentSpeed = playbackSpeed,
                    initialFocus = initialFocus,
                    onSelect = onSelectSpeed,
                )
                PlayerPanel.ASPECT -> AspectPanelContent(
                    currentMode = settings.scaleMode,
                    initialFocus = initialFocus,
                    onSelect = onSelectAspect,
                )
                PlayerPanel.SETTINGS -> SettingsPanelContent(
                    settings = settings,
                    capabilities = capabilities,
                    initialFocus = initialFocus,
                    onUpdate = onUpdateSettings,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.AudioPanelContent(
    tracks: List<AudioTrackOption>,
    passthrough: Boolean,
    capabilities: DeviceMediaCapabilities,
    initialFocus: FocusRequester,
    onSelectTrack: (AudioTrackOption) -> Unit,
    onTogglePassthrough: (Boolean) -> Unit,
) {
    val sinkSummary = if (capabilities.passthroughFormats.isNotEmpty()) {
        stringResource(R.string.player_audio_sink_formats, capabilities.passthroughFormats.joinToString(", "))
    } else {
        stringResource(R.string.player_audio_sink_pcm_only)
    }

    LazyColumn(
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        if (tracks.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.player_audio_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Soft,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        } else {
            itemsIndexed(tracks, key = { idx, t -> "${t.groupIndex}_${t.trackIndex}_$idx" }) { index, track ->
                TrackChoiceRow(
                    title = track.title,
                    subtitle = when {
                        track.isApacUnsupported -> stringResource(R.string.player_audio_apac_hint)
                        !track.isSupported -> stringResource(R.string.player_audio_unsupported)
                        else -> track.subtitle
                    },
                    badges = buildList {
                        add(track.codecBadge to (track.codecBadge.contains("Atmos") || track.codecBadge.contains("DTS")))
                        track.channelBadge?.let { add(it to false) }
                        if (track.isDefault) add(stringResource(R.string.player_audio_default) to false)
                    },
                    selected = track.isSelected,
                    enabled = track.isSupported,
                    modifier = if (index == 0) Modifier.focusRequester(initialFocus) else Modifier,
                    onClick = { onSelectTrack(track) },
                )
            }
        }

        item {
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(thickness = 1.dp, color = PanelBorder)
            Spacer(Modifier.height(8.dp))
            PanelSwitchRow(
                title = stringResource(R.string.player_audio_passthrough),
                subtitle = if (passthrough) {
                    stringResource(R.string.player_audio_passthrough_hint)
                } else {
                    stringResource(R.string.player_audio_passthrough_pcm)
                },
                checked = passthrough,
                modifier = if (tracks.isEmpty()) Modifier.focusRequester(initialFocus) else Modifier,
                onCheckedChange = onTogglePassthrough,
            )
            Text(
                text = sinkSummary,
                style = MaterialTheme.typography.labelMedium,
                color = Soft,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SubtitlesPanelContent(
    tracks: List<SubtitleTrackOption>,
    mode: SubtitleMode,
    delayMs: Long,
    textScale: SubtitleTextScale,
    initialFocus: FocusRequester,
    onSelectMode: (SubtitleMode) -> Unit,
    onSelectTrack: (SubtitleTrackOption) -> Unit,
    onChangeDelay: (Long) -> Unit,
    onPickExternal: () -> Unit,
    onSelectScale: (SubtitleTextScale) -> Unit,
) {
    val hasForced = remember(tracks) { tracks.any { it.isForced && it.isSupported } }
    LazyColumn(
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        // Quick mode row: Off / Forced only
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PanelChip(
                    label = stringResource(R.string.player_subs_off),
                    selected = mode == SubtitleMode.OFF,
                    modifier = Modifier.weight(1f).focusRequester(initialFocus),
                    onClick = { onSelectMode(SubtitleMode.OFF) },
                )
                PanelChip(
                    label = stringResource(R.string.player_subs_forced_only),
                    selected = mode == SubtitleMode.FORCED_ONLY,
                    enabled = hasForced,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectMode(SubtitleMode.FORCED_ONLY) },
                )
            }
        }

        // Subtitle Delay ±10.0s card
        item {
            SubtitleDelayCard(
                delayMs = delayMs,
                onChangeDelay = onChangeDelay,
            )
        }

        // Tracks list
        if (tracks.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.player_subs_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Soft,
                    modifier = Modifier.padding(vertical = 4.dp, horizontal = 4.dp),
                )
            }
        } else {
            itemsIndexed(tracks, key = { idx, t -> "${t.groupIndex}_${t.trackIndex}_$idx" }) { _, track ->
                TrackChoiceRow(
                    title = track.title,
                    subtitle = "",
                    badges = buildList {
                        add(track.formatBadge to (track.formatBadge == "ASS" || track.formatBadge == "PGS"))
                        if (track.isForced) add(stringResource(R.string.player_subs_forced_badge) to true)
                        if (track.isExternal) add(stringResource(R.string.player_subs_external_badge) to false)
                        if (track.isClosedCaption) add(stringResource(R.string.player_subs_cc_badge) to false)
                    },
                    selected = mode == SubtitleMode.TRACK && track.isSelected,
                    enabled = track.isSupported,
                    onClick = { onSelectTrack(track) },
                )
            }
        }

        // Load local subtitle file button
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .pressable(
                        fill = PanelCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, PanelBorder),
                        onClick = onPickExternal,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = Accent, modifier = Modifier.size(20.dp))
                Text(
                    text = stringResource(R.string.player_subs_pick_file),
                    style = MaterialTheme.typography.titleSmall,
                    color = Ink,
                )
            }
        }

        // Text size selector
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_subs_size),
                    style = MaterialTheme.typography.labelLarge,
                    color = Soft,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val sizes = listOf(
                        SubtitleTextScale.SMALL to R.string.player_subs_size_small,
                        SubtitleTextScale.NORMAL to R.string.player_subs_size_normal,
                        SubtitleTextScale.LARGE to R.string.player_subs_size_large,
                        SubtitleTextScale.EXTRA_LARGE to R.string.player_subs_size_xlarge,
                    )
                    for ((scale, labelRes) in sizes) {
                        PanelChip(
                            label = stringResource(labelRes),
                            selected = scale == textScale,
                            onClick = { onSelectScale(scale) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SubtitleDelayCard(
    delayMs: Long,
    onChangeDelay: (Long) -> Unit,
) {
    val clamped = delayMs.coerceIn(
        PlayerPreferences.MIN_SUBTITLE_DELAY_MS,
        PlayerPreferences.MAX_SUBTITLE_DELAY_MS,
    )
    val delayText = if (clamped == 0L) {
        stringResource(R.string.player_subs_delay_zero)
    } else {
        stringResource(R.string.player_subs_delay_value, clamped / 1000.0)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(PanelCard)
            .border(1.dp, PanelBorder, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.player_subs_delay),
                style = MaterialTheme.typography.titleSmall,
                color = Ink,
            )
            Text(
                text = delayText,
                style = MaterialTheme.typography.titleSmall.merge(TabularStyle),
                color = if (clamped == 0L) Soft else Accent,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DelayStepButton("-0.5", Modifier.weight(1f)) {
                onChangeDelay((clamped - 500L).coerceIn(PlayerPreferences.MIN_SUBTITLE_DELAY_MS, PlayerPreferences.MAX_SUBTITLE_DELAY_MS))
            }
            DelayStepButton("-0.1", Modifier.weight(1f)) {
                onChangeDelay((clamped - 100L).coerceIn(PlayerPreferences.MIN_SUBTITLE_DELAY_MS, PlayerPreferences.MAX_SUBTITLE_DELAY_MS))
            }
            DelayStepButton(stringResource(R.string.player_subs_delay_reset), Modifier.weight(1.1f)) {
                onChangeDelay(0L)
            }
            DelayStepButton("+0.1", Modifier.weight(1f)) {
                onChangeDelay((clamped + 100L).coerceIn(PlayerPreferences.MIN_SUBTITLE_DELAY_MS, PlayerPreferences.MAX_SUBTITLE_DELAY_MS))
            }
            DelayStepButton("+0.5", Modifier.weight(1f)) {
                onChangeDelay((clamped + 500L).coerceIn(PlayerPreferences.MIN_SUBTITLE_DELAY_MS, PlayerPreferences.MAX_SUBTITLE_DELAY_MS))
            }
        }

        if (!LocalIsTv.current) {
            Slider(
                value = clamped / 1000f,
                onValueChange = { seconds ->
                    val snapped = (seconds * 10f).roundToLong() * 100L
                    onChangeDelay(snapped.coerceIn(PlayerPreferences.MIN_SUBTITLE_DELAY_MS, PlayerPreferences.MAX_SUBTITLE_DELAY_MS))
                },
                valueRange = -10f..10f,
                colors = SliderDefaults.colors(
                    thumbColor = Accent,
                    activeTrackColor = Accent,
                    inactiveTrackColor = PanelBorder,
                ),
            )
        }
    }
}

@Composable
private fun DelayStepButton(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .pressable(
                fill = Control,
                shape = RoundedCornerShape(9.dp),
                border = BorderStroke(1.dp, PanelBorder),
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.merge(TabularStyle),
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ColumnScope.ChaptersPanelContent(
    chapters: List<PlayerChapter>,
    discTitles: List<DiscTitle>,
    activeTitleIndex: Int,
    currentPositionMs: Long,
    initialFocus: FocusRequester,
    onSelectChapter: (PlayerChapter) -> Unit,
    onSelectTitle: (Int) -> Unit,
) {
    val activeChapterIndex = remember(chapters, currentPositionMs) {
        chapters.indexOfLast { it.positionMs <= currentPositionMs + 500L }
    }
    LazyColumn(
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        if (discTitles.size > 1) {
            item {
                Text(
                    text = stringResource(R.string.player_titles),
                    style = MaterialTheme.typography.labelLarge,
                    color = Soft,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
            itemsIndexed(discTitles, key = { idx, t -> "title_${t.id}_$idx" }) { idx, title ->
                val durText = if (title.durationMs > 0L) formatPlayerTime(title.durationMs) else ""
                TrackChoiceRow(
                    title = title.label,
                    subtitle = durText,
                    badges = if (title.chapters.isNotEmpty()) {
                        listOf("${title.chapters.size} ch" to false)
                    } else {
                        emptyList()
                    },
                    selected = idx == activeTitleIndex,
                    enabled = true,
                    modifier = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                    onClick = { onSelectTitle(idx) },
                )
            }
            if (chapters.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(thickness = 1.dp, color = PanelBorder)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.player_chapters),
                        style = MaterialTheme.typography.labelLarge,
                        color = Soft,
                    )
                }
            }
        }

        itemsIndexed(chapters, key = { idx, ch -> "ch_${ch.index}_$idx" }) { idx, chapter ->
            TrackChoiceRow(
                title = chapter.title.ifBlank { stringResource(R.string.player_chapter_number, chapter.index) },
                subtitle = formatPlayerTime(chapter.positionMs),
                badges = emptyList(),
                selected = idx == activeChapterIndex,
                enabled = true,
                modifier = if (discTitles.size <= 1 && idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                onClick = { onSelectChapter(chapter) },
            )
        }
    }
}

@Composable
private fun SpeedPanelContent(
    currentSpeed: Float,
    initialFocus: FocusRequester,
    onSelect: (Float) -> Unit,
) {
    val speeds = remember { listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        speeds.forEachIndexed { idx, speed ->
            val selected = kotlin.math.abs(speed - currentSpeed) < 0.02f
            val label = if (speed == 1.0f) "1.0×" else "${speed}×"
            TrackChoiceRow(
                title = label,
                subtitle = "",
                badges = emptyList(),
                selected = selected,
                enabled = true,
                modifier = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                onClick = { onSelect(speed) },
            )
        }
    }
}

@Composable
private fun AspectPanelContent(
    currentMode: VideoScaleMode,
    initialFocus: FocusRequester,
    onSelect: (VideoScaleMode) -> Unit,
) {
    val modes = listOf(
        VideoScaleMode.FIT to R.string.player_aspect_fit,
        VideoScaleMode.FILL to R.string.player_aspect_fill,
        VideoScaleMode.ZOOM_21_9 to R.string.player_aspect_zoom_21_9,
        VideoScaleMode.ZOOM_115 to R.string.player_aspect_zoom_115,
        VideoScaleMode.STRETCH to R.string.player_aspect_stretch,
        VideoScaleMode.RATIO_16_9 to R.string.player_aspect_16_9,
        VideoScaleMode.RATIO_4_3 to R.string.player_aspect_4_3,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        modes.forEachIndexed { idx, (mode, labelRes) ->
            TrackChoiceRow(
                title = stringResource(labelRes),
                subtitle = "",
                badges = emptyList(),
                selected = mode == currentMode,
                enabled = true,
                modifier = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                onClick = { onSelect(mode) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SettingsPanelContent(
    settings: PlayerSettings,
    capabilities: DeviceMediaCapabilities,
    initialFocus: FocusRequester,
    onUpdate: (PlayerSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f, fill = false)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Video decoder mode
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.player_decoder),
                style = MaterialTheme.typography.labelLarge,
                color = Soft,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val options = listOf(
                    VideoDecoderPref.AUTO to R.string.player_decoder_auto,
                    VideoDecoderPref.HARDWARE to R.string.player_decoder_hw,
                    VideoDecoderPref.SOFTWARE to R.string.player_decoder_sw,
                )
                options.forEachIndexed { idx, (pref, label) ->
                    PanelChip(
                        label = stringResource(label),
                        selected = settings.decoder == pref,
                        modifier = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                        onClick = { onUpdate(settings.copy(decoder = pref)) },
                    )
                }
            }
        }

        // Dolby Vision Profile 7 mode
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.player_dv7_mode),
                style = MaterialTheme.typography.labelLarge,
                color = Soft,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PanelChip(
                    label = stringResource(R.string.player_dv7_auto),
                    selected = settings.dv7Mode == Dv7Mode.AUTO,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdate(settings.copy(dv7Mode = Dv7Mode.AUTO)) },
                )
                PanelChip(
                    label = stringResource(R.string.player_dv7_hdr10),
                    selected = settings.dv7Mode == Dv7Mode.HDR10_FALLBACK,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdate(settings.copy(dv7Mode = Dv7Mode.HDR10_FALLBACK)) },
                )
            }
        }

        // HDMI Audio Passthrough
        PanelSwitchRow(
            title = stringResource(R.string.player_audio_passthrough),
            subtitle = stringResource(R.string.player_audio_passthrough_hint),
            checked = settings.passthrough,
            onCheckedChange = { onUpdate(settings.copy(passthrough = it)) },
        )

        // Auto forced subtitles
        PanelSwitchRow(
            title = stringResource(R.string.player_auto_forced_subs),
            subtitle = stringResource(R.string.player_auto_forced_subs_hint),
            checked = settings.autoForcedSubtitles,
            onCheckedChange = { onUpdate(settings.copy(autoForcedSubtitles = it)) },
        )

        // Frame rate matching
        PanelSwitchRow(
            title = stringResource(R.string.player_frame_rate),
            subtitle = stringResource(R.string.player_frame_rate_hint),
            checked = settings.frameRateMatching,
            onCheckedChange = { onUpdate(settings.copy(frameRateMatching = it)) },
        )

        // Info panel visibility
        PanelSwitchRow(
            title = stringResource(R.string.player_show_info_panel),
            subtitle = stringResource(R.string.player_show_info_panel_hint),
            checked = settings.showInfoPanel,
            onCheckedChange = { onUpdate(settings.copy(showInfoPanel = it)) },
        )

        // Seek step
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.player_seek_step),
                style = MaterialTheme.typography.labelLarge,
                color = Soft,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (step in PlayerPreferences.VALID_SEEK_STEPS) {
                    PanelChip(
                        label = stringResource(R.string.player_seek_step_value, step),
                        selected = settings.seekStepSeconds == step,
                        modifier = Modifier.weight(1f),
                        onClick = { onUpdate(settings.copy(seekStepSeconds = step)) },
                    )
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = PanelBorder)

        // Hardware capabilities summary
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val hdrSummary = if (capabilities.hdrTypes.isNotEmpty()) {
                stringResource(R.string.player_device_hdr, capabilities.hdrTypes.joinToString(", "))
            } else {
                stringResource(R.string.player_device_sdr)
            }
            val audioSummary = if (capabilities.passthroughFormats.isNotEmpty()) {
                stringResource(R.string.player_audio_sink_formats, capabilities.passthroughFormats.joinToString(", "))
            } else {
                stringResource(R.string.player_audio_sink_pcm_only)
            }
            Text(text = hdrSummary, style = MaterialTheme.typography.labelMedium, color = Soft)
            Text(text = audioSummary, style = MaterialTheme.typography.labelMedium, color = Soft)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackChoiceRow(
    title: String,
    subtitle: String,
    badges: List<Pair<String, Boolean>>,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (LocalIsTv.current) 54.dp else 50.dp)
            .pressable(
                fill = if (selected) colors.primaryContainer else PanelCard,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) Accent.copy(alpha = 0.55f) else PanelBorder,
                ),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) colors.onPrimaryContainer else Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (badges.isNotEmpty() || subtitle.isNotBlank()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for ((badge, highlighted) in badges) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (highlighted) OnlineContainer else Control,
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
                                color = if (highlighted) OnOnlineContainer else Soft,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
                            color = Soft,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = Accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun PanelChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .pressable(
                fill = if (selected) colors.primaryContainer else PanelCard,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) Accent.copy(alpha = 0.65f) else PanelBorder,
                ),
                role = if (selected) FocusRole.Selected else FocusRole.Surface,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.onPrimaryContainer else Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PanelSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressable(
                fill = PanelCard,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, PanelBorder),
                onFocusChange = { focused = it },
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = Ink,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Soft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = appSwitchColors(focused),
        )
    }
}
