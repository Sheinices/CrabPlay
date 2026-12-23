package org.crabplay.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import org.crabplay.player.disc.DiscKind
import java.util.Locale

internal data class QualityBadge(
    val text: String,
    val highlighted: Boolean = false,
)

internal data class AudioTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val title: String,
    val subtitle: String,
    val codecBadge: String,
    val channelBadge: String?,
    val language: String?,
    val isSelected: Boolean,
    val isDefault: Boolean,
    val isSupported: Boolean,
    val isApacUnsupported: Boolean,
)

internal data class SubtitleTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val title: String,
    val formatBadge: String,
    val language: String?,
    val isSelected: Boolean,
    val isForced: Boolean,
    val isExternal: Boolean,
    val isClosedCaption: Boolean,
    val isDefault: Boolean,
    val isSupported: Boolean,
)

internal enum class SubtitleMode { OFF, FORCED_ONLY, TRACK }

@OptIn(UnstableApi::class)
internal object PlayerMediaInfo {

    fun buildQualityBadges(
        videoFormat: Format?,
        audioFormat: Format?,
        discKind: DiscKind?,
        containerName: String?,
    ): List<QualityBadge> {
        val badges = mutableListOf<QualityBadge>()
        if (videoFormat != null) {
            resolutionLabel(videoFormat.width, videoFormat.height)?.let {
                badges += QualityBadge(it)
            }
            hdrBadge(videoFormat)?.let {
                badges += QualityBadge(it, highlighted = true)
            }
            videoCodecLabel(videoFormat)?.let {
                badges += QualityBadge(it)
            }
        }
        if (audioFormat != null) {
            val audio = audioCodecLabel(audioFormat)
            val ch = channelLayoutLabel(audioFormat.channelCount)
            val combined = if (ch != null && !audio.contains(ch)) "$audio $ch" else audio
            if (combined.isNotBlank()) {
                val spatial = audio.contains("Atmos") || audio.contains("DTS:X") || audio.contains("DTS-HD")
                badges += QualityBadge(combined, highlighted = spatial)
            }
        }
        val container = discKind?.badge ?: containerName?.uppercase(Locale.US)
        if (!container.isNullOrBlank()) {
            badges += QualityBadge(container)
        }
        return badges
    }

    fun resolutionLabel(width: Int, height: Int): String? {
        val maxDim = maxOf(width, height)
        val minDim = minOf(width, height)
        return when {
            maxDim <= 0 -> null
            maxDim >= 7600 || minDim >= 4300 -> "8K"
            maxDim >= 3800 || minDim >= 2100 -> "4K"
            maxDim >= 2500 || minDim >= 1400 -> "1440p"
            maxDim >= 1900 || minDim >= 1040 -> "1080p"
            maxDim >= 1260 || minDim >= 700 -> "720p"
            minDim > 0 -> "${minDim}p"
            else -> null
        }
    }

    fun hdrBadge(format: Format): String? {
        val mime = format.sampleMimeType.orEmpty()
        val codecs = format.codecs.orEmpty().lowercase(Locale.US)
        if (mime == MimeTypes.VIDEO_DOLBY_VISION ||
            codecs.startsWith("dvhe") || codecs.startsWith("dvh1") ||
            codecs.startsWith("dvav") || codecs.startsWith("dva1") ||
            codecs.startsWith("dav1")
        ) {
            val profile = dolbyVisionProfile(codecs)
            return if (profile != null) "DV P$profile" else "Dolby Vision"
        }
        val color: ColorInfo? = format.colorInfo
        if (color != null) {
            if (color.colorTransfer == C.COLOR_TRANSFER_HLG) {
                return "HLG"
            } else if (color.colorTransfer == C.COLOR_TRANSFER_ST2084) {
                val hasDynamic = color.hdrStaticInfo != null && codecs.contains("hdr10+")
                return if (hasDynamic) "HDR10+" else "HDR10"
            }
        }
        return null
    }

