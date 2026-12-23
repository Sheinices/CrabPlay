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
    "3gp", "vob", "ogv", "mts", "divx", "m2v", "mxf", "asf", "rmvb", "mpv", "m4p", "iso",
)
private val audio = setOf(
    "mp3", "m4a", "flac", "aac", "wav", "opus", "ogg", "ac3", "mp4a", "mka", "wma", "dts",
    "aiff", "eac3", "alac", "ape", "oga", "mp2", "amr",
)
private val subtitles = setOf(
    "srt", "ass", "ssa", "smi", "sami", "vtt", "sub", "sup",
)

internal enum class DiscFolderKind { BDMV, VIDEO_TS }

internal data class DiscFolderInfo(
    val kind: DiscFolderKind,
    val rootPrefix: String,
    val anchorFile: TorrentFile,
)

internal fun TorrentFile.isMedia(): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    return extension in video || extension in audio
}

internal fun TorrentFile.isSubtitle(): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    return extension in subtitles
}

internal fun TorrentFile.isIsoDisc(): Boolean =
    name.substringAfterLast('.', "").equals("iso", ignoreCase = true)

internal fun subtitleMimeType(fileName: String): String? =
    when (fileName.substringAfterLast('.', "").lowercase()) {
        "srt" -> androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
        "ass", "ssa" -> androidx.media3.common.MimeTypes.TEXT_SSA
        "smi", "sami" -> MIME_TYPE_SAMI
        "vtt" -> androidx.media3.common.MimeTypes.TEXT_VTT
        "sup" -> androidx.media3.common.MimeTypes.APPLICATION_PGS
        "sub" -> androidx.media3.common.MimeTypes.APPLICATION_VOBSUB
        else -> null
    }

/**
 * Discovers external subtitle files in the same torrent that accompany [target].
 * Matches files in the same directory (or a Subs/Subtitles subdirectory) sharing the video's
 * base name, or all subtitle files in the folder when the folder contains only one video.
 */
internal fun siblingSubtitles(files: List<TorrentFile>, target: TorrentFile): List<TorrentFile> {
    val targetDir = target.path.substringBeforeLast('/', "")
    val targetStem = target.name.substringBeforeLast('.').lowercase()
    val videoCountInDir = files.count {
        it.length > 0 && it.isMedia() && it.path.substringBeforeLast('/', "") == targetDir
    }
    val subDirs = setOf(
        targetDir,
        if (targetDir.isEmpty()) "subs" else "$targetDir/subs",
        if (targetDir.isEmpty()) "subtitles" else "$targetDir/subtitles",
        if (targetDir.isEmpty()) "sub" else "$targetDir/sub",
    ).map { it.lowercase() }.toSet()

    return files.filter { file ->
        if (file.length <= 0 || !file.isSubtitle()) return@filter false
        val dir = file.path.substringBeforeLast('/', "").lowercase()
        if (dir !in subDirs && !dir.startsWith("${targetDir.lowercase()}/sub")) return@filter false
        val stem = file.name.substringBeforeLast('.').lowercase()
        stem == targetStem || stem.startsWith("$targetStem.") || stem.startsWith("${targetStem}_") ||
            stem.startsWith("$targetStem-") || videoCountInDir <= 1
    }.sortedBy { it.name.lowercase() }
}

/**
 * Detects whether a torrent (or the folder containing [selected]) represents a Blu-ray BDMV
 * or DVD VIDEO_TS disc structure.
 */
internal fun detectDiscFolder(files: List<TorrentFile>, selected: TorrentFile? = null): DiscFolderInfo? {
    val scopePrefix = selected?.path?.let { p ->
        val upper = p.uppercase()
        val bdmvIdx = upper.indexOf("BDMV/")
        val vtsIdx = upper.indexOf("VIDEO_TS/")
        when {
            bdmvIdx >= 0 -> p.substring(0, bdmvIdx).trimEnd('/')
            vtsIdx >= 0 -> p.substring(0, vtsIdx).trimEnd('/')
            else -> null
        }
    }

    val bdmvStream = files.filter { file ->
        file.length > 0 &&
            file.path.contains("BDMV/STREAM/", ignoreCase = true) &&
            file.name.endsWith(".m2ts", ignoreCase = true) &&
            (scopePrefix == null || file.path.startsWith(scopePrefix, ignoreCase = true))
    }
    if (bdmvStream.isNotEmpty()) {
        val sample = bdmvStream.maxBy { it.length }
        val idx = sample.path.uppercase().indexOf("BDMV/")
        val root = if (idx > 0) sample.path.substring(0, idx).trimEnd('/') else ""
        return DiscFolderInfo(DiscFolderKind.BDMV, root, sample)
    }

    val videoTsVobs = files.filter { file ->
        file.length > 0 &&
            file.path.contains("VIDEO_TS/", ignoreCase = true) &&
            file.name.endsWith(".vob", ignoreCase = true) &&
            !file.name.endsWith("_0.vob", ignoreCase = true) &&
            (scopePrefix == null || file.path.startsWith(scopePrefix, ignoreCase = true))
    }
    if (videoTsVobs.isNotEmpty()) {
        val sample = videoTsVobs.maxBy { it.length }
        val idx = sample.path.uppercase().indexOf("VIDEO_TS/")
        val root = if (idx > 0) sample.path.substring(0, idx).trimEnd('/') else ""
        return DiscFolderInfo(DiscFolderKind.VIDEO_TS, root, sample)
    }
    return null
}

internal fun playableFiles(files: List<TorrentFile>, index: Int?): List<TorrentFile> {
    val playable = files.filter { it.length > 0 && it.isMedia() }
    playable.find { it.id == index }?.let { return listOf(it) }
    if (index == null) {
        detectDiscFolder(files)?.let { return listOf(it.anchorFile) }
    }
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
