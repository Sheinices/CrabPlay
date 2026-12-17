package org.crabplay

import org.crabplay.api.isInfoHash
import org.crabplay.player.magnetHash
import java.net.URLDecoder

/** A torrent link recognised in free text, such as the clipboard. */
data class DetectedLink(val link: String, val name: String?, val hash: String?)

fun detectLink(raw: String): DetectedLink? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > 16_384 || text.any { it.isWhitespace() }) return null
    return when {
        text.startsWith("magnet:?", ignoreCase = true) -> {
            val hash = magnetHash(text) ?: return null
            DetectedLink(text, magnetName(text), hash)
        }
        text.startsWith("torrs://", ignoreCase = true) -> DetectedLink(text, null, null)
        isInfoHash(text) -> DetectedLink(text, null, text.lowercase().takeIf { text.length == 40 })
        text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true) -> {
            val path = text.substringBefore('#').substringBefore('?')
            if (!path.endsWith(".torrent", ignoreCase = true)) return null
            val file = decode(path.substringAfterLast('/')).orEmpty().dropLast(".torrent".length)
            DetectedLink(text, file.ifBlank { null }, null)
        }
        else -> null
    }
}

internal fun magnetName(link: String): String? =
    link.substringAfter('?').substringBefore('#').split('&')
        .firstOrNull { it.substringBefore('=') == "dn" }
        ?.let { decode(it.substringAfter('=')) }
        ?.trim()
        ?.ifBlank { null }

private fun decode(value: String): String? =
    runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()

private val seriesMarkers = Regex(
    """(?i)((?<![a-z0-9])s\d{1,2}(e\d{1,3})?(?![0-9])|season|сезон|серии|episodes|complete series)""",
)
private val musicMarkers = Regex(
    """(?i)(?<![a-z0-9])(flac|mp3|ape|alac|aac|lossless|discography|дискография|альбом|album)(?![a-z0-9])""",
)
private val movieMarkers = Regex(
    """(?i)(?<![a-z0-9])(2160p|1080p|720p|480p|bdrip|blu-?ray|web-?dl|webrip|hdrip|dvdrip|remux|imax)(?![a-z0-9])""",
)

/** Best guess of the library category from a release name. Empty when unsure. */
fun guessCategory(name: String?): String = when {
    name.isNullOrBlank() -> ""
    seriesMarkers.containsMatchIn(name) -> "tv"
    musicMarkers.containsMatchIn(name) -> "music"
    movieMarkers.containsMatchIn(name) -> "movie"
    else -> ""
}
