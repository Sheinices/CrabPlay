package org.crabplay.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegSubtitleExtractorsFactory

/**
 * Configures Media3 + NextLib extractors for broad container support:
 * - MKV, MP4/MOV, WebM, TS, M2TS (with HDMV DTS/TrueHD/PGS flags), AVI, VOB/MPG (MPEG-PS), Ogg
 * - Preserves ASS/SSA, PGS, VobSub, DVB for NextLib's native libass/FFmpeg renderer
 * - Adds SAMI subtitle parsing
 * - Optionally strips Dolby Vision Profile 7 metadata down to the HDR10/HEVC base layer
 *   without touching Profiles 5, 8, or 10.
 */
@OptIn(UnstableApi::class)
internal class CrabExtractorsFactory(
    private val dv7Mode: Dv7Mode,
) : ExtractorsFactory {

    private val subtitleParsers = CrabSubtitleParserFactory()
    private val delegate: FfmpegSubtitleExtractorsFactory = FfmpegSubtitleExtractorsFactory(
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS),
    ).apply {
        setSubtitleParserFactory(subtitleParsers)
    }

    override fun createExtractors(): Array<Extractor> =
        wrapIfNeeded(delegate.createExtractors())

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> =
        wrapIfNeeded(delegate.createExtractors(uri, responseHeaders))

    private fun wrapIfNeeded(extractors: Array<Extractor>): Array<Extractor> {
        if (dv7Mode != Dv7Mode.HDR10_FALLBACK) return extractors
        return Array(extractors.size) { index -> Dv7FallbackExtractor(extractors[index]) }
    }
}

@OptIn(UnstableApi::class)
private class Dv7FallbackExtractor(
    private val delegate: Extractor,
) : Extractor {
    override fun sniff(input: ExtractorInput): Boolean = delegate.sniff(input)

    override fun init(output: ExtractorOutput) {
        delegate.init(Dv7RewriteExtractorOutput(output))
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int =
        delegate.read(input, seekPosition)

    override fun seek(position: Long, timeUs: Long) = delegate.seek(position, timeUs)

    override fun release() = delegate.release()

    override fun getUnderlyingImplementation(): Extractor = delegate.underlyingImplementation
}

@OptIn(UnstableApi::class)
private class Dv7RewriteExtractorOutput(
    private val delegate: ExtractorOutput,
) : ExtractorOutput {
    override fun track(id: Int, type: Int): TrackOutput {
        val original = delegate.track(id, type)
        return if (type == C.TRACK_TYPE_VIDEO) Dv7RewriteTrackOutput(original) else original
    }

    override fun endTracks() = delegate.endTracks()

    override fun seekMap(seekMap: SeekMap) = delegate.seekMap(seekMap)
}

@OptIn(UnstableApi::class)
private class Dv7RewriteTrackOutput(
    private val delegate: TrackOutput,
) : TrackOutput {
    override fun format(format: Format) {
        delegate.format(rewriteDv7IfNeeded(format))
    }

    override fun sampleData(
        input: DataReader,
        length: Int,
        allowEndOfInput: Boolean,
        sampleDataPart: Int,
    ): Int = delegate.sampleData(input, length, allowEndOfInput, sampleDataPart)

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        delegate.sampleData(data, length, sampleDataPart)
    }

    override fun sampleMetadata(
        timeUs: Long,
        flags: Int,
        size: Int,
        offset: Int,
        cryptoData: TrackOutput.CryptoData?,
    ) = delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData)
}

@OptIn(UnstableApi::class)
internal fun rewriteDv7IfNeeded(format: Format): Format {
    if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return format
    val codecs = format.codecs.orEmpty().lowercase()
    val isDv7 = codecs.startsWith("dvhe.07") || codecs.startsWith("dvh1.07")
    if (!isDv7) return format
    return format.buildUpon()
        .setSampleMimeType(MimeTypes.VIDEO_H265)
        .setCodecs(null)
        .build()
}
