package org.crabplay.api

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness

private const val PROBE_OUTPUT_LIMIT = 4L * 1024 * 1024
private val probeJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal data class MediaInfo(
    val container: String?,
    val durationSeconds: Long?,
    val bitRate: Long?,
    val tracks: List<MediaTrack>,
)

internal enum class TrackKind { VIDEO, AUDIO, SUBTITLE }

internal data class MediaTrack(
    val kind: TrackKind,
    val codec: String?,
    val language: String?,
    val title: String?,
    val resolution: String?,
    val profile: String?,
    val layout: String?,
    val channels: Int?,
    val sampleRate: Int?,
    val isDefault: Boolean,
    val isForced: Boolean,
)

internal suspend fun CrabApi.mediaInfo(hash: String, id: Int): MediaInfo {
    require(isInfoHash(hash) && id > 0)
    return request("ffp/$hash/$id") { body ->
        // Match the server's ceiling even if this is a remote endpoint.
        require(!body.source().request(PROBE_OUTPUT_LIMIT + 1))
        val root = probeJson.fromJson(body.charStream(), JsonObject::class.java)
        val format = root.obj("format")
        val streams = root.get("streams")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.filterIsInstance<JsonObject>()
            .orEmpty()
        val tracks = streams.mapNotNull { it.toTrack() }
        val container = format?.field("format_long_name") ?: format?.field("format_name")
        val duration = format?.duration() ?: streams.mapNotNull { it.duration() }.maxOrNull()
        val bitRate = format?.field("bit_rate")?.toLongOrNull()?.takeIf { it > 0 }
        require(container != null || duration != null || tracks.isNotEmpty())
        MediaInfo(container, duration, bitRate, tracks)
    }
}

private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

// ffprobe mixes JSON numbers with numeric strings and can use N/A for missing values.
private fun JsonObject.field(key: String): String? {
    val value = get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: return null
    if (value.isEmpty() || value.equals("N/A", true) || value.equals("unknown", true)) {
        return null
    }
    return value.take(256)
}

private fun JsonObject.number(key: String) = field(key)?.toIntOrNull()?.takeIf { it > 0 }

private fun JsonObject.duration(): Long? {
    val seconds = field("duration")?.toDoubleOrNull() ?: return null
    return seconds.takeIf { it.isFinite() && it > 0 && it < Long.MAX_VALUE }?.toLong()
}

private fun JsonObject.toTrack(): MediaTrack? {
    val flags = obj("disposition")
    if (flags?.field("attached_pic") == "1") {
        return null
    }

    val kind = when (field("codec_type")) {
        "video" -> TrackKind.VIDEO
        "audio" -> TrackKind.AUDIO
        "subtitle" -> TrackKind.SUBTITLE
        else -> return null
    }
    val tags = obj("tags")
    val width = number("width")
    val height = number("height")
    val resolution = if (width != null && height != null) "$width × $height" else null
    return MediaTrack(
        kind = kind,
        codec = field("codec_name")?.uppercase() ?: field("codec_long_name"),
        language = tags?.field("language")?.uppercase()?.takeUnless { it == "UND" },
        title = tags?.field("title"),
        resolution = resolution,
        profile = field("profile"),
        layout = field("channel_layout"),
        channels = number("channels"),
        sampleRate = number("sample_rate"),
        isDefault = flags?.field("default") == "1",
        isForced = flags?.field("forced") == "1",
    )
}
