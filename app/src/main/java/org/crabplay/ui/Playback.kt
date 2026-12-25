package org.crabplay.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import org.crabplay.LibraryModel
import org.crabplay.R
import org.crabplay.api.ApiException
import org.crabplay.api.Torrent
import org.crabplay.api.TorrentFile
import org.crabplay.explanation
import org.crabplay.player.PlaybackHistory
import org.crabplay.player.PlaybackProgress
import org.crabplay.player.PlayerActivity
import org.crabplay.player.awaitFiles
import org.crabplay.player.nextTarget
import java.io.IOException

internal data class PlayRequest(
    val hash: String,
    val file: TorrentFile,
    val resumeMs: Long,
    val files: List<TorrentFile> = emptyList(),
    val openAsDisc: Boolean = false,
)

/** Starts playback from any screen and remembers what is being prepared. */
@Stable
class PlayerController internal constructor(
    internal val model: LibraryModel,
    private val context: Context,
    private val scope: CoroutineScope,
) {
    /** Hash of the torrent whose file list is being fetched before playback. */
    var preparing by mutableStateOf<String?>(null)
        private set

    /** Changes whenever saved positions may have changed, e.g. after returning from a player. */
    var revision by mutableIntStateOf(0)
        internal set

    internal var request by mutableStateOf<PlayRequest?>(null)
    private var job: Job? = null

    fun history(hash: String): Map<Int, PlaybackProgress> = PlaybackHistory.forTorrent(context, hash)

    fun clearHistory(hash: String) {
        PlaybackHistory.clear(context, hash)
        // Both panes share this revision. A local recomposition leaves the list stale.
        revision++
        val client = model.api ?: return
        val settings = model.settings
        if (settings?.trackTimecode != true) {
            model.message = R.string.history_reset
            return
        }
        if (!settings.canEditLibrary) {
            model.message = R.string.history_reset_local
            return
        }

        // Leaving the file details should not cancel the user's request to clear progress.
        scope.launch {
            val result = try {
                client.clearPositions(hash)
                R.string.history_reset
            } catch (_: IOException) {
                R.string.history_reset_failed
            }
            if (client === model.api) model.message = result
        }
    }

    fun play(
        hash: String,
        file: TorrentFile,
        resumeMs: Long,
        choice: String = model.playerChoice,
        files: List<TorrentFile> = emptyList(),
        openAsDisc: Boolean = false,
    ) {
        val client = model.api ?: return
        val url = try {
            client.streamUrl(hash, file)
        } catch (_: IllegalArgumentException) {
            model.message = R.string.operation_failed
            return
        }
        val torrent = model.selected?.takeIf { it.hash == hash }
            ?: model.torrents.firstOrNull { it.hash == hash }
        val torrentFiles = files.ifEmpty { torrent?.files.orEmpty() }
        val artwork = if (model.showCovers && torrent != null && (torrent.data.isNotBlank() || torrent.poster.isNotBlank())) {
            val lang = context.resources.configuration.locales[0].language
            org.crabplay.playbackArtwork(
                data = torrent.data,
                language = lang,
                poster = torrent.poster,
            )
        } else {
            null
        }
        when (choice) {
            "ask" -> request = PlayRequest(hash, file, resumeMs, torrentFiles, openAsDisc)
            "internal" -> {
                val settings = model.settings
                val sync = settings?.trackTimecode == true && settings.canEditLibrary
                context.startActivity(
                    PlayerActivity.intent(
                        context, client, url, file.name, "$hash:${file.id}", file.length,
                        syncAddress = client.baseUrl.takeIf { sync },
                        resumeMs = resumeMs,
                        hash = hash,
                        torrentFiles = torrentFiles,
                        targetFile = file,
                        openAsDisc = openAsDisc,
                        artwork = artwork,
                    ),
                )
            }
            else -> if (!PlayerActivity.openExternal(context, client, url, file.name, file.length, choice)) {
                if (choice == model.playerChoice) model.choosePlayer("ask")
                request = PlayRequest(hash, file, resumeMs, torrentFiles, openAsDisc)
            }
        }
    }

    /** Resumes or starts the right file. Fetches the file list first when the library has none. */
    fun playNext(item: Torrent) {
        val client = model.api ?: return
        if (preparing != null) {
            if (preparing == item.hash) cancel()
            return
        }
        preparing = item.hash
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val full = if (item.files.isNotEmpty()) item else client.awaitFiles(client.get(item.hash))
                val server = if (model.settings?.trackTimecode == true) {
                    try {
                        client.positions(item.hash)
                    } catch (_: IOException) {
                        emptyMap()
                    }
                } else {
                    emptyMap()
                }
                val target = nextTarget(full.files, history(item.hash), server)
                if (target == null) {
                    model.message = R.string.no_media
                } else if (model.api === client) {
                    val isDisc = org.crabplay.player.detectDiscFolder(full.files, target.file) != null
                    play(
                        item.hash,
                        target.file,
                        target.resumeMs,
                        files = full.files,
                        openAsDisc = isDisc,
                    )
                }
            } catch (_: TimeoutCancellationException) {
                model.message = R.string.failed_metadata
            } catch (error: CancellationException) {
                throw error
            } catch (error: ApiException) {
                model.message = error.explanation()
            } catch (_: IOException) {
                model.message = R.string.request_failed
            } finally {
                if (job === self) {
                    job = null
                    preparing = null
                }
            }
        }
        job = launched
        launched.start()
    }

    fun cancel() {
        job?.cancel()
        job = null
        preparing = null
    }
}

val LocalPlayer = staticCompositionLocalOf<PlayerController> { error("PlayerController is not provided") }

@Composable
fun rememberPlayerController(model: LibraryModel): PlayerController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(model, context, scope) { PlayerController(model, context, scope) }
    LifecycleResumeEffect(controller) {
        controller.revision++
        onPauseOrDispose { }
    }
    controller.request?.let { pending ->
        PlayerPicker(controller.model, false, { controller.request = null }) { choice ->
            controller.request = null
            controller.play(
                pending.hash,
                pending.file,
                pending.resumeMs,
                choice,
                files = pending.files,
                openAsDisc = pending.openAsDisc,
            )
        }
    }
    return controller
}