    internal fun dolbyVisionProfile(codecs: String): Int? {
        val match = Regex("(?:dvhe|dvh1|dvav|dva1|dav1)\\.(\\d{2})").find(codecs.lowercase(Locale.US))
            ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    fun videoCodecLabel(format: Format): String? {
        val mime = format.sampleMimeType ?: return null
        val bitDepth = format.colorInfo?.lumaBitdepth ?: Format.NO_VALUE
        val is10Bit = bitDepth >= 10 || is10BitCodecString(format.codecs)
        return when (mime) {
            MimeTypes.VIDEO_H265, MimeTypes.VIDEO_DOLBY_VISION -> {
                if (format.codecs.orEmpty().startsWith("dav1", ignoreCase = true)) {
                    if (is10Bit) "AV1 10-bit" else "AV1"
                } else {
                    if (is10Bit) "HEVC 10-bit" else "HEVC"
                }
            }
            MimeTypes.VIDEO_H264 -> if (is10Bit) "H.264 10-bit" else "H.264"
            MimeTypes.VIDEO_AV1 -> if (is10Bit) "AV1 10-bit" else "AV1"
            MimeTypes.VIDEO_VP9 -> if (is10Bit) "VP9 10-bit" else "VP9"
            MimeTypes.VIDEO_VP8 -> "VP8"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.VIDEO_MPEG -> "MPEG"
            MimeTypes.VIDEO_MP4V -> "MPEG-4"
            MimeTypes.VIDEO_VC1 -> "VC-1"
            else -> mime.substringAfter('/').uppercase(Locale.US)
        }
    }

    private fun is10BitCodecString(codecs: String?): Boolean {
        val c = codecs.orEmpty().lowercase(Locale.US)
        return c.startsWith("hev1.2.") || c.startsWith("hvc1.2.") ||
            c.startsWith("av01.0.0") && c.contains(".10") ||
            c.startsWith("vp09.02.") || c.startsWith("dvhe.") || c.startsWith("dvh1.")
    }

    fun audioCodecLabel(format: Format): String {
        val mime = format.sampleMimeType.orEmpty().lowercase(Locale.US)
        val codecs = format.codecs.orEmpty().lowercase(Locale.US)
        val label = format.label.orEmpty().lowercase(Locale.US)
        if (isApacFormat(format)) return "APAC"
        return when (mime) {
            MimeTypes.AUDIO_TRUEHD -> if ("atmos" in label || "joc" in codecs) "TrueHD Atmos" else "TrueHD"
            "audio/vnd.dts.uhd", "audio/vnd.dts.uhd;profile=p2" -> "DTS:X"
            MimeTypes.AUDIO_DTS_HD -> if ("dts:x" in label || "dtsx" in label || "uhd" in codecs) "DTS:X" else "DTS-HD MA"
            MimeTypes.AUDIO_DTS -> "DTS"
            MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3 Atmos"
            MimeTypes.AUDIO_E_AC3 -> if ("atmos" in label || "joc" in codecs) "E-AC-3 Atmos" else "E-AC-3"
            MimeTypes.AUDIO_AC3 -> "AC-3"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_MLAW, MimeTypes.AUDIO_ALAW -> "PCM"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_MPEG_L2 -> "MP2"
            MimeTypes.AUDIO_MPEG_L1 -> "MP1"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            else -> {
                if (codecs.contains("apac")) "APAC"
                else mime.substringAfter('/').uppercase(Locale.US)
            }
        }
    }

    fun isApacFormat(format: Format): Boolean {
        val mime = format.sampleMimeType.orEmpty().lowercase(Locale.US)
        val codecs = format.codecs.orEmpty().lowercase(Locale.US)
        return "apac" in mime || "apac" in codecs
    }

    fun channelLayoutLabel(channels: Int): String? = when (channels) {
        1 -> "1.0"
        2 -> "2.0"
        3 -> "2.1"
        4 -> "4.0"
        5 -> "5.0"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> if (channels > 0) "${channels}ch" else null
    }

    fun subtitleFormatLabel(format: Format): String {
        val mime = format.sampleMimeType.orEmpty().lowercase(Locale.US)
        return when (mime) {
            MimeTypes.APPLICATION_SUBRIP -> "SRT"
            MimeTypes.TEXT_SSA -> "ASS"
            MIME_TYPE_SAMI, "text/x-sami", "application/smil" -> "SAMI"
            MimeTypes.APPLICATION_PGS -> "PGS"
            MimeTypes.APPLICATION_VOBSUB -> "VobSub"
            MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_CEA708, MimeTypes.APPLICATION_MP4CEA608 -> "CC"
            MimeTypes.TEXT_VTT -> "VTT"
            MimeTypes.APPLICATION_TTML -> "TTML"
            MimeTypes.APPLICATION_DVBSUBS -> "DVB"
            else -> mime.substringAfter('/').uppercase(Locale.US).ifBlank { "SUB" }
        }
    }

    fun containerLabelFromUri(uri: String): String? {
        val segment = uri.substringBefore('?').substringAfterLast('/')
        val ext = segment.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "mkv" -> "MKV"
            "mp4", "m4v" -> "MP4"
            "mov" -> "MOV"
            "m2ts", "mts" -> "M2TS"
            "ts" -> "TS"
            "webm" -> "WebM"
            "avi" -> "AVI"
            "vob" -> "VOB"
            "mpg", "mpeg" -> "MPG"
            "ogg", "ogv", "oga" -> "Ogg"
            "flac" -> "FLAC"
            "iso" -> "ISO"
            else -> null
        }
    }

