package org.crabplay.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import org.crabplay.LibraryModel
import org.crabplay.PlaybackRequest
import org.crabplay.R
import org.crabplay.api.ApiException
import org.crabplay.api.Torrent
import org.crabplay.api.TorrentFile
import org.crabplay.explanation
import org.crabplay.player.PlayerActivity
import org.crabplay.player.awaitFiles
import org.crabplay.player.playableFiles
import org.crabplay.player.prepareStream
import org.crabplay.updates.ModuleInstaller
import java.io.IOException

private val BufferCanvas = Color(0xFF141619)
private val BufferScrimBase = Color(0xFF0C0E11)

@Composable
internal fun OpenTorrentScreen(model: LibraryModel, request: PlaybackRequest, finish: (Boolean) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val client = model.api
    val isTv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK ==
        Configuration.UI_MODE_TYPE_TELEVISION
    var choice by remember { mutableStateOf(if (request.choose) "ask" else model.playerChoice) }
    var selected by remember(client) { mutableStateOf<TorrentFile?>(null) }
    var torrent by remember(client) { mutableStateOf<Torrent?>(null) }
    var files by remember(client) { mutableStateOf(emptyList<TorrentFile>()) }
    var buffer by remember(client) { mutableStateOf<Torrent?>(null) }
    var openingPlayer by remember(client) { mutableStateOf(false) }
    var error by remember(client) { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var cancelled by remember { mutableStateOf(false) }
    val cancel: () -> Unit = {
        cancelled = true
        finish(false)
    }
    BackHandler { cancel() }

    val artwork = request.artwork.takeIf { model.showCovers }
    var backdrop by remember(artwork) { mutableStateOf<ImageBitmap?>(null) }
    var logo by remember(artwork) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(artwork, retry) {
        artwork?.load(
            showBackdrop = { url ->
                context.loadArtwork(url, 1280, 720) { backdrop = it }
            },
            showLogo = { url ->
                context.loadArtwork(url, 1024, 512) { logo = it }
            },
        )
    }

    LaunchedEffect(client, choice, selected, retry, cancelled) {
        if (client == null || choice == "ask" || cancelled) return@LaunchedEffect
        error = 0
        buffer = null
        openingPlayer = false
        try {
            val item = torrent ?: client.awaitFiles(
                request.open(client, context.contentResolver, model.torrents)
            ).also { torrent = it }
            val candidates = playableFiles(item.files, request.index)
            if (candidates.isEmpty()) {
                error = R.string.no_media_files
                return@LaunchedEffect
            }
            val file = selected ?: candidates.singleOrNull()
            if (file == null) {
                files = candidates
                return@LaunchedEffect
            }
            files = emptyList()
            buffer = item
            client.prepareStream(item.hash, file.id, external = choice != "internal") {
                buffer = it
            }
            // Smart start can hand off a partial piece with both byte counters at zero.
            openingPlayer = true
            val url = client.streamUrl(item.hash, file)
            val title = if (candidates.size == 1) request.title.ifBlank { file.name } else file.name
            val settings = if (choice == "internal") model.playbackSettings(client) else null
            val sync = settings?.trackTimecode == true
            val resume = if (sync && choice == "internal") {
                try {
                    client.positions(item.hash)[file.id] ?: 0L
                } catch (_: IOException) {
                    0L
                }
            } else {
                0L
            }
            // Do not open a player over another app if the user left during buffering.
            owner.lifecycle.withResumed {
                if (cancelled) return@withResumed
                if (choice == "internal") {
                    val isDisc = org.crabplay.player.detectDiscFolder(item.files, file) != null
                    val intent = PlayerActivity.intent(
                        context, client, url, title, "${item.hash}:${file.id}", file.length,
                        syncAddress = client.baseUrl.takeIf { sync && settings?.canEditLibrary == true },
                        resumeMs = resume,
                        hash = item.hash,
                        torrentFiles = item.files,
                        targetFile = file,
                        openAsDisc = isDisc,
                        artwork = artwork,
                        logo = logo,
                    )
                    context.startActivity(intent)
                    finish(true)
                } else if (PlayerActivity.openExternal(context, client, url, title, file.length, choice)) {
                    finish(true)
                } else {
                    if (model.playerChoice == choice) model.choosePlayer("ask")
                    choice = "ask"
                }
            }
        } catch (_: TimeoutCancellationException) {
            error = R.string.play_timeout
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error = when {
                failure is ApiException && failure.code in setOf(401, 403, 503) -> failure.explanation()
                failure is SecurityException -> R.string.file_error
                buffer != null -> R.string.prepare_failed
                else -> R.string.failed_metadata
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isTv || maxWidth >= 600.dp
        PlayTheme(wide = wide, theme = "dark", isTv = isTv, focusColor = model.focusColor) {
            ModuleInstaller(model)
            if (choice == "ask") {
                Box(Modifier.fillMaxSize().background(BufferCanvas))
                if (!cancelled) PlayerPicker(model, false, cancel) { choice = it }
                return@PlayTheme
            }

            val background = backdrop
            val previewPoster = remember(artwork, torrent?.poster) {
                artwork?.previewPoster(torrent?.poster)
            }
            val displayTitle = request.title.ifBlank {
                torrent?.displayTitle?.takeIf { it.isNotBlank() }
                    ?: selected?.name
                    ?: stringResource(R.string.preparing_stream)
            }

            Box(Modifier.fillMaxSize().background(BufferCanvas)) {
                if (background != null) {
                    Image(
                        bitmap = background,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else if (previewPoster != null) {
                    AsyncImage(
                        model = previewPoster,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to BufferScrimBase.copy(alpha = 0.36f),
                                0.48f to BufferScrimBase.copy(alpha = 0.69f),
                                1f to BufferScrimBase.copy(alpha = 0.94f),
                            ),
                        ),
                )

                when {
                    client == null && !model.connecting -> {
                        val install = !model.localInstalled && model.remote.isEmpty()
                        BufferErrorState(
                            title = displayTitle,
                            message = stringResource(model.connectionError.takeIf { it != 0 } ?: R.string.stopped),
                            actionLabel = stringResource(if (install) R.string.install_server else R.string.retry),
                            onAction = if (install) model::installServer else model::reconnect,
                            onCancel = cancel,
                            isTv = isTv,
                        )
                    }

                    error != 0 -> {
                        BufferErrorState(
                            title = displayTitle,
                            message = stringResource(error),
                            actionLabel = stringResource(R.string.retry),
                            onAction = {
                                torrent = null
                                retry++
                            },
                            onCancel = cancel,
                            isTv = isTv,
                        )
                    }

                    files.isNotEmpty() -> {
                        BufferEpisodePicker(
                            title = displayTitle,
                            files = files,
                            isTv = isTv,
                            onSelect = { selected = it },
                            onCancel = cancel,
                        )
                    }

                    else -> BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                        BufferProgressView(
                            title = displayTitle,
                            logo = logo,
                            item = buffer,
                            connecting = model.connecting || client == null,
                            openingPlayer = openingPlayer,
                            width = maxWidth,
                            height = maxHeight,
                            onCancel = cancel,
                        )
                    }
                }
            }
        }
    }
}

private suspend fun Context.loadArtwork(
    url: String,
    width: Int,
    height: Int,
    show: (ImageBitmap) -> Unit,
): Boolean {
    val request = ImageRequest.Builder(this)
        .data(url)
        .decoderFactory(SvgDecoder.Factory())
        .size(width, height)
        .scale(Scale.FIT)
        .build()
    val result = imageLoader.execute(request) as? SuccessResult ?: return false
    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return false
    show(bitmap.asImageBitmap())
    return true
}

@Composable
private fun BufferProgressView(
    title: String,
    logo: ImageBitmap?,
    item: Torrent?,
    connecting: Boolean,
    openingPlayer: Boolean,
    width: Dp,
    height: Dp,
    onCancel: () -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val wide = width >= 540.dp
    val compact = height / fontScale < (if (wide) 460.dp else 500.dp)
    val showTips = height / fontScale >= (if (wide) 320.dp else 410.dp)
    val largeText = !compact && width / fontScale >= 720.dp

    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { revealed = true }
    val contentAlpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "bufferFade",
    )
    val contentShift by animateFloatAsState(
        targetValue = if (revealed) 0f else 20f,
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "bufferRise",
    )

    val rawPercent = when {
        openingPlayer -> 1f
        item == null || item.preloadSize <= 0L -> 0f
        else -> (item.preloadedBytes.toFloat() / item.preloadSize.toFloat()).coerceIn(0f, 1f)
    }
    val percentText = when {
        openingPlayer -> stringResource(R.string.preload_ready)
        item == null || item.preloadSize <= 0L -> "—"
        else -> "${(rawPercent * 100f).toInt()}%"
    }
    val animatedFraction by animateFloatAsState(
        targetValue = rawPercent,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "bufferReveal",
    )

    val descr = when {
        connecting -> stringResource(R.string.starting)
        item == null -> stringResource(R.string.metadata)
        openingPlayer -> stringResource(R.string.preload_opening)
        item.stat == 2 && item.preloadedBytes == 0L && item.downloadSpeed > 0L ->
            stringResource(R.string.preload_first_piece)
        else -> stringResource(R.string.preload_descr)
    }

    val speedText = when {
        item == null -> "—"
        else -> {
            val mbps = item.downloadSpeed * 8.0 / 1_000_000.0
            stringResource(R.string.preload_speed_mbps, mbps)
        }
    }
    val verifiedText = when {
        item == null || item.preloadSize <= 0L -> "—"
        else -> stringResource(
            R.string.preparing_bytes,
            formatSize(item.preloadedBytes),
            formatSize(item.preloadSize),
        )
    }
    val peersText = when {
        item == null -> "—"
        else -> stringResource(R.string.preload_peer_counts, item.activePeers, item.connectedSeeders)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = if (largeText) 40.dp else 20.dp,
                vertical = if (compact) 12.dp else 24.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 760.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = contentAlpha
                    translationY = contentShift
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BufferArtwork(
                title = title,
                logo = logo,
                fraction = animatedFraction,
                wide = wide,
                compact = compact,
            )

            Spacer(Modifier.height(if (compact) 10.dp else 20.dp))

            Text(
                text = descr,
                modifier = Modifier.widthIn(max = 520.dp),
                color = Color.White.copy(alpha = 0.92f),
                fontSize = if (largeText) 19.sp else 15.sp,
                lineHeight = if (largeText) 27.sp else 22.sp,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(if (compact) 14.dp else 28.dp))

            BufferStatsStrip(
                percent = percentText,
                speed = speedText,
                verified = verifiedText,
                peers = peersText,
                wide = wide,
                largeText = largeText,
            )
        }

        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
        ) {
            if (showTips && !openingPlayer) {
                BufferTips(
                    waitingForData = item == null || (item.preloadedBytes == 0L && item.downloadSpeed == 0L),
                    wide = wide,
                    largeText = largeText,
                )
            }

            BackHintButton(onClick = onCancel)
        }
    }
}

