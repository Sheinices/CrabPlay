package org.crabplay.player

import org.crabplay.api.TorrentFile

/** File and position the main play button opens. */
internal data class PlayTarget(val file: TorrentFile, val resumeMs: Long)

internal fun mediaFiles(files: List<TorrentFile>): List<TorrentFile> =
    files.filter { it.length > 0 && it.isMedia() }

/**
 * Picks what "play" means for a torrent: the unfinished file watched most recently on this
 * device, the file after the last finished one, a position saved on the server, or the first file.
 */
internal fun nextTarget(
    files: List<TorrentFile>,
    local: Map<Int, PlaybackProgress>,
    server: Map<Int, Long> = emptyMap(),
): PlayTarget? {
    val media = mediaFiles(files)
    if (media.isEmpty()) return null
    val latest = media
        .mapNotNull { file -> local[file.id]?.let { file to it } }
        .maxByOrNull { it.second.updatedAt }
    if (latest != null) {
        val (file, progress) = latest
        if (!progress.completed) return PlayTarget(file, progress.positionMs)
        val next = media.getOrNull(media.indexOf(file) + 1) ?: return PlayTarget(file, 0L)
        return PlayTarget(next, resumePosition(next, local, server))
    }
    val saved = media.firstOrNull { (server[it.id] ?: 0L) > 0L }
    if (saved != null) return PlayTarget(saved, server.getValue(saved.id))
    detectDiscFolder(files)?.let { disc ->
        return PlayTarget(disc.anchorFile, resumePosition(disc.anchorFile, local, server))
    }
    return PlayTarget(media.first(), 0L)
}

/** Where a specific file starts: finished files start over. */
internal fun resumePosition(
    file: TorrentFile,
    local: Map<Int, PlaybackProgress>,
    server: Map<Int, Long>,
): Long {
    val progress = local[file.id]
    return when {
        progress?.completed == true -> 0L
        progress != null -> progress.positionMs
        else -> server[file.id] ?: 0L
    }
}

private val seasonEpisode = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})[ ._-]?e(\d{1,3})(?!\d)""")
private val crossEpisode = Regex("""(?i)(?<![a-z0-9])(\d{1,2})x(\d{2,3})(?![a-z0-9])""")

/** Short "S02E04" label for a file name, or null when the name has no episode marker. */
internal fun episodeLabel(name: String): String? {
    val match = seasonEpisode.find(name) ?: crossEpisode.find(name) ?: return null
    val season = match.groupValues[1].toInt()
    val episode = match.groupValues[2].toInt()
    return "S%02dE%02d".format(season, episode)
}
