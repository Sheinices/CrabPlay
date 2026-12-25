package org.crabplay.player

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.BitmapDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.SubtitleView
import coil.decode.SvgDecoder
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderManager
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderMode
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegMediaSourceFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.withFfmpegSubtitles
import io.github.anilbeesetti.nextlib.media3ext.renderer.subtitleDelayMilliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.crabplay.PlaybackArtwork
import org.crabplay.R
import org.crabplay.api.CrabApi
import org.crabplay.api.ServerLimit
import org.crabplay.api.TorrentFile
import org.crabplay.capacityMessage
import org.crabplay.diagnostics.PlaybackMeter
import org.crabplay.player.disc.DiscResolver
import org.crabplay.player.disc.DiscTitle
import org.crabplay.player.disc.PlayerChapter
import org.crabplay.player.disc.ResolvedDisc
import org.crabplay.player.disc.VirtualExtentDataSource
import org.crabplay.player.disc.VirtualSegment
import org.crabplay.player.ui.PlayerHudOverlay
import org.crabplay.player.ui.PlayerHudState
import org.crabplay.player.ui.PlayerPanel
import org.crabplay.ui.FocusAccent
import org.crabplay.ui.PlayTheme
import org.crabplay.ui.tryFocus
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal data class ExternalSubtitleSource(
    val id: String,
    val uri: Uri,
    val mimeType: String,
    val label: String,
    val language: String? = null,
)

