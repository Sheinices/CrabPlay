package org.crabplay.player

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.crabplay.api.CrabApi
import org.crabplay.api.Torrent
import org.crabplay.api.TorrentFile
import org.crabplay.api.isInfoHash
import java.io.IOException
import java.net.URLDecoder

internal fun magnetHash(link: String): String? {
    if (!link.startsWith("magnet:?", ignoreCase = true)) return null
    // Split first. An encoded ampersand in a tracker or display name is not a new parameter.
    return runCatching {
        link.substringAfter('?').substringBefore('#').split('&')
            .filter { it.substringBefore('=') == "xt" }
            .map { URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            .filter { it.startsWith("urn:btih:", ignoreCase = true) }
            .map { it.drop(9).lowercase() }
            .distinct()
            .singleOrNull()
            ?.takeIf(::isInfoHash)
    }.getOrNull()
}

private val video = setOf(
    "mkv", "mp4", "webm", "mov", "m4v", "ts", "m2ts", "avi", "mpg", "mpeg", "flv", "wmv",
    "3gp", "vob", "ogv", "mts", "divx", "m2v", "mxf", "asf", "rmvb", "mpv", "m4p",
)
private val audio = setOf(
    "mp3", "m4a", "flac", "aac", "wav", "opus", "ogg", "ac3", "mp4a", "mka", "wma", "dts",
    "aiff", "eac3", "alac", "ape", "oga", "mp2", "amr",
)

internal fun TorrentFile.isMedia(): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    return extension in video || extension in audio
}

internal fun playableFiles(files: List<TorrentFile>, index: Int?): List<TorrentFile> {
    val playable = files.filter { it.length > 0 && it.isMedia() }
    playable.find { it.id == index }?.let { return listOf(it) }
    val videos = playable.filter { it.name.substringAfterLast('.').lowercase() in video }
    return videos.ifEmpty { playable }
}

internal suspend fun CrabApi.awaitFiles(initial: Torrent): Torrent = withTimeout(125_000) {
    var item = initial
    while (item.files.isEmpty()) {
        if (item.stat == 4 || item.error != null) throw IOException("Torrent unavailable")
        delay(700)
        item = get(initial.hash)
    }
    item
}

internal suspend fun CrabApi.prepareStream(
    hash: String,
    id: Int,
    external: Boolean = false,
    progress: (Torrent) -> Unit,
) = withTimeout(180_000) {
    var state = preload(hash, id, external)
    while (true) {
        if (state.hash != hash || state.error != null || state.stat !in 2..3) {
            throw IOException("Cannot prepare the selected file")
        }
        progress(state)
        if (state.stat == 3 && state.preloadedBytes >= state.preloadSize) break
        delay(500)
        state = get(hash)
    }
}
