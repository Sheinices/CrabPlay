package org.crabplay

import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.crabplay.api.CrabApi
import org.crabplay.api.Torrent
import org.crabplay.api.isInfoHash
import org.crabplay.player.magnetHash
import org.crabplay.ui.OpenTorrentScreen
import java.io.IOException

/** A short-lived playback task for ACTION_VIEW. Sharing to the library still uses ACTION_SEND. */
class OpenTorrentActivity : ComponentActivity() {
    private val model by viewModels<LibraryModel>()
    private var request by mutableStateOf<PlaybackRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        receive(intent)
        setContent {
            request?.let { current ->
                key(current) {
                    OpenTorrentScreen(model, current) { started ->
                        if (started) setResult(RESULT_OK)
                        finish()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        model.refreshPlayerChoice()
        receive(intent)
    }

    private fun receive(intent: Intent) {
        request = runCatching { PlaybackRequest(intent) }.getOrNull()
        if (request == null) {
            android.widget.Toast.makeText(this, R.string.invalid_input, android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}

internal class PlaybackRequest(intent: Intent) {
    private val uri = intent.data
    private val hash = intent.getStringExtra("hash")?.takeIf(::isInfoHash)
    val poster = intent.getStringExtra("poster").orEmpty().take(4096)
    val category = intent.getStringExtra("category").orEmpty().take(128)
    private val data = intent.getStringExtra("data").orEmpty()
    val title = (intent.getStringExtra("title") ?: intent.getStringExtra("displayName")).orEmpty().take(512)
    val choose = intent.getStringExtra("action") == "choose"
    val index = intent.getIntExtra("fileIndex", intent.getIntExtra("fileindex", -1)).takeIf { it > 0 }
    val backdrop: String = extractBackdrop(data, poster)

    private fun extractBackdrop(rawData: String, fallbackPoster: String): String {
        val fromData = runCatching {
            if (rawData.isBlank()) return@runCatching ""
            val root = JsonParser.parseString(rawData).asJsonObject
            val movie = root.getAsJsonObject("movie") ?: return@runCatching ""
            val backdropPath = movie.get("backdrop_path")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val bgImage = movie.get("background_image")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val posterPath = movie.get("poster_path")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            val img = movie.get("img")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            when {
                bgImage.startsWith("http://") || bgImage.startsWith("https://") -> bgImage
                backdropPath.startsWith("http://") || backdropPath.startsWith("https://") -> backdropPath
                backdropPath.startsWith("/") -> "https://image.tmdb.org/t/p/w1280$backdropPath"
                img.startsWith("http://") || img.startsWith("https://") -> img
                posterPath.startsWith("/") -> "https://image.tmdb.org/t/p/w780$posterPath"
                else -> ""
            }
        }.getOrDefault("")
        return fromData.ifBlank {
            fallbackPoster.takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty()
        }
    }

    init {
        require(intent.action == Intent.ACTION_VIEW)
        if (uri == null) {
            require(hash != null)
        } else {
            require(uri.scheme?.lowercase() in setOf("http", "https", "magnet", "torrs", "content"))
        }
        require(data.toByteArray().size <= 128 * 1024)
        require(uri?.authority !in setOf("org.crabplay.updates", "org.crabplay.playback"))
    }

    suspend fun open(client: CrabApi, resolver: ContentResolver, library: List<Torrent>): Torrent {
        val link = uri ?: return client.get(requireNotNull(hash))
        if (link.scheme == "content") {
            return withContext(Dispatchers.IO) {
                val input = resolver.openInputStream(link) ?: throw IOException("Cannot read torrent")
                input.use { client.upload(it, title, category, poster, save = false, data = data) }
            }
        }
        // Re-opening a known magnet must not overwrite the user's own title or poster.
        val existing = magnetHash(link.toString())?.let { id ->
            library.firstOrNull { it.hash.equals(id, ignoreCase = true) }
        }
        if (existing != null) return client.get(existing.hash)
        return client.add(link.toString(), title, category, poster, save = false, data = data)
    }
}
