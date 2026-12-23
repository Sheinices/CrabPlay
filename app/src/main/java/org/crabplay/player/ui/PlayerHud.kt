package org.crabplay.player.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.crabplay.R
import org.crabplay.api.PlaybackCache
import org.crabplay.diagnostics.PlaybackTelemetry
import org.crabplay.player.AudioTrackOption
import org.crabplay.player.DeviceMediaCapabilities
import org.crabplay.player.PlayerSettings
import org.crabplay.player.QualityBadge
import org.crabplay.player.SubtitleMode
import org.crabplay.player.SubtitleTextScale
import org.crabplay.player.SubtitleTrackOption
import org.crabplay.player.VideoScaleMode
import org.crabplay.player.disc.DiscTitle
import org.crabplay.player.disc.PlayerChapter
import org.crabplay.ui.Accent
import org.crabplay.ui.Action
import org.crabplay.ui.Ink
import org.crabplay.ui.LocalFocusPalette
import org.crabplay.ui.LocalIsTv
import org.crabplay.ui.LocalWide
import org.crabplay.ui.PillShape
import org.crabplay.ui.Soft
import org.crabplay.ui.TabularStyle
import org.crabplay.ui.pressable
import org.crabplay.ui.tryFocus
import kotlin.math.abs

internal data class PlayerHudState(
    val title: String,
    val logo: ImageBitmap? = null,
    val currentEpisodeTag: String? = null,
    val badges: List<QualityBadge>,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val statusBanner: String? = null,
    val positionMs: Long,
    val bufferedMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val cache: PlaybackCache?,
    val overlayPinned: Boolean,
    val telemetry: PlaybackTelemetry,
    val audioTracks: List<AudioTrackOption>,
    val subtitleTracks: List<SubtitleTrackOption>,
    val subtitleMode: SubtitleMode,
    val subtitleDelayMs: Long,
    val chapters: List<PlayerChapter>,
    val discTitles: List<DiscTitle>,
    val activeDiscTitleIndex: Int,
    val isSeries: Boolean,
    val hasPrevEpisode: Boolean,
    val hasNextEpisode: Boolean,
    val settings: PlayerSettings,
    val capabilities: DeviceMediaCapabilities,
    val errorMessage: String? = null,
    val canTrySoftwareFallback: Boolean = false,
)

private enum class GestureAxis { NONE, BRIGHTNESS, VOLUME, SEEK }

