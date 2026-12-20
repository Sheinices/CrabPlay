package org.crabplay

import androidx.collection.LruCache
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.crabplay.updates.fetchDocument
import java.io.IOException

private val imagePath = Regex("""/[a-z0-9_-]{1,150}\.(jpg|jpeg|png|svg|webp)""", RegexOption.IGNORE_CASE)
private val imageSize = Regex("original|w[0-9]+")
private val tmdbId = Regex("""[1-9][0-9]{0,9}""")
private const val TMDB_HOST = "image.tmdb.org"
private const val PRISMA_HOST = "luno.ws"
private val imageHosts = setOf(TMDB_HOST, PRISMA_HOST, "imgru.stull.xyz", "img.luno.ws", "md.imgluno.com")
private val catalogHosts = listOf(PRISMA_HOST to PRISMA_HOST, "api.stull.xyz" to "imgru.stull.xyz")
private val sharedCatalog = ArtworkCatalog()

internal data class ArtworkUrls(
    val backdrops: List<String> = emptyList(),
    val logos: List<String> = emptyList(),
    val posters: List<String> = emptyList(),
)

internal class PlaybackArtwork(
    private val supplied: ArtworkUrls,
    private val prisma: Boolean,
    private val mediaPath: String?,
    private val language: String,
) {
    val previewPoster = supplied.posters.firstOrNull()?.takeIf {
        supplied.backdrops.isEmpty() && mediaPath != null
    }

    suspend fun load(
        showBackdrop: suspend (String) -> Boolean,
        showLogo: suspend (String) -> Boolean,
        catalog: ArtworkCatalog = sharedCatalog,
    ) = coroutineScope {
        // Start a single lookup only if a supplied image is missing or fails to decode.
        val remote by lazy {
            if (mediaPath == null) null else async { catalog.images(mediaPath, language) }
        }
        val background = async {
            loadFirst(supplied.backdrops, showBackdrop) {
                val images = remote?.await() ?: ArtworkUrls()
                images.backdrops + supplied.posters + images.posters
            }
        }
        loadFirst(supplied.logos, showLogo) { remote?.await()?.logos.orEmpty() }
        background.await()
    }

    private suspend fun loadFirst(
        urls: List<String>,
        show: suspend (String) -> Boolean,
        fallback: suspend () -> List<String>,
    ) {
        val tried = mutableSetOf<String>()

        suspend fun tryImages(candidates: List<String>, hasFallback: Boolean): Boolean {
            val options = candidates.flatMap { url ->
                if (prisma) listOfNotNull(url, url.mirror()) else listOf(url)
            }.filter { tried.add(it) }

            for ((index, url) in options.withIndex()) {
                // Give a slow server more time when there is nowhere else to try.
                if (!hasFallback && index == options.lastIndex) return show(url)
                if (withTimeoutOrNull(3_000) { show(url) } == true) return true
            }
            return false
        }

        if (mediaPath == null) {
            tryImages(urls + fallback(), hasFallback = false)
        } else if (!tryImages(urls, hasFallback = true)) {
            tryImages(fallback(), hasFallback = false)
        }
    }
}

internal class ArtworkCatalog(private val fetch: suspend (String, Long) -> String = ::fetchDocument) {
    private val cache = LruCache<String, ArtworkUrls>(24)

    suspend fun images(mediaPath: String, language: String): ArtworkUrls {
        // Only send the TMDB ID, media type and language to PRISMA's public images API.
        val languages = if (language == "en") "en,null" else "$language,en,null"
        val path = "/api/luno/3/$mediaPath/images?include_image_language=$languages&language=$language"
        cache[path]?.let { return it }

        for ((host, imageHost) in catalogHosts) {
            val images = withTimeoutOrNull(2_500) {
                try {
                    val json = fetch("https://$host$path", 512L * 1024)
                    withContext(Dispatchers.Default) {
                        parseObject(json)?.artworkUrls(language, imageHost)
                    }
                } catch (_: IOException) {
                    null
                }
            } ?: continue

            if (images == ArtworkUrls()) continue
            cache.put(path, images)
            return images
        }
        return ArtworkUrls()
    }
}

