package org.crabplay.player.ui

import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.crabplay.api.PlaybackCache
import org.crabplay.player.disc.PlayerChapter
import org.crabplay.ui.Accent
import org.crabplay.ui.LocalIsTv
import org.crabplay.ui.TabularStyle

private val CacheStripColor = Color(0xFF45E4C4)

internal fun formatPlayerTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L) / 1000L
    return DateUtils.formatElapsedTime(safe)
}

@Composable
internal fun PlayerSeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    cache: PlaybackCache?,
    chapters: List<PlayerChapter>,
    seekStepMs: Long,
    focusRequester: FocusRequester,
    upFocus: FocusRequester,
    downFocus: FocusRequester,
    onScrubStart: () -> Unit,
    onScrubEnd: (Long) -> Unit,
    onStepSeek: (Long) -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = Accent
    val isTv = LocalIsTv.current
    var showRemaining by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var lastDpadSeekAt by remember { mutableLongStateOf(0L) }
    var dpadStreak by remember { mutableLongStateOf(0L) }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val playedFraction = if (dragging) {
        dragFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (durationMs > 0L) {
        (bufferedMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayPosMs = if (dragging && durationMs > 0L) {
        (dragFraction * durationMs).toLong()
    } else {
        positionMs
    }
    val activeChapter = remember(chapters, displayPosMs) {
        chapters.lastOrNull { it.positionMs <= displayPosMs + 500L }
    }

    val active = focused || dragging
    val trackHeight by animateDpAsState(
        targetValue = if (active) 6.5.dp else 4.dp,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "seekTrackHeight",
    )
    val thumbRadius by animateFloatAsState(
        targetValue = if (active) 11.5f else 5.5f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "seekThumbRadius",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (active) 0.28f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "seekHaloAlpha",
    )
    val timeColor by animateColorAsState(
        targetValue = if (active) accent else Color.White,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "seekTimeColor",
    )

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = formatPlayerTime(displayPosMs),
                    style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
                    color = timeColor,
                    fontWeight = FontWeight.SemiBold,
                )
                if (activeChapter != null) {
                    Text(
                        text = activeChapter.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                    )
                }
            }

            if (durationMs > 0L) {
                val rightLabel = if (showRemaining) {
                    "-${formatPlayerTime((durationMs - displayPosMs).coerceAtLeast(0L))}"
                } else {
                    formatPlayerTime(durationMs)
                }
                Text(
                    text = rightLabel,
                    style = MaterialTheme.typography.labelLarge.merge(TabularStyle),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = if (isTv) 15.sp else 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            showRemaining = !showRemaining
                            onInteraction()
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        // Clean borderless focusable track: focus enlarges the scrubber cursor cleanly without any box outline.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isTv) 38.dp else 34.dp)
                .focusRequester(focusRequester)
                .focusProperties {
                    up = upFocus
                    down = downFocus
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onInteraction()
                }
                .focusable()
                .onPreviewKeyEvent { event ->
                    val dir = when (event.key) {
                        Key.DirectionLeft -> -1L
                        Key.DirectionRight -> 1L
                        else -> return@onPreviewKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyUp) {
                        onInteraction()
                        return@onPreviewKeyEvent true
                    }
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    onInteraction()
                    if (durationMs <= 0L) return@onPreviewKeyEvent true
                    val now = android.os.SystemClock.elapsedRealtime()
                    dpadStreak = if (now - lastDpadSeekAt < 450L) dpadStreak + 1L else 1L
                    lastDpadSeekAt = now
                    val multiplier = when {
                        dpadStreak >= 12L -> 6L
                        dpadStreak >= 6L -> 3L
                        else -> 1L
                    }
                    onStepSeek(dir * seekStepMs * multiplier)
                    true
                }
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        onInteraction()
                        onScrubEnd((frac * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            dragFraction = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                            onScrubStart()
                            onInteraction()
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                            onInteraction()
                        },
                        onDragEnd = {
                            dragging = false
                            onScrubEnd((dragFraction * durationMs).toLong())
                        },
                        onDragCancel = {
                            dragging = false
                            onScrubEnd(positionMs)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(34.dp)) {
                val edgePad = 12.dp.toPx()
                val usableWidth = (size.width - edgePad * 2f).coerceAtLeast(1f)
                val barHeight = trackHeight.toPx()
                val centerY = size.height * 0.44f
                val barTop = centerY - barHeight / 2f
                val radius = CornerRadius(barHeight / 2f, barHeight / 2f)

                // Background rail
                drawRoundRect(
                    color = Color.White.copy(alpha = if (active) 0.30f else 0.22f),
                    topLeft = Offset(edgePad, barTop),
                    size = Size(usableWidth, barHeight),
                    cornerRadius = radius,
                )

                // Buffered progress
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.46f),
                        topLeft = Offset(edgePad, barTop),
                        size = Size(usableWidth * bufferedFraction, barHeight),
                        cornerRadius = radius,
                    )
                }

                // Played progress
                val playedWidth = usableWidth * playedFraction
                if (playedWidth > 0f) {
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(edgePad, barTop),
                        size = Size(playedWidth, barHeight),
                        cornerRadius = radius,
                    )
                }

                // Chapter tick notches
                if (durationMs > 0L && chapters.size > 1) {
                    for (chapter in chapters) {
                        if (chapter.positionMs <= 0L || chapter.positionMs >= durationMs) continue
                        val x = edgePad + usableWidth * (chapter.positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        drawLine(
                            color = Color(0xCC0D1016),
                            start = Offset(x, barTop),
                            end = Offset(x, barTop + barHeight),
                            strokeWidth = 2.dp.toPx(),
                        )
                    }
                }

                // Live CrabServer torrent cache map directly beneath the scrub bar
                if (cache != null && cache.fileLength > 0L && cache.ranges.isNotEmpty()) {
                    val stripTop = centerY + barHeight / 2f + 5.dp.toPx()
                    val stripHeight = 2.5.dp.toPx()
                    val scale = usableWidth / cache.fileLength.toFloat()
                    val minSeg = 2.dp.toPx()
                    for (range in cache.ranges) {
                        val x = edgePad + (range.start * scale).coerceIn(0f, usableWidth)
                        val end = edgePad + (range.end * scale).coerceIn(0f, usableWidth)
                        val w = maxOf(end - x, minSeg).coerceAtMost(edgePad + usableWidth - x)
                        drawRoundRect(
                            color = CacheStripColor,
                            topLeft = Offset(x, stripTop),
                            size = Size(w, stripHeight),
                            cornerRadius = CornerRadius(stripHeight / 2f, stripHeight / 2f),
                        )
                    }
                }

                // Enlarging cursor/thumb with soft glow halo on focus
                val thumbPx = thumbRadius.dp.toPx()
                val thumbX = (edgePad + playedWidth).coerceIn(edgePad, edgePad + usableWidth)
                if (haloAlpha > 0.01f) {
                    drawCircle(
                        color = accent.copy(alpha = haloAlpha),
                        radius = thumbPx + 6.dp.toPx(),
                        center = Offset(thumbX, centerY),
                    )
                }
                drawCircle(
                    color = Color.Black.copy(alpha = 0.42f),
                    radius = thumbPx + 1.5.dp.toPx(),
                    center = Offset(thumbX, centerY),
                )
                drawCircle(
                    color = accent,
                    radius = thumbPx,
                    center = Offset(thumbX, centerY),
                )
                if (active) {
                    drawCircle(
                        color = Color.White,
                        radius = (thumbPx * 0.42f),
                        center = Offset(thumbX, centerY),
                    )
                }
            }
        }
    }
}