@Composable
internal fun PlayerHudOverlay(
    state: PlayerHudState,
    controlsVisible: Boolean,
    locked: Boolean,
    activePanel: PlayerPanel?,
    seekPreviewMs: Long?,
    transientFeedback: String?,
    playPauseFocus: FocusRequester,
    seekBarFocus: FocusRequester,
    onToggleControls: () -> Unit,
    onHideControls: () -> Unit,
    onInteraction: () -> Unit,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onPreviousEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onScrubStart: () -> Unit,
    onToggleLock: () -> Unit,
    onOpenExternal: () -> Unit,
    onOpenPanel: (PlayerPanel?) -> Unit,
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
    onCycleOrOpenAspect: () -> Unit,
    onSelectAspect: (VideoScaleMode) -> Unit,
    onUpdateSettings: (PlayerSettings) -> Unit,
    onBoostSpeed: (Boolean) -> Unit,
    onAdjustBrightness: (Float) -> Float,
    onAdjustVolume: (Float) -> Float,
    onPinchScale: (VideoScaleMode) -> Unit,
    onRetry: () -> Unit,
    onTrySoftware: () -> Unit,
) {
    val isTv = LocalIsTv.current
    val wide = LocalWide.current
    val seekStepMs = state.settings.seekStepSeconds * 1000L
    val dockFocus = remember { FocusRequester() }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var doubleTapSide by remember { mutableIntStateOf(0) }
    var doubleTapAccumMs by remember { mutableLongStateOf(0L) }
    var doubleTapSeq by remember { mutableIntStateOf(0) }
    var speedBoostActive by remember { mutableStateOf(false) }
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureHudFraction by remember { mutableFloatStateOf(-1f) }
    var gestureHudIcon by remember { mutableIntStateOf(0) }
    var lockRevealUntil by remember { mutableLongStateOf(0L) }
    var showUnlockButton by remember { mutableStateOf(false) }
    var focusedDockHint by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(doubleTapSeq) {
        if (doubleTapSeq == 0) return@LaunchedEffect
        delay(850)
        doubleTapSide = 0
        doubleTapAccumMs = 0L
    }

    LaunchedEffect(lockRevealUntil) {
        if (lockRevealUntil == 0L) return@LaunchedEffect
        showUnlockButton = true
        delay(2500)
        showUnlockButton = false
    }

    LaunchedEffect(controlsVisible) {
        if (!controlsVisible) focusedDockHint = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it },
    ) {
        // Touch gesture surface (Phone/Tablet; bypassed on Android TV and when a panel/error is open)
        if (!isTv && activePanel == null && state.errorMessage == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(locked, state.durationMs, seekStepMs) {
                        detectTapGestures(
                            onTap = {
                                if (locked) {
                                    lockRevealUntil = System.currentTimeMillis()
                                } else {
                                    onToggleControls()
                                }
                            },
                            onDoubleTap = { offset ->
                                if (locked) return@detectTapGestures
                                val w = containerSize.width.coerceAtLeast(1)
                                when {
                                    offset.x < w * 0.35f -> {
                                        doubleTapAccumMs = if (doubleTapSide == -1) {
                                            doubleTapAccumMs - seekStepMs
                                        } else {
                                            -seekStepMs
                                        }
                                        doubleTapSide = -1
                                        doubleTapSeq++
                                        onSeekBy(-seekStepMs)
                                    }
                                    offset.x > w * 0.65f -> {
                                        doubleTapAccumMs = if (doubleTapSide == 1) {
                                            doubleTapAccumMs + seekStepMs
                                        } else {
                                            seekStepMs
                                        }
                                        doubleTapSide = 1
                                        doubleTapSeq++
                                        onSeekBy(seekStepMs)
                                    }
                                    else -> onPlayPause()
                                }
                            },
                            onLongPress = {
                                if (locked || !state.isPlaying) return@detectTapGestures
                                speedBoostActive = true
                                onBoostSpeed(true)
                            },
                            onPress = {
                                try {
                                    awaitRelease()
                                } finally {
                                    if (speedBoostActive) {
                                        speedBoostActive = false
                                        onBoostSpeed(false)
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(locked, state.durationMs) {
                        if (locked) return@pointerInput
                        var axis = GestureAxis.NONE
                        var totalDx = 0f
                        var totalDy = 0f
                        var startPosMs = 0L
                        var pendingTargetMs = 0L
                        detectDragGestures(
                            onDragStart = {
                                axis = GestureAxis.NONE
                                totalDx = 0f
                                totalDy = 0f
                                startPosMs = state.positionMs
                                pendingTargetMs = startPosMs
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                totalDx += dragAmount.x
                                totalDy += dragAmount.y
                                val w = containerSize.width.coerceAtLeast(1).toFloat()
                                val h = containerSize.height.coerceAtLeast(1).toFloat()
                                if (axis == GestureAxis.NONE && (abs(totalDx) > 18f || abs(totalDy) > 18f)) {
                                    axis = if (abs(totalDx) > abs(totalDy)) {
                                        GestureAxis.SEEK
                                    } else if (change.position.x < w * 0.5f) {
                                        GestureAxis.BRIGHTNESS
                                    } else {
                                        GestureAxis.VOLUME
                                    }
                                    if (axis == GestureAxis.SEEK) onScrubStart()
                                }
                                when (axis) {
                                    GestureAxis.BRIGHTNESS -> {
                                        val level = onAdjustBrightness(-dragAmount.y / (h * 0.65f))
                                        gestureHudLabel = "${(level * 100).toInt()}%"
                                        gestureHudFraction = level
                                        gestureHudIcon = R.drawable.ic_player_brightness
                                    }
                                    GestureAxis.VOLUME -> {
                                        val level = onAdjustVolume(-dragAmount.y / (h * 0.65f))
                                        gestureHudLabel = "${(level * 100).toInt()}%"
                                        gestureHudFraction = level
                                        gestureHudIcon = R.drawable.ic_player_audio
                                    }
                                    GestureAxis.SEEK -> if (state.durationMs > 0L) {
                                        val deltaMs = ((totalDx / w) * minOf(state.durationMs, 180_000L)).toLong()
                                        pendingTargetMs = (startPosMs + deltaMs).coerceIn(0L, state.durationMs)
                                        val sign = if (deltaMs >= 0) "+" else "-"
                                        gestureHudLabel =
                                            "${formatPlayerTime(pendingTargetMs)}  ($sign${formatPlayerTime(abs(deltaMs))})"
                                        gestureHudFraction = -1f
                                        gestureHudIcon = 0
                                    }
                                    GestureAxis.NONE -> Unit
                                }
                            },
                            onDragEnd = {
                                if (axis == GestureAxis.SEEK && state.durationMs > 0L) {
                                    onSeekTo(pendingTargetMs)
                                }
                                axis = GestureAxis.NONE
                                gestureHudLabel = null
                                gestureHudFraction = -1f
                                gestureHudIcon = 0
                            },
                            onDragCancel = {
                                axis = GestureAxis.NONE
                                gestureHudLabel = null
                                gestureHudFraction = -1f
                                gestureHudIcon = 0
                            },
                        )
                    }
                    .pointerInput(locked) {
                        if (locked) return@pointerInput
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom > 1.18f) {
                                onPinchScale(VideoScaleMode.FILL)
                            } else if (zoom < 0.85f) {
                                onPinchScale(VideoScaleMode.FIT)
                            }
                        }
                    },
            )
        }

        val showInfoPanel = ((controlsVisible && state.settings.showInfoPanel) || state.overlayPinned) &&
            !locked && activePanel == null && state.errorMessage == null && state.telemetry.hasAny

        // Cinema controls HUD
        AnimatedVisibility(
            visible = controlsVisible && !locked && activePanel == null && state.errorMessage == null,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Top scrim + title/logo & quality badges (left)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color(0xCC090C11),
                                0.68f to Color(0x55090C11),
                                1f to Color.Transparent,
                            ),
                        )
                        .safeDrawingPadding()
                        .padding(
                            horizontal = if (isTv) 32.dp else 16.dp,
                            vertical = if (isTv) 20.dp else 12.dp,
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = if (wide && showInfoPanel) 316.dp else 0.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (!isTv) {
                            CircularHudButton(
                                iconRes = R.drawable.player_back,
                                contentDescription = stringResource(R.string.player_back),
                                size = 42.dp,
                                onClick = onBack,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (state.logo != null) {
                                Image(
                                    bitmap = state.logo,
                                    contentDescription = state.title,
                                    modifier = Modifier
                                        .heightIn(max = if (isTv) 58.dp else 40.dp)
                                        .widthIn(max = if (isTv) 320.dp else 220.dp),
                                    contentScale = ContentScale.Fit,
                                    alignment = Alignment.CenterStart,
                                )
                            } else {
                                Text(
                                    text = state.title,
                                    style = if (isTv) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (state.badges.isNotEmpty() || !state.currentEpisodeTag.isNullOrBlank()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    state.currentEpisodeTag?.let { ep ->
                                        QualityPill(QualityBadge(ep, highlighted = true))
                                    }
                                    for (badge in state.badges) {
                                        QualityPill(badge)
                                    }
                                }
                            }
                        }
                    }
                }

                // Center transport controls: redesigned Play/Pause (+ Prev/Next Episode for series)
                val prevEpFocus = remember { FocusRequester() }
                val nextEpFocus = remember { FocusRequester() }
                val dismissOnUp = Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionUp &&
                        event.nativeKeyEvent.repeatCount == 0
                    ) {
                        onHideControls()
                        true
                    } else {
                        false
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (wide) 36.dp else 24.dp),
                ) {
                    if (state.isSeries) {
                        EpisodeTransportButton(
                            iconRes = R.drawable.ic_player_prev_episode,
                            contentDescription = stringResource(R.string.player_prev_episode),
                            enabled = state.hasPrevEpisode,
                            focusRequester = prevEpFocus,
                            leftFocus = FocusRequester.Cancel,
                            rightFocus = playPauseFocus,
                            downFocus = seekBarFocus,
                            modifier = dismissOnUp,
                            onFocused = onInteraction,
                            onClick = {
                                onPreviousEpisode()
                                onInteraction()
                            },
                        )
                    }

                    CenterPlayPauseButton(
                        isPlaying = state.isPlaying,
                        isBuffering = state.isBuffering,
                        focusRequester = playPauseFocus,
                        leftFocus = if (state.isSeries && state.hasPrevEpisode) prevEpFocus else FocusRequester.Cancel,
                        rightFocus = if (state.isSeries && state.hasNextEpisode) nextEpFocus else FocusRequester.Cancel,
                        downFocus = seekBarFocus,
                        modifier = dismissOnUp,
                        onFocused = onInteraction,
                        onClick = {
                            onPlayPause()
                            onInteraction()
                        },
                    )

                    if (state.isSeries) {
                        EpisodeTransportButton(
                            iconRes = R.drawable.ic_player_next_episode,
                            contentDescription = stringResource(R.string.player_next_episode),
                            enabled = state.hasNextEpisode,
                            focusRequester = nextEpFocus,
                            leftFocus = playPauseFocus,
                            rightFocus = FocusRequester.Cancel,
                            downFocus = seekBarFocus,
                            modifier = dismissOnUp,
                            onFocused = onInteraction,
                            onClick = {
                                onNextEpisode()
                                onInteraction()
                            },
                        )
                    }
                }

                // Bottom scrim + clean seek bar + right-aligned circular action buttons
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.35f to Color(0x88090C11),
                                1f to Color(0xE0090C11),
                            ),
                        )
                        .safeDrawingPadding()
                        .padding(
                            start = if (isTv) 32.dp else 16.dp,
                            end = if (isTv) 32.dp else 16.dp,
                            top = 28.dp,
                            bottom = if (isTv) 22.dp else 14.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PlayerSeekBar(
                        positionMs = state.positionMs,
                        bufferedMs = state.bufferedMs,
                        durationMs = state.durationMs,
                        cache = state.cache,
                        chapters = state.chapters,
                        seekStepMs = seekStepMs,
                        focusRequester = seekBarFocus,
                        upFocus = playPauseFocus,
                        downFocus = dockFocus,
                        onScrubStart = onScrubStart,
                        onScrubEnd = onSeekTo,
                        onStepSeek = onSeekBy,
                        onInteraction = onInteraction,
                    )

                    BottomCircularDock(
                        state = state,
                        isTv = isTv,
                        focusedHint = focusedDockHint,
                        firstFocus = dockFocus,
                        upFocus = seekBarFocus,
                        onFocusHint = {
                            focusedDockHint = it
                            if (it != null) onInteraction()
                        },
                        onToggleLock = onToggleLock,
                        onOpenPanel = onOpenPanel,
                        onAspectClick = onCycleOrOpenAspect,
                    )
                }
            }
        }

        // Redesigned top-right Info Panel: controlled by Settings toggle (or pinned via Info key)
        AnimatedVisibility(
            visible = showInfoPanel,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(
                    top = if (isTv) 20.dp else if (controlsVisible && !wide) 76.dp else 12.dp,
                    end = if (isTv) 32.dp else 16.dp,
                ),
        ) {
            PlayerInfoPanel(telemetry = state.telemetry, compact = !wide)
        }

        // Minimal buffering / disc resolving pill when HUD is hidden
        val loadingLabel = state.statusBanner ?: if (state.isBuffering && !controlsVisible) {
            stringResource(R.string.player_buffering)
        } else {
            null
        }
        if (loadingLabel != null && state.errorMessage == null) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(PillShape)
                    .background(Color(0xCC111620))
                    .border(1.dp, Color(0x33FFFFFF), PillShape)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Accent,
                    strokeWidth = 2.dp,
                )
                Text(
                    text = loadingLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                )
            }
        }

        // Double-tap seek visual badge (left/right side)
        if (doubleTapSide != 0) {
            val sec = abs(doubleTapAccumMs / 1000L)
            val label = if (doubleTapSide < 0) "-${sec} с" else "+${sec} с"
            Box(
                modifier = Modifier
                    .align(if (doubleTapSide < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 44.dp)
                    .clip(PillShape)
                    .background(Color(0xCC111620))
                    .border(1.dp, Color(0x38FFFFFF), PillShape)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium.merge(TabularStyle),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 2× long-press speed boost indicator
        if (speedBoostActive) {
            FloatingPill(
                text = stringResource(R.string.player_speed_boost),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 20.dp),
            )
        }

        // Gesture brightness / volume / horizontal scrub pill
        val hudText = gestureHudLabel
        if (hudText != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD9111620))
                    .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(14.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (gestureHudIcon != 0) {
                    val iconDesc = when (gestureHudIcon) {
                        R.drawable.ic_player_brightness -> stringResource(R.string.player_brightness)
                        R.drawable.ic_player_audio -> stringResource(R.string.player_volume)
                        else -> null
                    }
                    Icon(
                        painter = painterResource(gestureHudIcon),
                        contentDescription = iconDesc,
                        tint = Accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                if (gestureHudFraction >= 0f) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(5.dp)
                            .clip(PillShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(gestureHudFraction.coerceIn(0f, 1f))
                                .clip(PillShape)
                                .background(Accent),
                        )
                    }
                }
                Text(
                    text = hudText,
                    style = MaterialTheme.typography.titleSmall.merge(TabularStyle),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Hidden-HUD quick TV seek bar preview
        if (seekPreviewMs != null && !controlsVisible && state.durationMs > 0L && activePanel == null) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(horizontal = 36.dp, vertical = 24.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xD9111620))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatPlayerTime(seekPreviewMs),
                        style = MaterialTheme.typography.titleSmall.merge(TabularStyle),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = formatPlayerTime(state.durationMs),
                        style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(PillShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                ) {
                    val frac = (seekPreviewMs.toFloat() / state.durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(frac)
                            .clip(PillShape)
                            .background(Accent),
                    )
                }
            }
        }

        // Transient status toast pill
        if (transientFeedback != null && gestureHudLabel == null) {
            FloatingPill(
                text = transientFeedback,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = if (controlsVisible) 86.dp else 22.dp),
            )
        }

        // Screen lock unlock chip
        if (locked && showUnlockButton) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = 28.dp)
                    .pressable(
                        fill = Color(0xE0141A24),
                        shape = PillShape,
                        border = BorderStroke(1.dp, Color(0x45FFFFFF)),
                        onClick = onToggleLock,
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_player_unlock),
                    contentDescription = null,
                    tint = Accent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.player_unlock),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                )
            }
        }

        // Side / bottom panels
        if (activePanel != null) {
            PlayerSidePanelHost(
                panel = activePanel,
                audioTracks = state.audioTracks,
                subtitleTracks = state.subtitleTracks,
                subtitleMode = state.subtitleMode,
                subtitleDelayMs = state.subtitleDelayMs,
                chapters = state.chapters,
                discTitles = state.discTitles,
                activeDiscTitleIndex = state.activeDiscTitleIndex,
                currentPositionMs = state.positionMs,
                playbackSpeed = state.playbackSpeed,
                settings = state.settings,
                capabilities = state.capabilities,
                onSelectAudio = onSelectAudio,
                onTogglePassthrough = onTogglePassthrough,
                onSelectSubtitleMode = onSelectSubtitleMode,
                onSelectSubtitleTrack = onSelectSubtitleTrack,
                onChangeSubtitleDelay = onChangeSubtitleDelay,
                onPickExternalSubtitle = onPickExternalSubtitle,
                onSelectSubtitleScale = onSelectSubtitleScale,
                onSeekToChapter = onSeekToChapter,
                onSelectDiscTitle = onSelectDiscTitle,
                onSelectSpeed = onSelectSpeed,
                onSelectAspect = onSelectAspect,
                onUpdateSettings = onUpdateSettings,
                onDismiss = { onOpenPanel(null) },
            )
        }

        // Error overlay dialog
        if (state.errorMessage != null) {
            PlayerErrorCard(
                message = state.errorMessage,
                canTrySoftware = state.canTrySoftwareFallback,
                onRetry = onRetry,
                onTrySoftware = onTrySoftware,
                onExternal = onOpenExternal,
                onExit = onBack,
            )
        }
    }
}