@Composable
private fun BufferTips(waitingForData: Boolean, wide: Boolean, largeText: Boolean) {
    val tips = if (waitingForData) waitingTips else bufferTips
    var index by remember(tips) { mutableIntStateOf(0) }
    LaunchedEffect(tips) {
        while (true) {
            delay(12_000)
            index = (index + 1) % tips.size
        }
    }

    Crossfade(targetState = tips[index], animationSpec = tween(250), label = "tipFade") { current ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lightbulb),
                    contentDescription = null,
                    tint = Ink,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(current.title),
                    color = Accent,
                    fontSize = if (largeText) 18.sp else 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(current.body),
                color = Ink.copy(alpha = 0.86f),
                fontSize = if (largeText) 16.sp else 14.sp,
                lineHeight = if (largeText) 22.sp else 20.sp,
                minLines = if (wide) 2 else 3,
                style = TextStyle(lineBreak = LineBreak.Heading),
                textAlign = TextAlign.Center,
            )
        }
    }
}

private data class BufferTip(@get:StringRes val title: Int, @get:StringRes val body: Int)

private val progressTip = BufferTip(R.string.tip_progress_title, R.string.tip_progress)
private val waitingTips = listOf(
    progressTip,
    BufferTip(R.string.tip_waiting_title, R.string.tip_waiting),
)
private val bufferTips = listOf(
    progressTip,
    BufferTip(R.string.tip_seeds_title, R.string.tip_seeds),
    BufferTip(R.string.tip_speed_title, R.string.tip_speed),
    BufferTip(R.string.tip_pauses_title, R.string.tip_pauses),
)