internal data class PlayerLaunchContext(
    val client: CrabApi,
    val hash: String? = null,
    val torrentFiles: List<TorrentFile> = emptyList(),
    val targetFile: TorrentFile? = null,
    val openAsDisc: Boolean = false,
    val artwork: PlaybackArtwork? = null,
    val preloadedLogo: ImageBitmap? = null,
)

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity(), Player.Listener {
    private val playerScope = MainScope()
    private lateinit var preferences: PlayerPreferences
    private var playbackMeterState by mutableStateOf<PlaybackMeter?>(null)
    private val playbackMeter: PlaybackMeter get() = requireNotNull(playbackMeterState)
    private lateinit var playbackBuffer: PlaybackBuffer
    private lateinit var source: CrabApi
    private lateinit var stream: Uri
    private lateinit var historyKey: String
    private var currentFileLength = 0L
    private var currentTargetFile: TorrentFile? = null
    private var launchContext: PlayerLaunchContext? = null
    private var seriesEpisodes: List<TorrentFile> = emptyList()

    private var player: ExoPlayer? = null
    private var decoderManager: DecoderManager? = null
    private var surfaceView: SurfaceView? = null
    private var videoContainer: VideoSurfaceContainer? = null
    private var subtitleView: SubtitleView? = null
    private var checkpoint: Job? = null
    private var progressPoller: Job? = null
    private var autoHideJob: Job? = null
    private var seekPreviewJob: Job? = null
    private var feedbackJob: Job? = null
    private var discJob: Job? = null

    private var savedTracks: TrackSelectionParameters? = null
    private var playWhenReady = true
    private var reachedReady = false
    private var scrubbing = false
    private var resumeOverrideMs: Long? = null
    private var usingFfmpegExtractor = false
    private var triedFfmpegFallback = false
    private var forcedAutoApplied = false
    private var normalSpeedBeforeBoost = 1.0f
    private var currentBrightness = -1f

    // Disc & external subtitle state
    private var resolvedDisc: ResolvedDisc? = null
    private var virtualSegments: Map<Uri, List<VirtualSegment>> = emptyMap()
    private var externalSubtitles: MutableList<ExternalSubtitleSource> = mutableListOf()

    // Compose reactive UI state
    private var mediaTitle by mutableStateOf("")
    private var mediaLogo by mutableStateOf<ImageBitmap?>(null)
    private var isSeries by mutableStateOf(false)
    private var prevEpisode by mutableStateOf<TorrentFile?>(null)
    private var nextEpisode by mutableStateOf<TorrentFile?>(null)
    private var settings by mutableStateOf(PlayerSettings())
    private var capabilities by mutableStateOf(DeviceMediaCapabilities(emptySet(), false, emptyList()))
    private var controlsVisible by mutableStateOf(true)
    private var locked by mutableStateOf(false)
    private var activePanel by mutableStateOf<PlayerPanel?>(null)
    private var seekPreviewMs by mutableStateOf<Long?>(null)
    private var transientFeedback by mutableStateOf<String?>(null)
    private var statusBanner by mutableStateOf<String?>(null)
    private var errorMessage by mutableStateOf<String?>(null)
    private var canTrySoftwareFallback by mutableStateOf(false)

    private var isPlaying by mutableStateOf(false)
    private var isBuffering by mutableStateOf(true)
    private var positionMs by mutableLongStateOf(0L)
    private var bufferedMs by mutableLongStateOf(0L)
    private var durationMs by mutableLongStateOf(0L)
    private var playbackSpeed by mutableFloatStateOf(1.0f)
    private var subtitleDelayMs by mutableLongStateOf(0L)
    private var subtitleMode by mutableStateOf(SubtitleMode.OFF)
    private var videoRatio by mutableFloatStateOf(16f / 9f)

    private var badges by mutableStateOf<List<QualityBadge>>(emptyList())
    private var audioTracks by mutableStateOf<List<AudioTrackOption>>(emptyList())
    private var subtitleTracks by mutableStateOf<List<SubtitleTrackOption>>(emptyList())
    private var chapters by mutableStateOf<List<PlayerChapter>>(emptyList())
    private var discTitles by mutableStateOf<List<DiscTitle>>(emptyList())
    private var activeDiscTitleIndex by mutableIntStateOf(0)

    private val playPauseFocus = FocusRequester()
    private val seekBarFocus = FocusRequester()

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            addLocalExternalSubtitle(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        val key = intent.getStringExtra(EXTRA_KEY)
        val ctx = pendingLaunch
        pendingLaunch = null
        val client = ctx?.client ?: pendingClient.also { pendingClient = null }
        if (!isStream(uri) || key.isNullOrBlank() || client == null ||
            !uri.toString().startsWith("${client.baseUrl}/stream/")
        ) {
            Toast.makeText(this, R.string.player_invalid_url, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        launchContext = ctx
        source = client
        stream = requireNotNull(uri)
        historyKey = key
        currentFileLength = intent.getLongExtra(EXTRA_LENGTH, 0L)
        currentTargetFile = ctx?.targetFile
        mediaTitle = intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty()
        mediaLogo = ctx?.preloadedLogo
        playWhenReady = savedInstanceState?.getBoolean(STATE_PLAYING, true) ?: true

        val showCovers = getSharedPreferences("preferences", MODE_PRIVATE).getBoolean("covers", true)
        if (mediaLogo == null && showCovers) {
            ctx?.artwork?.let { artwork ->
                playerScope.launch {
                    artwork.loadLogo { url ->
                        loadLogoBitmap(url)?.also { mediaLogo = it } != null
                    }
                }
            }
        }

        preferences = PlayerPreferences(this)
        settings = preferences.load()
        capabilities = MediaCapabilities.detect(this)
        subtitleMode = if (settings.autoForcedSubtitles) SubtitleMode.FORCED_ONLY else SubtitleMode.OFF

        playbackMeterState = PlaybackMeter(
            context = this,
            fileKey = historyKey,
            name = mediaTitle,
            source = source,
            length = currentFileLength,
        )

        refreshSeriesState()
        discoverTorrentSubtitles()

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawableResource(android.R.color.black)

        val focusColorId = getSharedPreferences("preferences", MODE_PRIVATE)
            .getString("focusColor", FocusAccent.White.id)
            .orEmpty()

        setContent {
            val isTv = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK ==
                Configuration.UI_MODE_TYPE_TELEVISION
            BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
                val wide = isTv || maxWidth >= 600.dp
                PlayTheme(wide = wide, theme = "dark", isTv = isTv, focusColor = focusColorId) {
                    LaunchedEffect(controlsVisible, activePanel) {
                        playbackMeter.controls(controlsVisible || activePanel != null)
                        if (controlsVisible && activePanel == null && isTv && errorMessage == null) {
                            delay(24)
                            playPauseFocus.tryFocus()
                        }
                    }

                    BackHandler(enabled = activePanel != null || (controlsVisible && isTv && errorMessage == null)) {
                        if (activePanel != null) {
                            activePanel = null
                            scheduleAutoHide()
                        } else if (controlsVisible && isTv && errorMessage == null) {
                            controlsVisible = false
                            autoHideJob?.cancel()
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxSize()
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && controlsVisible && activePanel == null) {
                                    scheduleAutoHide()
                                }
                                false
                            },
                    ) {
                        // Hardware 4K / HDR / Dolby Vision SurfaceView + Media3/libass SubtitleView
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctxView ->
                                val container = VideoSurfaceContainer(ctxView).apply {
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    isFocusable = false
                                    isFocusableInTouchMode = false
                                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                                    surfaceView.isFocusable = false
                                    surfaceView.isFocusableInTouchMode = false
                                }
                                val subs = SubtitleView(ctxView).apply {
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    isFocusable = false
                                    isFocusableInTouchMode = false
                                    setUserDefaultStyle()
                                    setFractionalTextSize(settings.subtitleTextScale.fraction)
                                }
                                val host = FrameLayout(ctxView).apply {
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                    isFocusable = false
                                    isFocusableInTouchMode = false
                                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                                    addView(container)
                                    addView(subs)
                                }
                                videoContainer = container
                                surfaceView = container.surfaceView
                                subtitleView = subs
                                applyScaleMode(settings.scaleMode)
                                player?.setVideoSurfaceView(container.surfaceView)
                                host
                            },
                            update = {
                                applyScaleMode(settings.scaleMode)
                            },
                        )

                        val meter = playbackMeterState
                        val hudState = PlayerHudState(
                            title = mediaTitle,
                            logo = mediaLogo,
                            currentEpisodeTag = if (isSeries) currentTargetFile?.name?.let(::episodeLabel) else null,
                            badges = badges,
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            statusBanner = statusBanner,
                            positionMs = positionMs,
                            bufferedMs = bufferedMs,
                            durationMs = durationMs,
                            playbackSpeed = playbackSpeed,
                            cache = meter?.playbackCache,
                            overlayPinned = meter?.overlayVisible == true,
                            telemetry = meter?.telemetry ?: org.crabplay.diagnostics.PlaybackTelemetry(),
                            audioTracks = audioTracks,
                            subtitleTracks = subtitleTracks,
                            subtitleMode = subtitleMode,
                            subtitleDelayMs = subtitleDelayMs,
                            chapters = chapters,
                            discTitles = discTitles,
                            activeDiscTitleIndex = activeDiscTitleIndex,
                            isSeries = isSeries,
                            hasPrevEpisode = prevEpisode != null,
                            hasNextEpisode = nextEpisode != null,
                            settings = settings,
                            capabilities = capabilities,
                            errorMessage = errorMessage,
                            canTrySoftwareFallback = canTrySoftwareFallback,
                        )

                        PlayerHudOverlay(
                            state = hudState,
                            controlsVisible = controlsVisible,
                            locked = locked,
                            activePanel = activePanel,
                            seekPreviewMs = seekPreviewMs,
                            transientFeedback = transientFeedback,
                            playPauseFocus = playPauseFocus,
                            seekBarFocus = seekBarFocus,
                            onToggleControls = {
                                if (controlsVisible) {
                                    hideControls()
                                } else {
                                    showControls()
                                }
                            },
                            onHideControls = { hideControls() },
                            onInteraction = { scheduleAutoHide() },
                            onBack = { finish() },
                            onPlayPause = { togglePlayPause() },
                            onPreviousEpisode = { prevEpisode?.let(::switchToEpisode) },
                            onNextEpisode = { nextEpisode?.let(::switchToEpisode) },
                            onSeekBy = { delta -> seekBy(delta) },
                            onSeekTo = { target ->
                                scrubbing = false
                                seekTo(target)
                            },
                            onScrubStart = {
                                scrubbing = true
                                autoHideJob?.cancel()
                            },
                            onToggleLock = {
                                locked = !locked
                                if (locked) {
                                    hideControls()
                                    activePanel = null
                                    showFeedback(getString(R.string.player_locked_hint))
                                } else {
                                    showControls()
                                }
                            },
                            onOpenExternal = { switchPlayer() },
                            onOpenPanel = { panel ->
                                activePanel = panel
                                if (panel != null) {
                                    autoHideJob?.cancel()
                                } else {
                                    scheduleAutoHide()
                                }
                            },
                            onSelectAudio = { selectAudioTrack(it) },
                            onTogglePassthrough = { enabled ->
                                updateSettings(settings.copy(passthrough = enabled), rebuildEngine = true)
                            },
                            onSelectSubtitleMode = { mode -> applySubtitleMode(mode) },
                            onSelectSubtitleTrack = { selectSubtitleTrack(it) },
                            onChangeSubtitleDelay = { applySubtitleDelay(it) },
                            onPickExternalSubtitle = { launchSubtitlePicker() },
                            onSelectSubtitleScale = { scale ->
                                updateSettings(settings.copy(subtitleTextScale = scale), rebuildEngine = false)
                            },
                            onSeekToChapter = { ch ->
                                activePanel = null
                                seekTo(ch.positionMs)
                                showFeedback(ch.title)
                            },
                            onSelectDiscTitle = { index ->
                                activePanel = null
                                switchDiscTitle(index)
                            },
                            onSelectSpeed = { speed ->
                                applyPlaybackSpeed(speed)
                                activePanel = null
                            },
                            onCycleOrOpenAspect = {
                                if (isTv) {
                                    activePanel = PlayerPanel.ASPECT
                                } else {
                                    val next = settings.scaleMode.next()
                                    updateSettings(settings.copy(scaleMode = next), rebuildEngine = false)
                                    showFeedback(aspectLabel(next))
                                }
                            },
                            onSelectAspect = { mode ->
                                updateSettings(settings.copy(scaleMode = mode), rebuildEngine = false)
                                activePanel = null
                                showFeedback(aspectLabel(mode))
                            },
                            onUpdateSettings = { updated ->
                                val needsRebuild = updated.decoder != settings.decoder ||
                                    updated.passthrough != settings.passthrough ||
                                    updated.dv7Mode != settings.dv7Mode ||
                                    updated.frameRateMatching != settings.frameRateMatching
                                updateSettings(updated, rebuildEngine = needsRebuild)
                            },
                            onBoostSpeed = { active ->
                                val current = player ?: return@PlayerHudOverlay
                                if (active) {
                                    normalSpeedBeforeBoost = current.playbackParameters.speed
                                    current.playbackParameters = PlaybackParameters(2.0f)
                                    playbackSpeed = 2.0f
                                } else {
                                    current.playbackParameters = PlaybackParameters(normalSpeedBeforeBoost)
                                    playbackSpeed = normalSpeedBeforeBoost
                                }
                            },
                            onAdjustBrightness = { delta -> adjustBrightness(delta) },
                            onAdjustVolume = { delta -> adjustVolume(delta) },
                            onPinchScale = { mode ->
                                if (settings.scaleMode != mode) {
                                    updateSettings(settings.copy(scaleMode = mode), rebuildEngine = false)
                                    showFeedback(aspectLabel(mode))
                                }
                            },
                            onRetry = {
                                errorMessage = null
                                retryCurrentPlayback()
                            },
                            onTrySoftware = {
                                errorMessage = null
                                updateSettings(settings.copy(decoder = VideoDecoderPref.SOFTWARE), rebuildEngine = true)
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private suspend fun loadLogoBitmap(url: String): ImageBitmap? {
        val request = ImageRequest.Builder(this)
            .data(url)
            .decoderFactory(SvgDecoder.Factory())
            .size(1024, 512)
            .scale(Scale.FIT)
            .build()
        val result = imageLoader.execute(request) as? SuccessResult ?: return null
        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
        return bitmap.asImageBitmap()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        startPlaybackPipeline()
    }

    private fun startPlaybackPipeline() {
        discJob?.cancel()
        val ctx = launchContext
        val isIso = stream.path.orEmpty().endsWith(".iso", ignoreCase = true) ||
            ctx?.targetFile?.isIsoDisc() == true
        val discFolder: DiscFolderInfo? = if (ctx != null && ctx.openAsDisc && !isIso) {
            detectDiscFolder(ctx.torrentFiles, ctx.targetFile)
        } else {
            null
        }

        if (resolvedDisc == null && (isIso || discFolder != null)) {
            statusBanner = getString(R.string.player_reading_disc)
            isBuffering = true
            errorMessage = null
            discJob = playerScope.launch {
                try {
                    val disc = when {
                        isIso -> DiscResolver.resolveIso(
                            client = source,
                            isoUrl = stream.toString(),
                            isoLength = currentFileLength,
                        )
                        discFolder?.kind == DiscFolderKind.BDMV && ctx?.hash != null ->
                            DiscResolver.resolveBdmvFolder(source, ctx.hash, ctx.torrentFiles, discFolder.rootPrefix)
                        discFolder?.kind == DiscFolderKind.VIDEO_TS && ctx?.hash != null ->
                            DiscResolver.resolveVideoTsFolder(source, ctx.hash, ctx.torrentFiles, discFolder.rootPrefix)
                        else -> throw IOException("Unsupported disc layout")
                    }
                    resolvedDisc = disc
                    virtualSegments = disc.segmentMap
                    discTitles = disc.titles
                    activeDiscTitleIndex = 0
                    statusBanner = null
                    initializeExoPlayer()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    statusBanner = null
                    isBuffering = false
                    errorMessage = getString(R.string.player_error_disc)
                    canTrySoftwareFallback = false
                }
            }
        } else {
            initializeExoPlayer()
        }
    }

    private fun initializeExoPlayer(overrideStartMs: Long? = null) {
        releaseExoPlayer(keepResume = false)

        val okHttpFactory = OkHttpDataSource.Factory(streamClient)
            .setDefaultRequestProperties(source.mediaHeaders(stream.toString()))
            .setTransferListener(playbackMeter)
        val defaultFactory = DefaultDataSource.Factory(this, okHttpFactory)
        val virtualFactory = VirtualExtentDataSource.Factory(
            client = source,
            segmentResolver = { uri -> virtualSegments[uri] },
            fallbackFactory = defaultFactory,
        )
        val dataSourceFactory = BdavM2tsDataSource.Factory(virtualFactory)

        playbackBuffer = PlaybackBuffer(this)
        val decMode = CrabRenderersFactory.decoderModeFor(settings.decoder)
        val manager = DecoderManager(decMode, DecoderMode.AUTO)
        decoderManager = manager

        val renderersFactory = CrabRenderersFactory(this, settings, manager)
        val builder = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(playbackBuffer)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(settings.seekStepSeconds * 1000L)
            .setSeekForwardIncrementMs(settings.seekStepSeconds * 1000L)
            .setVideoChangeFrameRateStrategy(
                if (settings.frameRateMatching) {
                    C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
                } else {
                    C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                },
            )

        if (!usingFfmpegExtractor) {
            val baseMediaSourceFactory = DefaultMediaSourceFactory(
                dataSourceFactory,
                CrabExtractorsFactory(settings.dv7Mode),
            )
            val wrappedFactory = baseMediaSourceFactory.withFfmpegSubtitles(dataSourceFactory)
            // Keep SAMI + native libass/PGS/VobSub routing unified.
            baseMediaSourceFactory.setSubtitleParserFactory(CrabSubtitleParserFactory())
            builder.setMediaSourceFactory(wrappedFactory)
        }

        val current = builder.build()
        manager.attach(current)
        player = current
        reachedReady = false
        forcedAutoApplied = false
        errorMessage = null
        isBuffering = true

        surfaceView?.let { current.setVideoSurfaceView(it) }
        applyScaleMode(settings.scaleMode)
        current.addListener(this)
        playbackMeter.controls(controlsVisible)
        playbackMeter.start(playerScope, current, playbackBuffer)

        savedTracks?.let { current.trackSelectionParameters = it }
        current.playbackParameters = PlaybackParameters(playbackSpeed)
        current.subtitleDelayMilliseconds = subtitleDelayMs

        val startMs = overrideStartMs ?: resumeOverrideMs ?: run {
            val previous = PlaybackHistory.read(this, historyKey)
            when {
                previous == null -> intent.getLongExtra(EXTRA_RESUME_MS, 0L).coerceAtLeast(0L)
                previous.completed -> 0L
                else -> previous.positionMs
            }
        }
        resumeOverrideMs = null

        val disc = resolvedDisc
        if (disc != null && activeDiscTitleIndex in disc.titles.indices) {
            val title = disc.titles[activeDiscTitleIndex]
            chapters = title.chapters
            val items = title.clips.mapIndexed { idx, clip ->
                val itemBuilder = MediaItem.Builder()
                    .setUri(clip.uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(mediaTitle).build())
                if (idx == 0 && externalSubtitles.isNotEmpty()) {
                    itemBuilder.setSubtitleConfigurations(buildSubtitleConfigurations())
                }
                itemBuilder.build()
            }
            if (usingFfmpegExtractor) {
                val ffFactory = FfmpegMediaSourceFactory(dataSourceFactory)
                val sources = items.map { ffFactory.createMediaSource(it) }
                current.setMediaSources(sources, 0, startMs)
            } else {
                current.setMediaItems(items, 0, startMs)
            }
        } else {
            chapters = emptyList()
            val item = MediaItem.Builder()
                .setUri(stream)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(mediaTitle).build())
                .setSubtitleConfigurations(buildSubtitleConfigurations())
                .build()
            if (usingFfmpegExtractor) {
                val ffSource = FfmpegMediaSourceFactory(dataSourceFactory).createMediaSource(item)
                current.setMediaSource(ffSource, startMs)
            } else {
                current.setMediaItem(item, startMs)
            }
        }

        current.playWhenReady = playWhenReady
        current.prepare()
        startProgressPoller()
        refreshMediaMetadata(current)
        scheduleAutoHide()
    }

    private fun buildSubtitleConfigurations(): List<MediaItem.SubtitleConfiguration> =
        externalSubtitles.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(sub.uri)
                .setId(sub.id)
                .setMimeType(sub.mimeType)
                .setLabel(sub.label)
                .setLanguage(sub.language)
                .build()
        }

    private fun discoverTorrentSubtitles() {
        val ctx = launchContext ?: return
        val target = currentTargetFile ?: return
        val hash = ctx.hash ?: return
        val siblings = siblingSubtitles(ctx.torrentFiles, target)
        externalSubtitles.clear()
        for (file in siblings) {
            val mime = subtitleMimeType(file.name) ?: continue
            val url = runCatching { source.streamUrl(hash, file) }.getOrNull() ?: continue
            externalSubtitles += ExternalSubtitleSource(
                id = "${PlayerMediaInfo.EXTERNAL_SUB_ID_PREFIX}torrent_${file.id}",
                uri = url.toUri(),
                mimeType = mime,
                label = file.name,
                language = guessLanguageFromName(file.name),
            )
        }
    }

    private fun refreshSeriesState() {
        val ctx = launchContext
        val target = currentTargetFile
        if (ctx == null || target == null || ctx.openAsDisc || resolvedDisc != null ||
            detectDiscFolder(ctx.torrentFiles, target) != null
        ) {
            seriesEpisodes = emptyList()
            isSeries = false
            prevEpisode = null
            nextEpisode = null
            return
        }
        val list = mediaFiles(ctx.torrentFiles)
        val idx = list.indexOfFirst { it.id == target.id }
        if (list.size > 1 && idx >= 0) {
            seriesEpisodes = list
            isSeries = true
            prevEpisode = list.getOrNull(idx - 1)
            nextEpisode = list.getOrNull(idx + 1)
        } else {
            seriesEpisodes = emptyList()
            isSeries = false
            prevEpisode = null
            nextEpisode = null
        }
    }

    private fun switchToEpisode(file: TorrentFile) {
        val hash = launchContext?.hash ?: return
        val newUrl = runCatching { source.streamUrl(hash, file) }.getOrNull() ?: return
        saveProgress()
        val address = intent.getStringExtra(EXTRA_SYNC_ADDRESS)
        if (reachedReady && address != null) {
            PlaybackHistory.read(this, historyKey)?.let { progress ->
                PlaybackHistory.sync(source, historyKey, progress)
            }
        }
        releaseExoPlayer(keepResume = false)

        stream = newUrl.toUri()
        historyKey = "$hash:${file.id}"
        currentFileLength = file.length
        currentTargetFile = file
        mediaTitle = file.name
        usingFfmpegExtractor = false
        triedFfmpegFallback = false
        savedTracks = null
        subtitleDelayMs = 0L
        playWhenReady = true
        subtitleMode = if (settings.autoForcedSubtitles) SubtitleMode.FORCED_ONLY else SubtitleMode.OFF

        playbackMeterState = PlaybackMeter(
            context = this,
            fileKey = historyKey,
            name = mediaTitle,
            source = source,
            length = currentFileLength,
        )
        refreshSeriesState()
        discoverTorrentSubtitles()

        val previous = PlaybackHistory.read(this, historyKey)
        val resumeMs = if (previous != null && !previous.completed) previous.positionMs else 0L
        initializeExoPlayer(overrideStartMs = resumeMs)
        showFeedback(episodeLabel(file.name) ?: file.name)
    }

    private fun launchSubtitlePicker() {
        try {
            subtitlePicker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_handler, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addLocalExternalSubtitle(uri: Uri) {
        val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitles.srt"
        val mime = subtitleMimeType(name) ?: androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
        val id = "${PlayerMediaInfo.EXTERNAL_SUB_ID_PREFIX}local_${System.currentTimeMillis()}"
        externalSubtitles += ExternalSubtitleSource(
            id = id,
            uri = uri,
            mimeType = mime,
            label = name,
            language = guessLanguageFromName(name),
        )
        val current = player
        val pos = current?.currentPosition ?: positionMs
        val wasPlaying = current?.playWhenReady ?: true
        playWhenReady = wasPlaying
        subtitleMode = SubtitleMode.TRACK
        savedTracks = current?.trackSelectionParameters?.buildUpon()
            ?.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            ?.build()
        initializeExoPlayer(overrideStartMs = pos)
        showFeedback(getString(R.string.player_subs_added))
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun guessLanguageFromName(fileName: String): String? {
        val stem = fileName.substringBeforeLast('.')
        val token = stem.substringAfterLast('.', "").lowercase()
        return when (token) {
            "ru", "rus", "russian" -> "ru"
            "en", "eng", "english" -> "en"
            "uk", "ukr", "ukrainian" -> "uk"
            "ja", "jpn", "japanese" -> "ja"
            "de", "ger", "deu" -> "de"
            "fr", "fre", "fra" -> "fr"
            "es", "spa" -> "es"
            "it", "ita" -> "it"
            "ko", "kor" -> "ko"
            "zh", "chi", "zho" -> "zh"
            else -> null
        }
    }

    private fun switchDiscTitle(index: Int) {
        val disc = resolvedDisc ?: return
        if (index !in disc.titles.indices || index == activeDiscTitleIndex) return
        activeDiscTitleIndex = index
        playWhenReady = true
        initializeExoPlayer(overrideStartMs = 0L)
    }

    private fun retryCurrentPlayback() {
        val current = player
        if (current != null) {
            current.prepare()
            current.play()
        } else {
            startPlaybackPipeline()
        }
    }

    private fun startProgressPoller() {
        progressPoller?.cancel()
        progressPoller = playerScope.launch {
            while (isActive) {
                val current = player
                if (current != null && !scrubbing) {
                    positionMs = current.currentPosition.coerceAtLeast(0L)
                    bufferedMs = current.bufferedPosition.coerceAtLeast(0L)
                    val d = current.duration
                    durationMs = if (d != C.TIME_UNSET && d > 0L) d else 0L
                }
                delay(350)
            }
        }
    }

    private fun showControls() {
        if (locked) return
        controlsVisible = true
        player?.let { playbackMeter.refreshNow(it) }
        scheduleAutoHide()
    }

    private fun hideControls() {
        controlsVisible = false
        autoHideJob?.cancel()
    }

    private fun scheduleAutoHide() {
        autoHideJob?.cancel()
        if (!controlsVisible || activePanel != null || scrubbing || !isPlaying) return
        autoHideJob = playerScope.launch {
            delay(6_000)
            if (isPlaying && activePanel == null && !scrubbing) {
                controlsVisible = false
            }
        }
    }

    private fun showFeedback(message: String) {
        transientFeedback = message
        feedbackJob?.cancel()
        feedbackJob = playerScope.launch {
            delay(1_800)
            transientFeedback = null
        }
    }

    private fun togglePlayPause() {
        val current = player ?: return
        if (current.playbackState == Player.STATE_ENDED) {
            current.seekTo(0L)
            current.playWhenReady = true
        } else {
            current.playWhenReady = !current.playWhenReady
        }
        if (current.playWhenReady) {
            scheduleAutoHide()
        } else {
            autoHideJob?.cancel()
        }
    }

    private fun seekBy(deltaMs: Long, previewOnly: Boolean = false) {
        val current = player ?: return
        val dur = current.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        val base = seekPreviewMs ?: current.currentPosition
        val target = (base + deltaMs).coerceIn(0L, dur)
        current.seekTo(target)
        positionMs = target
        if (previewOnly) {
            seekPreviewMs = target
            seekPreviewJob?.cancel()
            seekPreviewJob = playerScope.launch {
                delay(1_300)
                seekPreviewMs = null
            }
        }
    }

    private fun seekTo(targetMs: Long) {
        val current = player ?: return
        val activeTitle = resolvedDisc?.titles?.getOrNull(activeDiscTitleIndex)
        if (activeTitle != null && activeTitle.clips.size > 1 && activeTitle.clips.all { it.durationMs > 0L }) {
            var remaining = targetMs.coerceAtLeast(0L)
            for (i in activeTitle.clips.indices) {
                val clipDur = activeTitle.clips[i].durationMs
                if (remaining < clipDur || i == activeTitle.clips.lastIndex) {
                    current.seekTo(i, remaining.coerceAtMost(clipDur))
                    positionMs = targetMs.coerceAtLeast(0L)
                    scheduleAutoHide()
                    return
                }
                remaining -= clipDur
            }
        }
        val dur = current.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        val clamped = targetMs.coerceIn(0L, dur)
        current.seekTo(clamped)
        positionMs = clamped
        scheduleAutoHide()
    }

    private fun jumpChapter(delta: Int) {
        if (chapters.isEmpty()) {
            seekBy(delta * settings.seekStepSeconds * 1000L, previewOnly = !controlsVisible)
            return
        }
        val pos = player?.currentPosition ?: positionMs
        val currentIdx = chapters.indexOfLast { it.positionMs <= pos + 1_500L }.coerceAtLeast(0)
        val targetIdx = if (delta < 0 && pos - chapters[currentIdx].positionMs > 4_000L) {
            currentIdx
        } else {
            (currentIdx + delta).coerceIn(0, chapters.lastIndex)
        }
        val target = chapters[targetIdx]
        seekTo(target.positionMs)
        showFeedback(target.title)
    }

    private fun applyPlaybackSpeed(speed: Float) {
        playbackSpeed = speed
        player?.playbackParameters = PlaybackParameters(speed)
        showFeedback("${speed}×")
    }

    private fun applySubtitleDelay(delayMs: Long) {
        val clamped = delayMs.coerceIn(
            PlayerPreferences.MIN_SUBTITLE_DELAY_MS,
            PlayerPreferences.MAX_SUBTITLE_DELAY_MS,
        )
        subtitleDelayMs = clamped
        player?.subtitleDelayMilliseconds = clamped
    }

    private fun selectAudioTrack(track: AudioTrackOption) {
        val current = player ?: return
        val group = current.currentTracks.groups.getOrNull(track.groupIndex) ?: return
        val updated = current.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
            .build()
        current.trackSelectionParameters = updated
        savedTracks = updated
        if (subtitleMode == SubtitleMode.FORCED_ONLY) {
            applyForcedSubtitleForLanguage(track.language)
        }
    }

    private fun applySubtitleMode(mode: SubtitleMode) {
        val current = player ?: return
        subtitleMode = mode
        when (mode) {
            SubtitleMode.OFF -> {
                val updated = current.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                current.trackSelectionParameters = updated
                savedTracks = updated
            }
            SubtitleMode.FORCED_ONLY -> {
                val activeAudioLang = audioTracks.firstOrNull { it.isSelected }?.language
                applyForcedSubtitleForLanguage(activeAudioLang)
            }
            SubtitleMode.TRACK -> {
                val first = subtitleTracks.firstOrNull { it.isSupported }
                if (first != null) selectSubtitleTrack(first)
            }
        }
    }

    private fun applyForcedSubtitleForLanguage(audioLang: String?) {
        val current = player ?: return
        val forced = PlayerMediaInfo.findForcedSubtitle(subtitleTracks, audioLang)
        if (forced != null) {
            val group = current.currentTracks.groups.getOrNull(forced.groupIndex) ?: return
            val updated = current.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, forced.trackIndex))
                .build()
            current.trackSelectionParameters = updated
            savedTracks = updated
        } else {
            val updated = current.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            current.trackSelectionParameters = updated
            savedTracks = updated
        }
    }

    private fun selectSubtitleTrack(track: SubtitleTrackOption) {
        val current = player ?: return
        val group = current.currentTracks.groups.getOrNull(track.groupIndex) ?: return
        subtitleMode = SubtitleMode.TRACK
        val updated = current.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, track.trackIndex))
            .build()
        current.trackSelectionParameters = updated
        savedTracks = updated
    }

    private fun updateSettings(updated: PlayerSettings, rebuildEngine: Boolean) {
        val prevScale = settings.scaleMode
        settings = updated
        preferences.save(updated)
        if (updated.scaleMode != prevScale) {
            applyScaleMode(updated.scaleMode)
        }
        subtitleView?.setFractionalTextSize(updated.subtitleTextScale.fraction)
        if (rebuildEngine) {
            val pos = player?.currentPosition ?: positionMs
            playWhenReady = player?.playWhenReady ?: playWhenReady
            savedTracks = player?.trackSelectionParameters
            initializeExoPlayer(overrideStartMs = pos)
        }
    }

    private fun applyScaleMode(mode: VideoScaleMode) {
        videoContainer?.apply {
            setVideoAspectRatio(videoRatio)
            setScaleMode(mode)
        }
        player?.videoScalingMode = when (mode) {
            VideoScaleMode.FILL, VideoScaleMode.ZOOM_21_9, VideoScaleMode.ZOOM_115 ->
                C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            VideoScaleMode.FIT, VideoScaleMode.STRETCH, VideoScaleMode.RATIO_16_9, VideoScaleMode.RATIO_4_3 ->
                C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
    }

    private fun aspectLabel(mode: VideoScaleMode): String = getString(
        when (mode) {
            VideoScaleMode.FIT -> R.string.player_aspect_fit
            VideoScaleMode.FILL -> R.string.player_aspect_fill
            VideoScaleMode.ZOOM_21_9 -> R.string.player_aspect_zoom_21_9
            VideoScaleMode.ZOOM_115 -> R.string.player_aspect_zoom_115
            VideoScaleMode.STRETCH -> R.string.player_aspect_stretch
            VideoScaleMode.RATIO_16_9 -> R.string.player_aspect_16_9
            VideoScaleMode.RATIO_4_3 -> R.string.player_aspect_4_3
        },
    )

    private fun adjustBrightness(delta: Float): Float {
        val lp = window.attributes
        if (currentBrightness < 0f) {
            currentBrightness = if (lp.screenBrightness in 0f..1f) lp.screenBrightness else 0.5f
        }
        currentBrightness = (currentBrightness + delta).coerceIn(0.02f, 1.0f)
        lp.screenBrightness = currentBrightness
        window.attributes = lp
        return currentBrightness
    }

    private fun adjustVolume(delta: Float): Float {
        val audioManager = getSystemService(AudioManager::class.java) ?: return 0f
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val next = (cur + delta * max).toInt().coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        return next.toFloat() / max.toFloat()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) {
            when (keyCode) {
                KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_I -> {
                    playbackMeter.toggleOverlay()
                    return true
                }
                KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_S -> {
                    if (!locked) {
                        activePanel = if (activePanel == PlayerPanel.SUBTITLES) null else PlayerPanel.SUBTITLES
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_A -> {
                    if (!locked) {
                        activePanel = if (activePanel == PlayerPanel.AUDIO) null else PlayerPanel.AUDIO
                    }
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    if (!locked) {
                        activePanel = if (activePanel == PlayerPanel.SETTINGS) null else PlayerPanel.SETTINGS
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                    togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    player?.play()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    player?.pause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    seekBy(settings.seekStepSeconds * 1000L, previewOnly = !controlsVisible)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekBy(-settings.seekStepSeconds * 1000L, previewOnly = !controlsVisible)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    val next = nextEpisode
                    if (isSeries && next != null) switchToEpisode(next) else jumpChapter(1)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    val prev = prevEpisode
                    if (isSeries && prev != null) switchToEpisode(prev) else jumpChapter(-1)
                    return true
                }
            }
        }

        // Hidden-HUD D-pad ergonomics on Android TV / hardware keyboards
        if (!controlsVisible && activePanel == null && !locked && errorMessage == null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    togglePlayPause()
                    showControls()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val mult = if (event.repeatCount >= 10) 4L else if (event.repeatCount >= 4) 2L else 1L
                    seekBy(-settings.seekStepSeconds * 1000L * mult, previewOnly = true)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val mult = if (event.repeatCount >= 10) 4L else if (event.repeatCount >= 4) 2L else 1L
                    seekBy(settings.seekStepSeconds * 1000L * mult, previewOnly = true)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    showControls()
                    return true
                }
            }
        }

        if (controlsVisible && activePanel == null) {
            scheduleAutoHide()
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        saveProgress()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_PLAYING, player?.playWhenReady ?: playWhenReady)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        discJob?.cancel()
        autoHideJob?.cancel()
        progressPoller?.cancel()
        checkpoint?.cancel()
        releaseExoPlayer(keepResume = true)
        super.onStop()
    }

    private fun releaseExoPlayer(keepResume: Boolean) {
        player?.let { current ->
            if (keepResume) {
                saveProgress()
                val address = intent.getStringExtra(EXTRA_SYNC_ADDRESS)
                if (isFinishing && reachedReady && address != null) {
                    PlaybackHistory.read(this, historyKey)?.let { progress ->
                        PlaybackHistory.sync(source, historyKey, progress)
                    }
                }
                savedTracks = current.trackSelectionParameters
                playWhenReady = current.playWhenReady && current.playbackState != Player.STATE_ENDED
                resumeOverrideMs = current.currentPosition.takeIf { reachedReady && it > 0L }
            }
            current.removeListener(this)
            decoderManager?.detach()
            decoderManager = null
            surfaceView?.let { current.clearVideoSurfaceView(it) }
            playbackMeter.stop(reachedReady && keepResume)
            current.release()
            player = null
        }
    }

    override fun onDestroy() {
        playerScope.cancel()
        super.onDestroy()
    }

    // --- Player.Listener callbacks ---

    override fun onCues(cueGroup: CueGroup) {
        subtitleView?.setCues(cueGroup.cues)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width > 0 && videoSize.height > 0) {
            videoRatio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
            applyScaleMode(settings.scaleMode)
        }
        player?.let(::refreshMediaMetadata)
    }

    override fun onTracksChanged(tracks: Tracks) {
        audioTracks = PlayerMediaInfo.extractAudioTracks(tracks)
        subtitleTracks = PlayerMediaInfo.extractSubtitleTracks(tracks)

        // Guard against Apple APAC or other unplayable audio tracks when a compatible track exists.
        val current = player
        if (current != null) {
            val selectedAudio = audioTracks.firstOrNull { it.isSelected }
            if (selectedAudio == null || !selectedAudio.isSupported) {
                val playable = audioTracks.firstOrNull { it.isSupported && it.isDefault }
                    ?: audioTracks.firstOrNull { it.isSupported }
                if (playable != null && selectedAudio?.groupIndex != playable.groupIndex) {
                    selectAudioTrack(playable)
                }
            }

            // Apply automatic forced subtitle selection once on stream start when subtitles are off.
            if (!forcedAutoApplied && subtitleTracks.isNotEmpty()) {
                forcedAutoApplied = true
                if (subtitleMode == SubtitleMode.FORCED_ONLY && settings.autoForcedSubtitles) {
                    val activeAudioLang = audioTracks.firstOrNull { it.isSelected }?.language
                    applyForcedSubtitleForLanguage(activeAudioLang)
                } else if (subtitleMode == SubtitleMode.OFF) {
                    applySubtitleMode(SubtitleMode.OFF)
                }
            }
            refreshMediaMetadata(current)
        }
    }

    private fun refreshMediaMetadata(current: ExoPlayer) {
        badges = PlayerMediaInfo.buildQualityBadges(
            videoFormat = current.videoFormat,
            audioFormat = current.audioFormat,
            discKind = resolvedDisc?.kind,
            containerName = PlayerMediaInfo.containerLabelFromUri(stream.toString()),
        )
        playbackMeter.refreshNow(current)
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            playbackBuffer.seek()
            playbackMeter.seek(player?.playbackState == Player.STATE_READY)
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        isBuffering = playbackState == Player.STATE_BUFFERING
        if (playbackState == Player.STATE_READY) {
            statusBanner = null
            playbackMeter.ready()
            reachedReady = true
            player?.let(::refreshMediaMetadata)
        } else if (playbackState == Player.STATE_ENDED) {
            saveProgress()
            controlsVisible = true
        }
        updateScreenLock()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        updateScreenLock()
    }

    private fun updateScreenLock() {
        val current = player ?: return
        val active = current.playWhenReady &&
            (current.playbackState == Player.STATE_BUFFERING || current.playbackState == Player.STATE_READY)
        surfaceView?.keepScreenOn = active
    }

    override fun onIsPlayingChanged(playing: Boolean) {
        isPlaying = playing
        checkpoint?.cancel()
        if (playing) {
            scheduleAutoHide()
            checkpoint = playerScope.launch {
                while (isActive) {
                    delay(15_000)
                    saveProgress()
                }
            }
        } else {
            autoHideJob?.cancel()
            saveProgress()
        }
    }

    private fun saveProgress() {
        val current = player ?: return
        if (!reachedReady || current.playbackState == Player.STATE_IDLE) return
        PlaybackHistory.save(
            this,
            historyKey,
            current.currentPosition,
            current.duration,
            completed = current.playbackState == Player.STATE_ENDED,
            name = mediaTitle,
        )
    }

    override fun onPlayerError(error: PlaybackException) {
        // Automatically retry with FFmpeg demuxer (libavformat) for exotic containers (AVI, VOB, MPG, M2TS, Ogg).
        val isContainerError = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        if (isContainerError && !triedFfmpegFallback && !usingFfmpegExtractor) {
            triedFfmpegFallback = true
            usingFfmpegExtractor = true
            statusBanner = getString(R.string.player_ffmpeg_fallback)
            val pos = player?.currentPosition?.takeIf { it > 0L } ?: 0L
            initializeExoPlayer(overrideStartMs = pos)
            return
        }

        val isFormatError = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED

        val messageRes = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.player_error_network
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                val http = generateSequence<Throwable>(error) { it.cause }
                    .take(8)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()
                when (http?.responseCode) {
                    401, 403 -> R.string.access_denied
                    503 -> capacityMessage(ServerLimit.fromResponse(http.responseBody))
                    else -> R.string.player_error_network
                }
            }
            else -> if (isFormatError) R.string.player_error_format else R.string.player_error_generic
        }

        statusBanner = null
        isBuffering = false
        canTrySoftwareFallback = isFormatError && settings.decoder != VideoDecoderPref.SOFTWARE
        errorMessage = getString(messageRes)
    }

    private fun switchPlayer() {
        if (openExternal(this, source, stream.toString(), mediaTitle, currentFileLength)) {
            finish()
        }
    }

    companion object {
        private var pendingClient: CrabApi? = null
        private var pendingLaunch: PlayerLaunchContext? = null
        private val streamClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        private const val EXTRA_LENGTH = "org.crabplay.player.LENGTH"
        private const val EXTRA_KEY = "org.crabplay.player.KEY"
        private const val EXTRA_SYNC_ADDRESS = "org.crabplay.player.SYNC_ADDRESS"
        private const val EXTRA_RESUME_MS = "org.crabplay.player.RESUME_MS"
        private const val STATE_PLAYING = "playing"

        internal fun intent(
            context: Context,
            client: CrabApi,
            url: String,
            title: String,
            key: String,
            length: Long,
            syncAddress: String? = null,
            resumeMs: Long = 0L,
            hash: String? = null,
            torrentFiles: List<TorrentFile> = emptyList(),
            targetFile: TorrentFile? = null,
            openAsDisc: Boolean = false,
            artwork: PlaybackArtwork? = null,
            logo: ImageBitmap? = null,
        ): Intent {
            pendingClient = client
            pendingLaunch = PlayerLaunchContext(
                client = client,
                hash = hash,
                torrentFiles = torrentFiles,
                targetFile = targetFile,
                openAsDisc = openAsDisc,
                artwork = artwork,
                preloadedLogo = logo,
            )
            return Intent(context, PlayerActivity::class.java)
                .setData(url.toUri())
                .putExtra(Intent.EXTRA_TITLE, title)
                .putExtra(EXTRA_KEY, key)
                .putExtra(EXTRA_LENGTH, length)
                .putExtra(EXTRA_SYNC_ADDRESS, syncAddress)
                .putExtra(EXTRA_RESUME_MS, resumeMs)
        }

        fun openExternal(
            context: Context,
            client: CrabApi,
            url: String,
            title: String,
            length: Long,
            choice: String = "external",
        ): Boolean {
            val stream = url.toUri()
            if (!isStream(stream)) {
                Toast.makeText(context, R.string.player_invalid_url, Toast.LENGTH_SHORT).show()
                return false
            }

            val extension = stream.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(stream, if (mime?.startsWith("audio/") == true) "audio/*" else "video/*")
                if (choice != "external") {
                    component = ComponentName.unflattenFromString(choice) ?: return false
                }

                val target = component ?: resolveActivity(context.packageManager)
                when (externalPlayback(target?.packageName, client.authenticated)) {
                    ExternalPlayback.VIMU -> {
                        setPackage(target?.packageName)
                        putExtra("forcename", title)
                        putExtra("forcedirect", true)
                        putExtra("forceresume", true)
                    }
                    ExternalPlayback.SYSTEM_CHOOSER -> Unit
                    ExternalPlayback.PROVIDER -> {
                        val type = mime?.takeIf {
                            it.startsWith("video/") || it.startsWith("audio/")
                        } ?: "video/*"
                        StreamProvider.attach(context, this, client, url, type, length)
                    }
                }

                putExtra(Intent.EXTRA_TITLE, title)
                putExtra("title", title)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            try {
                context.startActivity(view)
                return true
            } catch (_: ActivityNotFoundException) {
                // No player accepts this media type.
            } catch (_: SecurityException) {
                // The selected player is not available in this profile.
            }
            Toast.makeText(context, R.string.player_no_external, Toast.LENGTH_SHORT).show()
            return false
        }

        private fun isStream(uri: Uri?): Boolean {
            return uri != null && (uri.scheme == "http" || uri.scheme == "https") &&
                !uri.host.isNullOrBlank() && uri.userInfo == null
        }
    }
}
