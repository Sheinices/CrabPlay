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
import org.crabplay.api.Torrent
import org.crabplay.api.TorrentFile
import org.crabplay.player.PlaybackHistory
import org.crabplay.player.PlaybackProgress
import org.crabplay.player.PlayerActivity
import org.crabplay.player.awaitFiles
import org.crabplay.player.nextTarget
import java.io.IOException

internal data class PlayRequest(val hash: String, val file: TorrentFile, val resumeMs: Long)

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

    fun play(hash: String, file: TorrentFile, resumeMs: Long, choice: String = model.playerChoice) {
        val client = model.api ?: return
        val url = try {
            client.streamUrl(hash, file)
        } catch (_: IllegalArgumentException) {
            model.message = R.string.operation_failed
            return
        }
        when (choice) {
            "ask" -> request = PlayRequest(hash, file, resumeMs)
            "internal" -> {
                val settings = model.settings
                val sync = settings?.trackTimecode == true && !settings.readOnly
                context.startActivity(
                    PlayerActivity.intent(
                        context, client, url, file.name, "$hash:${file.id}", file.length,
                        syncAddress = client.baseUrl.takeIf { sync },
                        resumeMs = resumeMs,
                    ),
                )
            }
            else -> if (!PlayerActivity.openExternal(context, client, url, file.name, file.length, choice)) {
                if (choice == model.playerChoice) model.choosePlayer("ask")
                request = PlayRequest(hash, file, resumeMs)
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
                    play(item.hash, target.file, target.resumeMs)
                }
            } catch (_: TimeoutCancellationException) {
                model.message = R.string.failed_metadata
            } catch (error: CancellationException) {
                throw error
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
            controller.play(pending.hash, pending.file, pending.resumeMs, choice)
        }
    }
    return controller
}