@Composable
private fun BufferArtwork(
    title: String,
    logo: ImageBitmap?,
    fraction: Float,
    wide: Boolean,
    compact: Boolean,
) {
    val height = when {
        compact -> 68.dp
        wide -> 128.dp
        else -> 96.dp
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics { contentDescription = title },
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            // Fit the clipping bounds to the image, excluding any space on either side.
            val bounds = Modifier
                .widthIn(max = if (wide) 440.dp else 320.dp)
                .aspectRatio(logo.width.toFloat() / logo.height)
            Image(logo, contentDescription = null, modifier = bounds, alpha = 0.4f)
            Image(logo, contentDescription = null, modifier = bounds.reveal(fraction))
            return@Box
        }
        ProgressRevealTitle(title, fraction, wide, compact)
    }
}

private fun Modifier.reveal(fraction: Float) = drawWithContent {
    val right = size.width * fraction.coerceIn(0f, 1f)
    if (right > 0f) {
        clipRect(right = right) { this@drawWithContent.drawContent() }
    }
}

@Composable
private fun ProgressRevealTitle(
    title: String,
    fraction: Float,
    wide: Boolean,
    compact: Boolean,
) {
    val fontSize = when {
        compact -> 30.sp
        wide -> 46.sp
        else -> 32.sp
    }
    val lineHeight = when {
        compact -> 34.sp
        wide -> 52.sp
        else -> 37.sp
    }
    val style = TextStyle(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-1.1).sp,
        textAlign = TextAlign.Center,
    )

    Box(
        modifier = Modifier.widthIn(max = 640.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = style,
            color = Color.White.copy(alpha = 0.52f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = title,
            style = style,
            color = Accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.reveal(fraction),
        )
    }
}