@Composable
private fun PlayerInfoPanel(
    telemetry: PlaybackTelemetry,
    compact: Boolean,
) {
    Column(
        modifier = Modifier
            .widthIn(min = if (compact) 210.dp else 250.dp, max = if (compact) 270.dp else 310.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xCC0D121B))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        telemetry.serverLine?.let { server ->
            Text(
                text = server,
                style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
                color = Accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        telemetry.videoLine?.let {
            InfoMetricRow(stringResource(R.string.player_info_video), it, compact)
        }
        telemetry.audioLine?.let {
            InfoMetricRow(stringResource(R.string.player_info_audio), it, compact)
        }
        telemetry.torrentLine?.let {
            InfoMetricRow(stringResource(R.string.player_info_torrent), it, compact)
        }
        telemetry.bufferLine?.let {
            InfoMetricRow(stringResource(R.string.player_info_buffer), it, compact)
        }
        telemetry.systemLine?.let {
            InfoMetricRow(stringResource(R.string.player_info_system), it, compact)
        }
        telemetry.statusHint?.let { hint ->
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF45E4C4),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

@Composable
private fun InfoMetricRow(label: String, value: String, compact: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = if (compact) 10.5.sp else 11.5.sp,
            color = Color.White.copy(alpha = 0.56f),
            modifier = Modifier.width(if (compact) 52.dp else 62.dp),
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
            fontSize = if (compact) 10.5.sp else 11.5.sp,
            color = Color(0xFFF2F5FA),
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BottomCircularDock(
    state: PlayerHudState,
    isTv: Boolean,
    focusedHint: String?,
    firstFocus: FocusRequester,
    upFocus: FocusRequester,
    onFocusHint: (String?) -> Unit,
    onToggleLock: () -> Unit,
    onOpenPanel: (PlayerPanel?) -> Unit,
    onAspectClick: () -> Unit,
) {
    val activeAudio = state.audioTracks.firstOrNull { it.isSelected }
    val activeSub = state.subtitleTracks.firstOrNull { it.isSelected }
    val audioHint = buildString {
        append(stringResource(R.string.player_audio))
        activeAudio?.let {
            val detail = listOfNotNull(it.language?.uppercase(), it.codecBadge).joinToString(" · ")
            if (detail.isNotBlank()) append(" · $detail")
        }
    }
    val subHint = buildString {
        append(stringResource(R.string.player_subtitles))
        when {
            state.subtitleMode == SubtitleMode.OFF ->
                append(" · ${stringResource(R.string.player_subs_off)}")
            state.subtitleMode == SubtitleMode.FORCED_ONLY ->
                append(" · ${stringResource(R.string.player_subs_forced_badge)}")
            activeSub != null -> {
                append(" · ${activeSub.language?.uppercase() ?: activeSub.formatBadge}")
                if (state.subtitleDelayMs != 0L) {
                    append(" %+.1fs".format(state.subtitleDelayMs / 1000.0))
                }
            }
        }
    }
    val chaptersHint = stringResource(
        if (state.discTitles.size > 1 && state.chapters.isEmpty()) R.string.player_titles else R.string.player_chapters,
    )
    val speedLabel = if (abs(state.playbackSpeed - 1.0f) < 0.02f) "1×" else "${state.playbackSpeed}×"
    val speedHint = "${stringResource(R.string.player_speed)} · $speedLabel"
    val aspectLabel = when (state.settings.scaleMode) {
        VideoScaleMode.FIT -> stringResource(R.string.player_aspect_fit)
        VideoScaleMode.FILL -> stringResource(R.string.player_aspect_fill)
        VideoScaleMode.ZOOM_21_9 -> stringResource(R.string.player_aspect_zoom_21_9)
        VideoScaleMode.ZOOM_115 -> stringResource(R.string.player_aspect_zoom_115)
        VideoScaleMode.STRETCH -> stringResource(R.string.player_aspect_stretch)
        VideoScaleMode.RATIO_16_9 -> stringResource(R.string.player_aspect_16_9)
        VideoScaleMode.RATIO_4_3 -> stringResource(R.string.player_aspect_4_3)
    }
    val aspectHint = "${stringResource(R.string.player_aspect)} · $aspectLabel"
    val settingsHint = stringResource(R.string.player_settings)
    val lockHint = stringResource(R.string.player_lock)

    val buttonSize = if (isTv) 48.dp else 42.dp
    val showChapters = state.chapters.isNotEmpty() || state.discTitles.size > 1
    val lockFocus = remember { FocusRequester() }
    val chaptersFocus = remember { FocusRequester() }
    val aspectFocus = remember { FocusRequester() }
    val speedFocus = remember { FocusRequester() }
    val subtitlesFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left side: subtle active/focused button hint
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (!focusedHint.isNullOrBlank()) {
                Text(
                    text = focusedHint,
                    style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
                    color = Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Right side: sleek circular icon buttons with explicit closed D-pad chain
        Row(
            horizontalArrangement = Arrangement.spacedBy(if (isTv) 12.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isTv) {
                CircularHudButton(
                    iconRes = R.drawable.ic_player_lock,
                    contentDescription = lockHint,
                    size = buttonSize,
                    modifier = Modifier
                        .focusRequester(lockFocus)
                        .focusProperties {
                            up = upFocus
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = if (showChapters) chaptersFocus else aspectFocus
                        },
                    onFocusChange = { if (it) onFocusHint(lockHint) },
                    onClick = onToggleLock,
                )
            }
            if (showChapters) {
                CircularHudButton(
                    iconRes = R.drawable.ic_player_chapters,
                    contentDescription = chaptersHint,
                    size = buttonSize,
                    modifier = Modifier
                        .focusRequester(chaptersFocus)
                        .focusProperties {
                            up = upFocus
                            down = FocusRequester.Cancel
                            left = if (!isTv) lockFocus else FocusRequester.Cancel
                            right = aspectFocus
                        },
                    onFocusChange = { if (it) onFocusHint(chaptersHint) },
                    onClick = { onOpenPanel(PlayerPanel.CHAPTERS) },
                )
            }
            CircularHudButton(
                iconRes = R.drawable.ic_player_aspect,
                contentDescription = aspectHint,
                size = buttonSize,
                active = state.settings.scaleMode != VideoScaleMode.FIT,
                modifier = Modifier
                    .focusRequester(aspectFocus)
                    .focusProperties {
                        up = upFocus
                        down = FocusRequester.Cancel
                        left = when {
                            showChapters -> chaptersFocus
                            !isTv -> lockFocus
                            else -> FocusRequester.Cancel
                        }
                        right = speedFocus
                    },
                onFocusChange = { if (it) onFocusHint(aspectHint) },
                onClick = onAspectClick,
            )
            CircularHudButton(
                iconRes = R.drawable.ic_player_speed,
                contentDescription = speedHint,
                size = buttonSize,
                active = abs(state.playbackSpeed - 1.0f) >= 0.02f,
                modifier = Modifier
                    .focusRequester(speedFocus)
                    .focusProperties {
                        up = upFocus
                        down = FocusRequester.Cancel
                        left = aspectFocus
                        right = firstFocus
                    },
                onFocusChange = { if (it) onFocusHint(speedHint) },
                onClick = { onOpenPanel(PlayerPanel.SPEED) },
            )
            CircularHudButton(
                iconRes = R.drawable.ic_player_audio,
                contentDescription = audioHint,
                size = buttonSize,
                active = activeAudio != null,
                modifier = Modifier
                    .focusRequester(firstFocus)
                    .focusProperties {
                        up = upFocus
                        down = FocusRequester.Cancel
                        left = speedFocus
                        right = subtitlesFocus
                    },
                onFocusChange = { if (it) onFocusHint(audioHint) },
                onClick = { onOpenPanel(PlayerPanel.AUDIO) },
            )
            CircularHudButton(
                iconRes = R.drawable.ic_player_subtitles,
                contentDescription = subHint,
                size = buttonSize,
                active = state.subtitleMode != SubtitleMode.OFF && activeSub != null,
                modifier = Modifier
                    .focusRequester(subtitlesFocus)
                    .focusProperties {
                        up = upFocus
                        down = FocusRequester.Cancel
                        left = firstFocus
                        right = settingsFocus
                    },
                onFocusChange = { if (it) onFocusHint(subHint) },
                onClick = { onOpenPanel(PlayerPanel.SUBTITLES) },
            )
            CircularHudButton(
                iconRes = R.drawable.ic_player_settings,
                contentDescription = settingsHint,
                size = buttonSize,
                modifier = Modifier
                    .focusRequester(settingsFocus)
                    .focusProperties {
                        up = upFocus
                        down = FocusRequester.Cancel
                        left = subtitlesFocus
                        right = FocusRequester.Cancel
                    },
                onFocusChange = { if (it) onFocusHint(settingsHint) },
                onClick = { onOpenPanel(PlayerPanel.SETTINGS) },
            )
        }
    }
}

@Composable
private fun CircularHudButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    size: Dp,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = LocalFocusPalette.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.12f else 1f,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "circleBtnScale",
    )
    val bg by animateColorAsState(
        targetValue = when {
            focused -> palette.ring
            active -> Color(0x40FFFFFF)
            else -> Color(0x66101520)
        },
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "circleBtnBg",
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            focused -> palette.onPrimary
            active -> Accent
            else -> Color.White.copy(alpha = 0.92f)
        },
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "circleBtnTint",
    )
    val borderColor = when {
        focused -> palette.ring
        active -> Accent.copy(alpha = 0.55f)
        else -> Color(0x38FFFFFF)
    }

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .onFocusChanged {
                val activeFocus = it.isFocused || it.hasFocus
                focused = activeFocus
                onFocusChange?.invoke(activeFocus)
            }
            .clip(CircleShape)
            .background(bg, CircleShape)
            .border(if (focused) 2.dp else 1.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(size * 0.46f),
        )
        if (active && !focused) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(Accent),
            )
        }
    }
}

