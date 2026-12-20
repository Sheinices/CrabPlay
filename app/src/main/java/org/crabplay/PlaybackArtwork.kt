package org.crabplay

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.crabplay.updates.fetchDocument
import java.io.IOException

private val logoPath = Regex("""/[a-z0-9_-]{1,150}\.(png|svg|webp)""", RegexOption.IGNORE_CASE)
private val tmdbId = Regex("""[1-9][0-9]{0,9}""")

internal class PlaybackArtwork(
    val backdrop: String?,
    private val logo: String?,
    private val mediaPath: String?,
    private val language: String,
) {
    suspend fun loadLogo(fetch: suspend (String, Long) -> String = ::fetchDocument): String? {
        if (logo != null || mediaPath == null) return logo

        // The Android bridge usually passes just the PRISMA card. Only send the TMDB ID,
        // media type and language to the same public images endpoint as the web player.
        val languages = if (language == "en") "en,null" else "$language,en,null"
        val url = "https://luno.ws/api/luno/3/$mediaPath/images" +
            "?include_image_language=$languages&language=$language"
        return withTimeoutOrNull(5_000) {
            try {
                val json = fetch(url, 512L * 1024)
                withContext(Dispatchers.Default) {
                    parseObject(json)?.localizedLogo(language)
                }
            } catch (_: IOException) {
                null
            }
        }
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
    val backdrop = movie?.text("background_image")?.imageUrl()
        ?: movie?.text("backdrop_path")?.imageUrl("w1280")
        ?: movie?.text("img")?.imageUrl()
        ?: movie?.text("poster_path")?.imageUrl("w780")
        ?: poster.imageUrl()
    val directLogo = sequenceOf(logo, root?.text("logo"), movie?.text("logo"), movie?.text("logo_path"))
        .filterNotNull()
        .firstNotNullOfOrNull { it.imageUrl() ?: it.tmdbLogo() }
        ?: movie?.obj("images")?.localizedLogo(language)
    val mediaPath = if (root?.text("prisma") == "true") movie?.tmdbPath(category) else null
    return PlaybackArtwork(backdrop, directLogo, mediaPath, language)
}

private fun parseObject(json: String): JsonObject? {
    if (json.isBlank()) return null
    return runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
}

private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

private fun String.imageUrl(size: String? = null): String? {
    if (length !in 1..4096) return null
    if (size != null && startsWith("/") && !startsWith("//")) {
        return "https://image.tmdb.org/t/p/$size$this"
    }
    val url = toHttpUrlOrNull() ?: return null
    return url.toString().takeIf { url.username.isEmpty() && url.password.isEmpty() }
}

private fun String.tmdbLogo(): String? {
    if (!logoPath.matches(this)) return null
    return imageUrl(if (endsWith(".svg", ignoreCase = true)) "original" else "w500")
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

private fun JsonObject.localizedLogo(language: String): String? {
    val logos = get("logos")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    return logos.asSequence()
        .filter { it.isJsonObject }
        .map { it.asJsonObject }
        .filter { logoPath.matches(it.text("file_path").orEmpty()) }
        .minByOrNull {
            when (it.text("iso_639_1")) {
                language -> 0
                "en" -> 1
                null, "" -> 2
                else -> 3
            }
        }
        ?.text("file_path")?.tmdbLogo()
}
