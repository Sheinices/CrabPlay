package org.crabplay.api

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.Reader

private fun JsonObject.text(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString

internal fun JsonObject.toTorrent(): Torrent {
    val hash = text("hash")
    require(hash != null && isInfoHash(hash))

    return Torrent(
        hash = hash,
        title = text("title").orEmpty(),
        name = text("name").orEmpty(),
        category = text("category").orEmpty(),
        poster = text("poster").orEmpty(),
        data = text("data").orEmpty(),
        timestamp = get("timestamp")?.asLong ?: 0,
        size = get("torrent_size")?.asLong ?: 0,
        stat = get("stat").asInt,
        saved = get("saved")?.asBoolean ?: false,
        error = text("error")?.takeIf { it.isNotBlank() },
        loadedSize = get("loaded_size")?.asLong ?: 0,
        preloadedBytes = get("preloaded_bytes")?.asLong ?: 0,
        preloadSize = get("preload_size")?.asLong ?: 0,
        downloadSpeed = get("download_speed")?.asLong ?: 0,
        uploadSpeed = get("upload_speed")?.asLong ?: 0,
        totalPeers = get("total_peers")?.asInt ?: 0,
        activePeers = get("active_peers")?.asInt ?: 0,
        connectedSeeders = get("connected_seeders")?.asInt ?: 0,
        files = get("file_stats")?.takeUnless { it.isJsonNull }?.asJsonArray?.map {
            val file = it.asJsonObject
            val id = file.get("id").asInt
            require(id > 0)
            TorrentFile(
                id = id,
                path = file.get("path").asString,
                length = file.get("length").asLong,
            )
        }.orEmpty(),
    )
}

internal fun JsonObject.toSearchResult(): SearchResult? {
    val link = listOf("Magnet", "Link", "Hash")
        .firstNotNullOfOrNull { key -> text(key)?.takeIf { it.isNotBlank() } }
        ?: return null
    val title = text("Title").orEmpty().ifBlank { text("Name").orEmpty() }
    if (title.isBlank()) {
        return null
    }

    return SearchResult(
        title = title,
        category = text("Categories").orEmpty(),
        link = link,
        size = text("Size").orEmpty(),
        tracker = text("Tracker").orEmpty(),
        seeds = get("Seed")?.asInt ?: 0,
    )
}

// Consume each entry as it arrives, without retaining a JSON tree of the entire library.
internal fun <T : Any> Gson.readArray(
    reader: Reader,
    transform: (JsonObject) -> T?,
): List<T> {
    val input = newJsonReader(reader)
    input.beginArray()
    val records = buildList<T> {
        while (input.hasNext()) {
            val item: JsonObject = fromJson(input, JsonObject::class.java)
            transform(item)?.let { add(it) }
        }
    }
    input.endArray()
    if (input.peek() != JsonToken.END_DOCUMENT) {
        throw IOException("Некорректный ответ CrabServer")
    }
    return records
}
