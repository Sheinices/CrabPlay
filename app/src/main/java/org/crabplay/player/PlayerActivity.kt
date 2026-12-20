package org.crabplay.player

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.compose.ui.graphics.toArgb
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.crabplay.R
import org.crabplay.api.CrabApi
import org.crabplay.diagnostics.CacheStrip
import org.crabplay.diagnostics.PlaybackMeter
import org.crabplay.ui.FocusAccent
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class PlayerActivity : Activity(), Player.Listener {
    private val playerScope = MainScope()
    private lateinit var playbackMeter: PlaybackMeter
    private lateinit var playbackBuffer: PlaybackBuffer
    private lateinit var playerView: PlayerView
    private lateinit var source: CrabApi
    private lateinit var stream: Uri
    private lateinit var historyKey: String
    private lateinit var mediaTitle: String
    private var player: ExoPlayer? = null
    private var errorDialog: AlertDialog? = null
    private var checkpoint: Job? = null
    private var tracks: TrackSelectionParameters? = null
    private var playWhenReady = true
    private var reachedReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        val key = intent.getStringExtra(EXTRA_KEY)
        val client = pendingClient
        pendingClient = null
        if (!isStream(uri) || key.isNullOrBlank() || client == null ||
            !uri.toString().startsWith("${client.baseUrl}/stream/")
        ) {
            Toast.makeText(this, R.string.player_invalid_url, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        source = client
        stream = requireNotNull(uri)
        historyKey = key
        mediaTitle = intent.getStringExtra(Intent.EXTRA_TITLE).orEmpty()
        playWhenReady = savedInstanceState?.getBoolean(STATE_PLAYING, true) ?: true

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawableResource(android.R.color.black)
        setContentView(R.layout.player_activity)
        playerView = findViewById(R.id.player_view)
        val timeBar = playerView.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)
        playbackMeter = PlaybackMeter(
            findViewById(R.id.player_metrics),
            findViewById(R.id.player_chart),
            historyKey,
            mediaTitle,
            source,
            intent.getLongExtra(EXTRA_LENGTH, 0L),
            timeBar?.let(::CacheStrip),
        )
        val root = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val area = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(area.left, area.top, area.right, area.bottom)
            insets
        }
        findViewById<TextView>(R.id.player_title).text = mediaTitle
        findViewById<View>(R.id.player_back).setOnClickListener { finish() }
        findViewById<View>(R.id.player_external).setOnClickListener { switchPlayer() }

        val header = findViewById<View>(R.id.player_header)
        val accentId = getSharedPreferences("preferences", MODE_PRIVATE)
            .getString("focusColor", FocusAccent.White.id)
            .orEmpty()
        val accentArgb = FocusAccent.fromId(accentId).palette(dark = true).primary.toArgb()
        timeBar?.apply {
            setPlayedColor(accentArgb)
            setScrubberColor(accentArgb)
        }
        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                header.visibility = visibility
                playbackMeter.controls(visibility == View.VISIBLE)
            }
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return

        // The first HTTP range may wait for a peer to supply the requested piece.
        val http = OkHttpDataSource.Factory(streamClient)
            .setDefaultRequestProperties(source.mediaHeaders(stream.toString()))
        // The embedded server already caches torrent pieces in the same process.
        playbackBuffer = PlaybackBuffer(this)
        http.setTransferListener(playbackMeter)
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val current = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(http))
            .setLoadControl(playbackBuffer)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        val item = MediaItem.Builder()
            .setUri(stream)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(mediaTitle).build())
            .build()
        val previous = PlaybackHistory.read(this, historyKey)
        val startMs = when {
            previous == null -> intent.getLongExtra(EXTRA_RESUME_MS, 0L).coerceAtLeast(0L)
            previous.completed -> 0L
            else -> previous.positionMs
        }

        player = current
        reachedReady = false
        playerView.player = current
        playerView.requestFocus()
        current.addListener(this)
        playbackMeter.controls(playerView.isControllerFullyVisible)
        playbackMeter.start(playerScope, current, playbackBuffer)
        tracks?.let { current.trackSelectionParameters = it }
        current.setMediaItem(item, startMs)
        current.playWhenReady = playWhenReady
        current.prepare()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (player != null && event.keyCode == KeyEvent.KEYCODE_INFO) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                playbackMeter.toggleOverlay()
            }
            return true
        }
        // With hidden controls there may be no focused child to receive the remote key.
        if (player != null &&
            !playerView.isControllerFullyVisible &&
            playerView.dispatchKeyEvent(event)
        ) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        // The library reads the position on resume, which can run before our onStop.
        saveProgress()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_PLAYING, player?.playWhenReady ?: playWhenReady)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        errorDialog?.dismiss()
        errorDialog = null
        checkpoint?.cancel()
        player?.let { current ->
            saveProgress()
            val address = intent.getStringExtra(EXTRA_SYNC_ADDRESS)
            if (isFinishing && reachedReady && address != null) {
                PlaybackHistory.read(this, historyKey)?.let { progress ->
                    PlaybackHistory.sync(source, historyKey, progress)
                }
            }
            tracks = current.trackSelectionParameters
            playWhenReady = current.playWhenReady && current.playbackState != Player.STATE_ENDED
            current.removeListener(this)
            playerView.player = null
            playbackMeter.stop(reachedReady)
            current.release()
            player = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        playerScope.cancel()
        super.onDestroy()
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
        if (playbackState == Player.STATE_READY) {
            playbackMeter.ready()
            reachedReady = true
        } else if (playbackState == Player.STATE_ENDED) {
            saveProgress()
        }
        updateScreenLock()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        updateScreenLock()
    }

    private fun updateScreenLock() {
        val current = player ?: return
        playerView.keepScreenOn = current.playWhenReady &&
            (current.playbackState == Player.STATE_BUFFERING || current.playbackState == Player.STATE_READY)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        checkpoint?.cancel()
        if (isPlaying) {
            checkpoint = playerScope.launch {
                while (isActive) {
                    delay(15_000)
                    saveProgress()
                }
            }
        } else {
            saveProgress()
        }
    }

    private fun saveProgress() {
        val current = player ?: return
        // A failed attempt to reopen a stream must leave its previous position intact.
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
        val message = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> R.string.player_error_network

            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> R.string.player_error_format

            else -> R.string.player_error_generic
        }

        errorDialog?.dismiss()
        errorDialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.player_error_title)
            .setMessage(message)
            .setPositiveButton(R.string.player_retry) { _, _ ->
                player?.prepare()
                player?.play()
            }
            .setNegativeButton(R.string.player_exit) { _, _ -> finish() }
            .setNeutralButton(R.string.player_external, null)
            .setOnCancelListener { finish() }
            .show()
            .also { dialog ->
                // Keep Retry and Back available if no installed player handles the stream.
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    switchPlayer()
                }
            }
    }

    private fun switchPlayer() {
        val length = intent.getLongExtra(EXTRA_LENGTH, 0L)
        if (openExternal(this, source, stream.toString(), mediaTitle, length)) {
            finish()
        }
    }

    companion object {
        // Keep credentials out of intents, history and external apps. A restored player
        // with no live library session must reconnect through the library first.
        private var pendingClient: CrabApi? = null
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

        fun intent(
            context: Context,
            client: CrabApi,
            url: String,
            title: String,
            key: String,
            length: Long,
            syncAddress: String? = null,
            resumeMs: Long = 0L
        ): Intent {
            pendingClient = client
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