internal fun playbackArtwork(
    data: String,
    language: String,
    category: String = "",
    poster: String = "",
    logo: String? = null,
): PlaybackArtwork {
    val root = parseObject(data)
    val movie = root?.obj("movie")
    val prisma = root?.text("prisma") == "true"
    val host = if (prisma) PRISMA_HOST else TMDB_HOST
    val embedded = movie?.obj("images")?.artworkUrls(language, host) ?: ArtworkUrls()
    val supplied = ArtworkUrls(
        backdrops = listOfNotNull(
            movie?.text("background_image"),
            movie?.text("backdrop_path"),
        ).mapNotNull { it.imageUrl("w1280", host) } + embedded.backdrops,
        logos = listOfNotNull(
            logo,
            root?.text("logo"),
            movie?.text("logo"),
            movie?.text("logo_path"),
        ).mapNotNull { it.imageUrl("w500", host) } + embedded.logos,
        posters = listOfNotNull(
            movie?.text("img"),
            movie?.text("poster_path"),
            poster,
        ).mapNotNull { it.imageUrl("w780", host) } + embedded.posters,
    )
    val mediaPath = if (prisma) movie?.tmdbPath(category) else null
    return PlaybackArtwork(supplied, prisma, mediaPath, language)
}

private fun parseObject(json: String): JsonObject? {
    if (json.isBlank()) return null
    return runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
}

private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun String.imageUrl(size: String, host: String): String? {
    if (length !in 1..4096) return null
    if (imagePath.matches(this)) {
        val variant = if (endsWith(".svg", ignoreCase = true)) "original" else size
        return "https://$host/t/p/$variant$this"
    }
    val url = toHttpUrlOrNull() ?: return null
    return url.toString().takeIf { url.username.isEmpty() && url.password.isEmpty() }
}

private fun String.mirror(): String? {
    val url = toHttpUrlOrNull() ?: return null
    // Never relay custom URLs, credentials or signed query strings to an image mirror.
    if (url.host !in imageHosts || url.query != null || url.fragment != null) return null
    val parts = url.pathSegments
    if (parts.size != 4 || parts[0] != "t" || parts[1] != "p") return null
    if (!imageSize.matches(parts[2]) || !imagePath.matches("/${parts[3]}")) return null
    val host = if (url.host == TMDB_HOST) PRISMA_HOST else TMDB_HOST
    return "https://$host/t/p/${parts[2]}/${parts[3]}"
}

private fun JsonObject.tmdbPath(category: String): String? {
    // IDs from other catalogs are not necessarily TMDB IDs.
    val native = text("source").orEmpty() in setOf("", "tmdb", "luno")
    val id = text("tmdb_id") ?: text("id")?.takeIf { native } ?: return null
    if (!tmdbId.matches(id)) return null

    val type = listOf(text("media_type"), text("method"), text("type"))
        .firstOrNull { it == "tv" || it == "movie" }
        ?: when {
            category == "tv" || !text("name").isNullOrBlank() -> "tv"
            !text("original_name").isNullOrBlank() || !text("first_air_date").isNullOrBlank() -> "tv"
            get("seasons")?.isJsonArray == true -> "tv"
            (text("number_of_seasons")?.toIntOrNull() ?: 0) > 0 -> "tv"
            else -> "movie"
        }
    return "$type/$id"
}

private fun JsonObject.artworkUrls(language: String, host: String): ArtworkUrls {
    fun candidates(key: String, size: String): List<String> {
        val images = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return images.asSequence()
            .filter { it.isJsonObject }
            .map { it.asJsonObject }
            .filter { imagePath.matches(it.text("file_path").orEmpty()) }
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
            .mapNotNull { it.text("file_path")?.imageUrl(size, host) }
            .distinct()
            .take(3)
            .toList()
    }

    return ArtworkUrls(
        backdrops = candidates("backdrops", "w1280"),
        logos = candidates("logos", "w500"),
        posters = candidates("posters", "w780"),
    )
}