@Composable
private fun BufferStatsStrip(
    percent: String,
    speed: String,
    verified: String,
    peers: String,
    wide: Boolean,
    largeText: Boolean,
) {
    val dividerColor = Color.White.copy(alpha = 0.20f)
    if (wide) {
        Row(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatColumn(
                label = stringResource(R.string.preparing_stream),
                value = percent,
                valueColor = Accent,
                largeText = largeText,
                modifier = Modifier.weight(1.1f),
            )
            StatVerticalDivider(dividerColor)
            StatColumn(
                label = stringResource(R.string.preload_speed),
                value = speed,
                largeText = largeText,
                modifier = Modifier.weight(1.35f),
            )
            StatVerticalDivider(dividerColor)
            StatColumn(
                label = stringResource(R.string.preload_verified),
                value = verified,
                largeText = largeText,
                modifier = Modifier.weight(1.65f),
            )
            StatVerticalDivider(dividerColor)
            StatColumn(
                label = stringResource(R.string.preload_peers),
                value = peers,
                largeText = largeText,
                modifier = Modifier.weight(0.9f),
            )
        }
    } else {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatColumn(
                    label = stringResource(R.string.preparing_stream),
                    value = percent,
                    valueColor = Accent,
                    modifier = Modifier.weight(1f),
                )
                StatVerticalDivider(dividerColor)
                StatColumn(
                    label = stringResource(R.string.preload_speed),
                    value = speed,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatColumn(
                    label = stringResource(R.string.preload_verified),
                    value = verified,
                    modifier = Modifier.weight(1f),
                )
                StatVerticalDivider(dividerColor)
                StatColumn(
                    label = stringResource(R.string.preload_peers),
                    value = peers,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StatColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    largeText: Boolean = false,
    valueColor: Color = Color.White,
) {
    Column(
        modifier = modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.70f),
            fontSize = if (largeText) 14.sp else 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            color = valueColor,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 14.sp,
                maxFontSize = if (largeText) 22.sp else 18.sp,
                stepSize = 1.sp,
            ),
            style = TextStyle(
                lineHeight = if (largeText) 28.sp else 23.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatVerticalDivider(color: Color) {
    Box(
        Modifier
            .width(1.dp)
            .height(42.dp)
            .background(color),
    )
}

@Composable
private fun BackHintButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fg = if (focused) Color.White else Color.White.copy(alpha = 0.8f)
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) Color.White.copy(alpha = 0.16f) else Color.Transparent, shape)
            .drawFocusRing(focused = focused, shape = shape, role = FocusRole.Surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 28.dp, height = 22.dp)
                .border(1.dp, fg, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = stringResource(if (LocalIsTv.current) R.string.preload_hint_back else R.string.cancel),
            color = fg,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun BufferErrorState(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    onCancel: () -> Unit,
    isTv: Boolean,
) {
    val retryFocus = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Spacer(Modifier.height(1.dp))
        Column(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
            )
            Action(
                label = actionLabel,
                onClick = onAction,
                modifier = Modifier.widthIn(min = 220.dp).focusRequester(retryFocus),
                primary = true,
            )
        }
        BackHintButton(onClick = onCancel)
    }
    if (isTv) LaunchedEffect(Unit) { runCatching { retryFocus.requestFocus() } }
}

@Composable
private fun BufferEpisodePicker(
    title: String,
    files: List<TorrentFile>,
    isTv: Boolean,
    onSelect: (TorrentFile) -> Unit,
    onCancel: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = if (isTv) 40.dp else 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.select_episode),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.72f),
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(files, key = { _, it -> it.id }) { index, file ->
                val mod = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier
                Row(
                    modifier = mod
                        .fillMaxWidth()
                        .pressable(
                            fill = Color.White.copy(alpha = 0.08f),
                            shape = Corners,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                            onClick = { onSelect(file) },
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.PlayArrow, null, tint = Accent, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatSize(file.length),
                            style = MaterialTheme.typography.bodyMedium.merge(TabularStyle),
                            color = Color.White.copy(alpha = 0.68f),
                        )
                    }
                }
                if (index == 0 && isTv) {
                    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
                }
            }
        }

        BackHintButton(onClick = onCancel)
    }
}
