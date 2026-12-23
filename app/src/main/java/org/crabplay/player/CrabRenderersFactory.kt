package org.crabplay.player

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.text.TextOutput
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderManager
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderMode
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegTextRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import io.github.anilbeesetti.nextlib.media3ext.renderer.NextTextRenderer
import java.util.ArrayList

/**
 * Custom RenderersFactory combining:
 * - Hardware MediaCodec decoding for 4K / HEVC 10-bit / H.264 / AV1 / VP9 / MPEG-2 / MPEG-4 / VC-1 / HDR / Dolby Vision 5/7/8/10
 * - NextLib FFmpeg + dav1d software video fallback
 * - Hardware HDMI/eARC audio passthrough (TrueHD Atmos, DTS:X, DTS-HD MA, E-AC-3 Atmos, AC-3) with NextLib FFmpeg software PCM fallback
 * - Native libass (ASS/SSA) + FFmpeg bitmap (PGS, VobSub, DVB) + Media3/SAMI/CC text subtitle renderers, all supporting live ±10s delay
 */
@OptIn(UnstableApi::class)
internal class CrabRenderersFactory(
    context: Context,
    private val settings: PlayerSettings,
    decoderManager: DecoderManager,
) : NextRenderersFactory(context) {

    init {
        setDecoderManager(decoderManager)
        setEnableDecoderFallback(true)
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
        setEnableAudioFloatOutput(true)
    }

    @Suppress("DEPRECATION")
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        val builder = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        if (!settings.passthrough) {
            builder.setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
        }
        return builder.build()
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        // Native libass (ASS/SSA) & FFmpeg bitmap subtitles (PGS, VobSub, DVB) with live offset support.
        out.add(FfmpegTextRenderer(context, output, outputLooper))
        // Media3 text subtitles (SRT, WebVTT, TTML, CEA-608/708) + custom SAMI parser with live offset support.
        out.add(NextTextRenderer(output, outputLooper, CrabSubtitleDecoderFactory()))
    }

    companion object {
        fun decoderModeFor(pref: VideoDecoderPref): DecoderMode = when (pref) {
            VideoDecoderPref.AUTO -> DecoderMode.AUTO
            VideoDecoderPref.HARDWARE -> DecoderMode.HARDWARE
            VideoDecoderPref.SOFTWARE -> DecoderMode.FFMPEG
        }
    }
}