    fun languageDisplayName(code: String?): String? {
        val raw = code?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) } ?: return null
        val locale = Locale.forLanguageTag(raw.replace('_', '-'))
        val display = locale.getDisplayLanguage(Locale.getDefault())
        return if (display.isNullOrBlank() || display.equals(raw, ignoreCase = true)) {
            raw.uppercase(Locale.US)
        } else {
            display.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }
    }

    fun extractAudioTracks(tracks: Tracks): List<AudioTrackOption> {
        val result = mutableListOf<AudioTrackOption>()
        var trackNumber = 1
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val codec = audioCodecLabel(format)
                val channels = channelLayoutLabel(format.channelCount)
                val lang = languageDisplayName(format.language)
                val customLabel = format.label?.trim()?.takeIf { it.isNotEmpty() }
                val title = when {
                    customLabel != null && lang != null && !customLabel.contains(lang, ignoreCase = true) ->
                        "$lang · $customLabel"
                    customLabel != null -> customLabel
                    lang != null -> lang
                    else -> "Track $trackNumber"
                }
                val detailParts = buildList {
                    if (format.sampleRate > 0) add("${format.sampleRate / 1000} kHz")
                    if (format.bitrate > 0) add("${format.bitrate / 1000} kbps")
                }
                val isApac = isApacFormat(format)
                result += AudioTrackOption(
                    groupIndex = groupIndex,
                    trackIndex = trackIndex,
                    title = title,
                    subtitle = detailParts.joinToString(" · "),
                    codecBadge = codec,
                    channelBadge = channels,
                    language = format.language,
                    isSelected = group.isTrackSelected(trackIndex),
                    isDefault = (format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0,
                    isSupported = group.isTrackSupported(trackIndex) && !isApac,
                    isApacUnsupported = isApac,
                )
                trackNumber++
            }
        }
        return result
    }

    fun extractSubtitleTracks(tracks: Tracks): List<SubtitleTrackOption> {
        val result = mutableListOf<SubtitleTrackOption>()
        var trackNumber = 1
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val mime = format.sampleMimeType.orEmpty().lowercase(Locale.US)
                val isCc = mime == MimeTypes.APPLICATION_CEA608 ||
                    mime == MimeTypes.APPLICATION_CEA708 ||
                    mime == MimeTypes.APPLICATION_MP4CEA608 ||
                    (format.roleFlags and C.ROLE_FLAG_CAPTION) != 0
                val isForced = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 ||
                    format.label.orEmpty().contains("forced", ignoreCase = true) ||
                    format.label.orEmpty().contains("форс", ignoreCase = true) ||
                    format.label.orEmpty().contains("принуд", ignoreCase = true)
                val isExternal = format.id?.startsWith(EXTERNAL_SUB_ID_PREFIX) == true
                val lang = languageDisplayName(format.language)
                val customLabel = format.label?.trim()?.takeIf { it.isNotEmpty() }
                val title = when {
                    customLabel != null && lang != null && !customLabel.contains(lang, ignoreCase = true) ->
                        "$lang · $customLabel"
                    customLabel != null -> customLabel
                    lang != null -> lang
                    isCc -> "Closed Captions $trackNumber"
                    else -> "Subtitles $trackNumber"
                }
                result += SubtitleTrackOption(
                    groupIndex = groupIndex,
                    trackIndex = trackIndex,
                    title = title,
                    formatBadge = subtitleFormatLabel(format),
                    language = format.language,
                    isSelected = group.isTrackSelected(trackIndex),
                    isForced = isForced,
                    isExternal = isExternal,
                    isClosedCaption = isCc,
                    isDefault = (format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0,
                    isSupported = group.isTrackSupported(trackIndex),
                )
                trackNumber++
            }
        }
        return result
    }

    /**
     * Picks the best forced subtitle track matching the active audio language (or first forced
     * track when language cannot be matched).
     */
    fun findForcedSubtitle(
        subtitles: List<SubtitleTrackOption>,
        activeAudioLanguage: String?,
    ): SubtitleTrackOption? {
        val forced = subtitles.filter { it.isForced && it.isSupported }
        if (forced.isEmpty()) return null
        val audioLang = activeAudioLanguage?.lowercase(Locale.US)?.substringBefore('-')
        if (!audioLang.isNullOrBlank()) {
            forced.firstOrNull {
                it.language?.lowercase(Locale.US)?.substringBefore('-') == audioLang
            }?.let { return it }
        }
        return forced.firstOrNull { it.isDefault } ?: forced.first()
    }

    const val EXTERNAL_SUB_ID_PREFIX = "crab_ext_sub:"
}
