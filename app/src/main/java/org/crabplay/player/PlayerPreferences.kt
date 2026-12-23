package org.crabplay.player

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit

internal enum class VideoDecoderPref(val id: String) {
    AUTO("auto"),
    HARDWARE("hardware"),
    SOFTWARE("software");

    companion object {
        fun fromId(id: String?): VideoDecoderPref = entries.find { it.id == id } ?: AUTO
    }
}

internal enum class Dv7Mode(val id: String) {
    AUTO("auto"),
    HDR10_FALLBACK("hdr10");

    companion object {
        fun fromId(id: String?): Dv7Mode = entries.find { it.id == id } ?: AUTO
    }
}

internal enum class VideoScaleMode(val id: String) {
    FIT("fit"),
    FILL("fill"),
    ZOOM_21_9("zoom_21_9"),
    ZOOM_115("zoom_115"),
    STRETCH("stretch"),
    RATIO_16_9("16_9"),
    RATIO_4_3("4_3");

    fun next(): VideoScaleMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(id: String?): VideoScaleMode = entries.find { it.id == id } ?: FIT
    }
}

internal enum class SubtitleTextScale(val id: String, val fraction: Float) {
    SMALL("small", 0.042f),
    NORMAL("normal", 0.0533f),
    LARGE("large", 0.068f),
    EXTRA_LARGE("xlarge", 0.084f);

    companion object {
        fun fromId(id: String?): SubtitleTextScale = entries.find { it.id == id } ?: NORMAL
    }
}

internal data class PlayerSettings(
    val decoder: VideoDecoderPref = VideoDecoderPref.AUTO,
    val passthrough: Boolean = true,
    val dv7Mode: Dv7Mode = Dv7Mode.AUTO,
    val autoForcedSubtitles: Boolean = true,
    val frameRateMatching: Boolean = true,
    val showInfoPanel: Boolean = true,
    val seekStepSeconds: Int = 10,
    val scaleMode: VideoScaleMode = VideoScaleMode.FIT,
    val subtitleTextScale: SubtitleTextScale = SubtitleTextScale.NORMAL,
    val preferredAudioLanguage: String = "",
    val preferredSubtitleLanguage: String = "",
)

internal class PlayerPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("player_settings", Context.MODE_PRIVATE)
    private val defaultPassthrough =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION

    fun load(): PlayerSettings = PlayerSettings(
        decoder = VideoDecoderPref.fromId(prefs.getString(KEY_DECODER, null)),
        passthrough = prefs.getBoolean(KEY_PASSTHROUGH, defaultPassthrough),
        dv7Mode = Dv7Mode.fromId(prefs.getString(KEY_DV7_MODE, null)),
        autoForcedSubtitles = prefs.getBoolean(KEY_AUTO_FORCED_SUBS, true),
        frameRateMatching = prefs.getBoolean(KEY_FRAME_RATE_MATCHING, true),
        showInfoPanel = prefs.getBoolean(KEY_SHOW_INFO_PANEL, true),
        seekStepSeconds = prefs.getInt(KEY_SEEK_STEP, 10).takeIf { it in VALID_SEEK_STEPS } ?: 10,
        scaleMode = VideoScaleMode.fromId(prefs.getString(KEY_SCALE_MODE, null)),
        subtitleTextScale = SubtitleTextScale.fromId(prefs.getString(KEY_SUBTITLE_SCALE, null)),
        preferredAudioLanguage = prefs.getString(KEY_AUDIO_LANG, "").orEmpty(),
        preferredSubtitleLanguage = prefs.getString(KEY_SUBTITLE_LANG, "").orEmpty(),
    )

    fun save(settings: PlayerSettings) {
        prefs.edit {
            putString(KEY_DECODER, settings.decoder.id)
            putBoolean(KEY_PASSTHROUGH, settings.passthrough)
            putString(KEY_DV7_MODE, settings.dv7Mode.id)
            putBoolean(KEY_AUTO_FORCED_SUBS, settings.autoForcedSubtitles)
            putBoolean(KEY_FRAME_RATE_MATCHING, settings.frameRateMatching)
            putBoolean(KEY_SHOW_INFO_PANEL, settings.showInfoPanel)
            putInt(KEY_SEEK_STEP, settings.seekStepSeconds)
            putString(KEY_SCALE_MODE, settings.scaleMode.id)
            putString(KEY_SUBTITLE_SCALE, settings.subtitleTextScale.id)
            putString(KEY_AUDIO_LANG, settings.preferredAudioLanguage)
            putString(KEY_SUBTITLE_LANG, settings.preferredSubtitleLanguage)
        }
    }

    companion object {
        val VALID_SEEK_STEPS = listOf(5, 10, 15, 30)
        const val MIN_SUBTITLE_DELAY_MS = -10_000L
        const val MAX_SUBTITLE_DELAY_MS = 10_000L

        private const val KEY_DECODER = "decoder"
        private const val KEY_PASSTHROUGH = "passthrough"
        private const val KEY_DV7_MODE = "dv7_mode"
        private const val KEY_AUTO_FORCED_SUBS = "auto_forced_subs"
        private const val KEY_FRAME_RATE_MATCHING = "frame_rate_matching"
        private const val KEY_SHOW_INFO_PANEL = "show_info_panel"
        private const val KEY_SEEK_STEP = "seek_step"
        private const val KEY_SCALE_MODE = "scale_mode"
        private const val KEY_SUBTITLE_SCALE = "subtitle_scale"
        private const val KEY_AUDIO_LANG = "audio_lang"
        private const val KEY_SUBTITLE_LANG = "subtitle_lang"
    }
}
