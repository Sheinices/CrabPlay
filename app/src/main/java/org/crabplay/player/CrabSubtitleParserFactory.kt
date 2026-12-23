package org.crabplay.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.text.SubtitleDecoderFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SimpleSubtitleDecoder
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.SubtitleDecoder
import androidx.media3.extractor.text.SubtitleParser
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary

/**
 * Adds SAMI (.smi/.sami) support on top of Media3's DefaultSubtitleParserFactory while keeping
 * ASS/SSA, PGS, VobSub and DVB untranscoded so NextLib's native libass/FFmpeg renderer draws them.
 */
@OptIn(UnstableApi::class)
internal class CrabSubtitleParserFactory(
    private val delegate: DefaultSubtitleParserFactory = DefaultSubtitleParserFactory(),
) : SubtitleParser.Factory {

    override fun supportsFormat(format: Format): Boolean {
        val mime = format.sampleMimeType
        if (isNativeSubtitleMime(mime)) return false
        if (isSami(mime)) return true
        return delegate.supportsFormat(format)
    }

    override fun getCueReplacementBehavior(format: Format): Int {
        if (isSami(format.sampleMimeType)) return Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE
        return delegate.getCueReplacementBehavior(format)
    }

    override fun create(format: Format): SubtitleParser {
        if (isSami(format.sampleMimeType)) return SamiSubtitleParser()
        return delegate.create(format)
    }

    companion object {
        fun isSami(mimeType: String?): Boolean =
            mimeType.equals(MIME_TYPE_SAMI, ignoreCase = true) ||
                mimeType.equals("text/x-sami", ignoreCase = true) ||
                mimeType.equals("application/smil", ignoreCase = true)

        fun isNativeSubtitleMime(mimeType: String?): Boolean = when (mimeType) {
            MimeTypes.TEXT_SSA -> FfmpegLibrary.isAvailable()
            MimeTypes.APPLICATION_PGS,
            MimeTypes.APPLICATION_VOBSUB,
            MimeTypes.APPLICATION_DVBSUBS -> FfmpegLibrary.supportsFormat(mimeType)
            else -> false
        }
    }
}

@OptIn(UnstableApi::class)
private class SamiSubtitleDecoder : SimpleSubtitleDecoder("SamiSubtitleDecoder") {
    private val parser = SamiSubtitleParser()

    override fun decode(data: ByteArray, length: Int, reset: Boolean): Subtitle {
        if (reset) parser.reset()
        return parser.parseToLegacySubtitle(data, 0, length)
    }
}

@OptIn(UnstableApi::class)
internal class CrabSubtitleDecoderFactory(
    private val delegate: SubtitleDecoderFactory = SubtitleDecoderFactory.DEFAULT,
) : SubtitleDecoderFactory {

    override fun supportsFormat(format: Format): Boolean {
        if (CrabSubtitleParserFactory.isSami(format.sampleMimeType)) return true
        return delegate.supportsFormat(format)
    }

    override fun createDecoder(format: Format): SubtitleDecoder {
        if (CrabSubtitleParserFactory.isSami(format.sampleMimeType)) {
            return SamiSubtitleDecoder()
        }
        return delegate.createDecoder(format)
    }
}
