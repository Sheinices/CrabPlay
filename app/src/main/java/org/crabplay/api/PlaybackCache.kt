package org.crabplay.api

import com.google.gson.JsonObject

internal data class PlaybackCache(
    val server: String?,
    val speed: Long?,
    val peers: Int?,
    val totalPeers: Int?,
    val seeders: Int?,
    val capacity: Long,
    val filled: Long,
    val ahead: Long?,
    val fileLength: Long,
    val ranges: List<CacheRange>,
)

internal data class CacheRange(val start: Long, val end: Long)

private fun JsonObject.number(name: String): Long? =
    get(name)?.takeUnless { it.isJsonNull }?.asLong?.takeIf { it >= 0 }

private fun JsonObject.count(name: String): Int? =
    number(name)?.takeIf { it <= Int.MAX_VALUE }?.toInt()

internal data class ServerLoad(
    val cacheBytes: Long,
    val disk: Boolean,
    val reservedBytes: Long?,
    val memoryMiB: Int?,
    val readers: Int?,
    val maxReaders: Int?,
)

internal fun JsonObject.serverLoad(): ServerLoad? {
    val cache = number("cache_bytes") ?: return null
    return ServerLoad(
        cacheBytes = cache,
        disk = get("use_disk")?.takeUnless { it.isJsonNull }?.asBoolean == true,
        reservedBytes = number("reserved_bytes"),
        memoryMiB = count("memory_mib")?.takeIf { it > 0 },
        readers = count("active_readers"),
        maxReaders = count("max_readers")?.takeIf { it > 0 },
    )
}

internal fun JsonObject.playbackCache(hash: String, id: Int): PlaybackCache {
    require(get("Hash")?.asString.equals(hash, ignoreCase = true))
    val torrent = getAsJsonObject("Torrent")
    val capacity = requireNotNull(number("Capacity"))
    val filled = requireNotNull(number("Filled"))
    require(capacity > 0 && filled <= capacity)
    val length: Long
    val ranges: List<CacheRange>
    if (has("FileId")) {
        require(count("FileId") == id)
        length = requireNotNull(number("FileLength"))
        val entries = getAsJsonArray("Ranges")
        require(entries.size() <= 256)
        var previous = 0L
        ranges = entries.map {
            val pair = it.asJsonArray
            require(pair.size() == 2)
            val start = pair[0].asLong
            val end = pair[1].asLong
            require(start >= previous && start < end && end <= length)
            previous = end
            CacheRange(start, end)
        }
    } else {
        // Old servers sort the visible files differently from the torrent's
        // physical order and omit padding files. Never infer offsets by summing.
        val file = torrent.getAsJsonArray("file_stats")?.singleOrNull()?.asJsonObject
        length = file?.number("length")?.takeIf {
            file.count("id") == id && it == torrent.number("torrent_size")
        } ?: 0L
        ranges = legacyRanges(length)
    }
    return PlaybackCache(
        server = get("Server")?.asString?.takeIf { SERVER_NAME.matches(it) },
        speed = torrent.number("download_speed"),
        peers = torrent.count("active_peers"),
        totalPeers = torrent.count("total_peers"),
        seeders = torrent.count("connected_seeders"),
        capacity = capacity,
        filled = filled,
        ahead = number("Ahead"),
        fileLength = length,
        ranges = ranges,
    )
}

private val SERVER_NAME = Regex("""CrabServer [0-9][0-9a-zA-Z.+_-]{0,32}""")

private fun JsonObject.legacyRanges(length: Long): List<CacheRange> {
    val size = number("PiecesLength") ?: return emptyList()
    if (length <= 0 || size <= 0) return emptyList()
    val pieces = getAsJsonObject("Pieces") ?: return emptyList()
    val ids = pieces.entrySet().mapNotNull { (_, value) ->
        val piece = value.asJsonObject
        if (piece.get("Completed")?.asBoolean != true) return@mapNotNull null
        piece.number("Id")?.takeIf { it <= (length - 1) / size }
    }.distinct().sorted()
    val result = mutableListOf<CacheRange>()
    for (id in ids) {
        val start = id * size
        val end = start + minOf(size, length - start)
        val last = result.lastOrNull()
        if (last != null && last.end == start) {
            result[result.lastIndex] = CacheRange(last.start, end)
        } else if (result.size < 256) {
            result.add(CacheRange(start, end))
        } else {
            break
        }
    }
    return result
}
