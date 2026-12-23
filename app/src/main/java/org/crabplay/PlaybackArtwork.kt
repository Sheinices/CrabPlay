package org.crabplay

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val imagePath = Regex("""/[a-z0-9_-]{1,150}\.(jpg|jpeg|png|svg|webp)""", RegexOption.IGNORE_CASE)
private val imageSize = Regex("original|w[0-9]+")

internal class PlaybackArtwork(
    private val backgrounds: List<String>,
    private val logos: List<String>,
) {
    fun previewPoster(stored: String?): String? {
        val poster = stored?.httpImage()?.toString() ?: return null
        return poster.takeUnless { it == backgrounds.firstOrNull() }
    }

    suspend fun load(
        showBackdrop: suspend (String) -> Boolean,
        showLogo: suspend (String) -> Boolean,
    ) = coroutineScope {
        val background = async { loadFirst(backgrounds, showBackdrop) }
        loadFirst(logos, showLogo)
        background.await()
    }

    suspend fun loadLogo(showLogo: suspend (String) -> Boolean) {
        loadFirst(logos, showLogo)
    }

    private suspend fun loadFirst(urls: List<String>, show: suspend (String) -> Boolean) {
        for ((index, url) in urls.withIndex()) {
            // Give a slow server more time when there is nowhere else to try.
            if (index == urls.lastIndex) {
                show(url)
                return
            }
            if (withTimeoutOrNull(3_000) { show(url) } == true) return
        }
    }
}

internal fun playbackArtwork(
    data: String,
    language: String,
    poster: String = "",
    logo: String? = null,
): PlaybackArtwork {
    val root = parseObject(data)
    val movie = root?.obj("movie")
    val images = movie?.obj("images")
    val posters = listOfNotNull(
        movie?.text("img"),
        poster,
        movie?.text("poster"),
        movie?.text("poster_path"),
    )
    val base = posters.firstNotNullOfOrNull { it.imageBase() }

    fun candidates(key: String, size: String, supplied: List<String>): List<String> {
        // Prefer complete links, even when an earlier field contains a relative path.
        val direct = supplied.sortedBy { it.startsWith('/') }
            .mapNotNull { it.imageUrl(size, base) }
        val embedded = images?.embeddedImages(key, language, size, base).orEmpty()
        return direct + embedded
    }

    val backdrops = candidates(
        "backdrops",
        "w1280",
        listOfNotNull(movie?.text("background_image"), movie?.text("backdrop_path")),
    )
    val logos = candidates(
        "logos",
        "w500",
        listOfNotNull(logo, root?.text("logo"), movie?.text("logo"), movie?.text("logo_path")),
    )
    return PlaybackArtwork(
        backgrounds = (backdrops + candidates("posters", "w780", posters)).distinct(),
        logos = logos.distinct(),
    )
}

private fun parseObject(json: String): JsonObject? {
    if (json.isBlank()) return null
    return runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
}

private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun String.httpImage(): HttpUrl? {
    if (length !in 1..4096) return null
    if (!startsWith("http://", ignoreCase = true) && !startsWith("https://", ignoreCase = true)) return null
    if (any { it.isISOControl() || it == '\\' }) return null
    val url = toHttpUrlOrNull() ?: return null
    return url.takeIf { it.username.isEmpty() && it.password.isEmpty() }
}

private fun String.imageBase(): HttpUrl? {
    val url = httpImage() ?: return null
    if (!imagePath.matches("/${url.pathSegments.last()}")) return null

    // Lampa may join the size and file name with two slashes. Preserve the proxy prefix.
    val folder = url.encodedPath.substringBeforeLast('/').removeSuffix("/")
    if (!imageSize.matches(folder.substringAfterLast('/'))) return null
    val base = folder.substringBeforeLast('/')
    if (!base.endsWith("/t/p")) return null

    return url.newBuilder()
        .encodedPath("$base/")
        .query(null)
        .fragment(null)
        .build()
}

private fun String.imageUrl(size: String, base: HttpUrl?): String? {
    if (!imagePath.matches(this)) return httpImage()?.toString()
    val variant = if (endsWith(".svg", ignoreCase = true)) "original" else size
    return base?.resolve("$variant$this")?.toString()
}

private fun JsonObject.embeddedImages(
    key: String,
    language: String,
    size: String,
    base: HttpUrl?,
): List<String> {
    val images = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    return images.asSequence()
        .filter { it.isJsonObject }
        .map { it.asJsonObject }
        .sortedBy {
            val locale = it.text("iso_639_1")
            when {
                key == "backdrops" && locale.isNullOrEmpty() -> 0
                locale == language -> 1
                locale == "en" -> 2
                locale.isNullOrEmpty() -> 3
                else -> 4
            }
        }
        .mapNotNull { it.text("file_path")?.imageUrl(size, base) }
        .distinct()
        .take(3)
        .toList()
}
