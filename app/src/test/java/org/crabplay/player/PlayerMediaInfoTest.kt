package org.crabplay.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.crabplay.api.TorrentFile
import org.crabplay.player.disc.DiscKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class PlayerMediaInfoTest {

    @Test
    fun buildsQualityBadgesFor4kDolbyVisionProfilesAndAtmos() {
        val dv8 = Format.Builder()
            .setWidth(3840)
            .setHeight(2160)
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.08.06")
            .setColorInfo(ColorInfo.Builder().setLumaBitdepth(10).build())
            .build()
        val truehdAtmos = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_TRUEHD)
            .setLabel("English TrueHD Atmos")
            .setChannelCount(8)
            .build()

        val badges = PlayerMediaInfo.buildQualityBadges(dv8, truehdAtmos, DiscKind.BDMV, null)
        val texts = badges.map { it.text }
        assertTrue(texts.contains("4K"))
        assertTrue(texts.contains("DV P8"))
        assertTrue(texts.contains("HEVC 10-bit"))
        assertTrue(texts.contains("TrueHD Atmos 7.1"))
        assertTrue(texts.contains("BDMV"))
    }

    @Test
    fun detectsDolbyVisionProfiles5_7_8_10AndHdrFormats() {
        assertEquals(5, PlayerMediaInfo.dolbyVisionProfile("dvhe.05.06"))
        assertEquals(7, PlayerMediaInfo.dolbyVisionProfile("dvhe.07.06"))
        assertEquals(8, PlayerMediaInfo.dolbyVisionProfile("dvh1.08.01"))
        assertEquals(10, PlayerMediaInfo.dolbyVisionProfile("dav1.10.08"))

        val hdr10 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setColorInfo(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build())
            .build()
        assertEquals("HDR10", PlayerMediaInfo.hdrBadge(hdr10))

        val hlg = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setColorInfo(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_HLG).build())
            .build()
        assertEquals("HLG", PlayerMediaInfo.hdrBadge(hlg))
    }

    @Test
    fun rewritesOnlyDolbyVisionProfile7ToHevcBaseLayer() {
        val dv7 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.07.06")
            .build()
        val rewritten = rewriteDv7IfNeeded(dv7)
        assertEquals(MimeTypes.VIDEO_H265, rewritten.sampleMimeType)
        assertNull(rewritten.codecs)

        val dv5 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.05.06")
            .build()
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, rewriteDv7IfNeeded(dv5).sampleMimeType)

        val dv8 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.08.06")
            .build()
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, rewriteDv7IfNeeded(dv8).sampleMimeType)

        val dv10 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dav1.10.08")
            .build()
        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, rewriteDv7IfNeeded(dv10).sampleMimeType)
    }

    @Test
    fun detectsAppleApacAudioAndAudioCodecs() {
        val apac = Format.Builder().setSampleMimeType("audio/apac").setCodecs("apac").build()
        assertTrue(PlayerMediaInfo.isApacFormat(apac))
        assertEquals("APAC", PlayerMediaInfo.audioCodecLabel(apac))

        val flac = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_FLAC).setChannelCount(8).build()
        assertFalse(PlayerMediaInfo.isApacFormat(flac))
        assertEquals("FLAC", PlayerMediaInfo.audioCodecLabel(flac))
        assertEquals("7.1", PlayerMediaInfo.channelLayoutLabel(flac.channelCount))

        val alac = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_ALAC).build()
        assertEquals("ALAC", PlayerMediaInfo.audioCodecLabel(alac))
    }

    @Test
    fun selectsForcedSubtitleMatchingAudioLanguage() {
        val subs = listOf(
            SubtitleTrackOption(0, 0, "Russian", "ASS", "ru", false, isForced = false, isExternal = false, isClosedCaption = false, isDefault = false, isSupported = true),
            SubtitleTrackOption(1, 0, "English Forced", "PGS", "en", false, isForced = true, isExternal = false, isClosedCaption = false, isDefault = false, isSupported = true),
            SubtitleTrackOption(2, 0, "Russian Forced", "PGS", "ru", false, isForced = true, isExternal = false, isClosedCaption = false, isDefault = false, isSupported = true),
        )
        assertEquals("Russian Forced", PlayerMediaInfo.findForcedSubtitle(subs, "ru")?.title)
        assertEquals("English Forced", PlayerMediaInfo.findForcedSubtitle(subs, "en-US")?.title)
        assertEquals("English Forced", PlayerMediaInfo.findForcedSubtitle(subs, "fr")?.title)
    }

    @Test
    fun discoversSiblingSubtitlesAndDiscFolders() {
        val video = TorrentFile(1, "Movie/Film.2024.mkv", 10_000_000L)
        val srt = TorrentFile(2, "Movie/Film.2024.ru.srt", 50_000L)
        val ass = TorrentFile(3, "Movie/Subs/Film.2024.en.ass", 80_000L)
        val smi = TorrentFile(4, "Movie/Film.2024.smi", 40_000L)
        val other = TorrentFile(5, "Other/Else.srt", 10_000L)

        val found = siblingSubtitles(listOf(video, srt, ass, smi, other), video)
        assertEquals(listOf(ass, srt, smi), found)
        assertEquals(MIME_TYPE_SAMI, subtitleMimeType("Track.smi"))
        assertEquals(MimeTypes.TEXT_SSA, subtitleMimeType("Anime.ass"))
        assertEquals(MimeTypes.APPLICATION_PGS, subtitleMimeType("Bluray.sup"))

        val bdmvFiles = listOf(
            TorrentFile(1, "Disc/BDMV/index.bdmv", 120L),
            TorrentFile(2, "Disc/BDMV/PLAYLIST/00800.mpls", 1024L),
            TorrentFile(3, "Disc/BDMV/STREAM/00001.m2ts", 45_000_000_000L),
        )
        val bdmv = detectDiscFolder(bdmvFiles)
        assertNotNull(bdmv)
        assertEquals(DiscFolderKind.BDMV, bdmv!!.kind)
        assertEquals("Disc", bdmv.rootPrefix)
        assertEquals(listOf(bdmvFiles[2]), playableFiles(bdmvFiles, null))

        val iso = TorrentFile(10, "Movie.iso", 25_000_000_000L)
        assertTrue(iso.isMedia())
        assertTrue(iso.isIsoDisc())
    }

    @Test
    fun computesVideoBoundsForBlackBarRemovalAndAspectModes() {
        // 2.39:1 cinemascope stream on 1920x1080 TV
        val fitScope = computeVideoBounds(1920, 1080, 2.39f, VideoScaleMode.FIT)
        assertEquals(1920, fitScope.width)
        assertTrue(fitScope.height < 850)

        val fillScope = computeVideoBounds(1920, 1080, 2.39f, VideoScaleMode.FILL)
        assertEquals(1080, fillScope.height)
        assertTrue(fillScope.width > 2500)

        // 16:9 Blu-ray rip with hardcoded top/bottom black bars on 1920x1080 TV
        val zoom219 = computeVideoBounds(1920, 1080, 16f / 9f, VideoScaleMode.ZOOM_21_9)
        assertTrue(zoom219.width > 2500)
        assertTrue(zoom219.height > 1400)

        val zoom115 = computeVideoBounds(1920, 1080, 16f / 9f, VideoScaleMode.ZOOM_115)
        assertTrue(zoom115.width in 2200..2220)
        assertTrue(zoom115.height in 1235..1250)

        val stretch = computeVideoBounds(1920, 1080, 2.39f, VideoScaleMode.STRETCH)
        assertEquals(VideoBounds(1920, 1080), stretch)

        val ratio43 = computeVideoBounds(1920, 1080, 16f / 9f, VideoScaleMode.RATIO_4_3)
        assertEquals(VideoBounds(1440, 1080), ratio43)
    }
}