@Composable
private fun EpisodeTransportButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    focusRequester: FocusRequester,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    downFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val palette = LocalFocusPalette.current
    val isTv = LocalIsTv.current
    val btnSize = if (isTv) 58.dp else 52.dp
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.10f else 1f,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "epScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused) palette.ring else Color(0x88101520),
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "epBg",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) palette.onPrimary else Color.White,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "epTint",
    )

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(btnSize)
            .scale(scale)
            .alpha(if (enabled) 1f else 0.30f)
            .focusRequester(focusRequester)
            .focusProperties {
                canFocus = enabled
                left = leftFocus
                right = rightFocus
                down = downFocus
            }
            .onFocusChanged {
                val activeFocus = it.isFocused || it.hasFocus
                focused = activeFocus
                if (activeFocus) onFocused()
            }
            .clip(CircleShape)
            .background(bg, CircleShape)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) palette.ring else Color(0x40FFFFFF),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun CenterPlayPauseButton(
    isPlaying: Boolean,
    isBuffering: Boolean,
    focusRequester: FocusRequester,
    leftFocus: FocusRequester,
    rightFocus: FocusRequester,
    downFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val palette = LocalFocusPalette.current
    val size = if (LocalIsTv.current) 82.dp else 72.dp
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.10f else 1f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "playScale",
    )
    val bg by animateColorAsState(
        targetValue = if (focused) palette.ring else Color(0xB8111622),
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "playBg",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused) palette.onPrimary else Color.White,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "playTint",
    )

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .focusRequester(focusRequester)
            .focusProperties {
                left = leftFocus
                right = rightFocus
                down = downFocus
            }
            .onFocusChanged {
                val activeFocus = it.isFocused || it.hasFocus
                focused = activeFocus
                if (activeFocus) onFocused()
            }
            .clip(CircleShape)
            .background(bg, CircleShape)
            .border(
                width = if (focused) 2.5.dp else 1.5.dp,
                color = if (focused) palette.ring else Color(0x4DFFFFFF),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    onClick()
                    focusRequester.tryFocus()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (isBuffering) {
            CircularProgressIndicator(
                modifier = Modifier.size(size - 6.dp),
                color = if (focused) palette.onPrimary else Accent,
                strokeWidth = 2.5.dp,
            )
        }
        Icon(
            painter = painterResource(if (isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play),
            contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.player_play),
            tint = iconTint,
            modifier = Modifier.size(if (LocalIsTv.current) 38.dp else 34.dp),
        )
    }
}

@Composable
private fun QualityPill(badge: QualityBadge) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (badge.highlighted) Accent.copy(alpha = 0.22f) else Color(0x3DFFFFFF),
            )
            .border(
                width = 1.dp,
                color = if (badge.highlighted) Accent.copy(alpha = 0.6f) else Color(0x28FFFFFF),
                shape = RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = badge.text,
            style = MaterialTheme.typography.labelSmall.merge(TabularStyle),
            color = if (badge.highlighted) Accent else Color.White.copy(alpha = 0.92f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun FloatingPill(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(PillShape)
            .background(Color(0xD9111620))
            .border(1.dp, Color(0x38FFFFFF), PillShape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PlayerErrorCard(
    message: String,
    canTrySoftware: Boolean,
    onRetry: () -> Unit,
    onTrySoftware: () -> Unit,
    onExternal: () -> Unit,
    onExit: () -> Unit,
) {
    val retryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(60)
        retryFocus.tryFocus()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF141922))
                .border(1.dp, Color(0xFF2B374B), RoundedCornerShape(18.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.player_error_title),
                style = MaterialTheme.typography.titleLarge,
                color = Ink,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = Soft,
            )
            Spacer(Modifier.height(4.dp))
            Action(
                label = stringResource(R.string.player_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth().focusRequester(retryFocus),
                primary = true,
                compact = true,
            )
            if (canTrySoftware) {
                Action(
                    label = stringResource(R.string.player_try_software),
                    onClick = onTrySoftware,
                    modifier = Modifier.fillMaxWidth(),
                    compact = true,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Action(
                    label = stringResource(R.string.player_external),
                    onClick = onExternal,
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
                Action(
                    label = stringResource(R.string.player_exit),
                    onClick = onExit,
                    modifier = Modifier.weight(1f),
                    subtle = true,
                    compact = true,
                )
            }
        }
    }
}
