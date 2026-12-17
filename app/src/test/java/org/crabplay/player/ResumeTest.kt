package org.crabplay.player

import org.crabplay.api.TorrentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResumeTest {
    private val e1 = TorrentFile(1, "Show/Show.S02E01.mkv", 100L)
    private val e2 = TorrentFile(2, "Show/Show.S02E02.mkv", 100L)
    private val e3 = TorrentFile(3, "Show/Show.S02E03.mkv", 100L)
    private val nfo = TorrentFile(4, "Show/info.nfo", 10L)
    private val files = listOf(nfo, e1, e2, e3)

    private fun progress(position: Long, updated: Long, completed: Boolean = false) =
        PlaybackProgress(position, 1_000L, completed, updated)

    @Test
    fun startsWithTheFirstMediaFileWithoutHistory() {
        assertEquals(PlayTarget(e1, 0L), nextTarget(files, emptyMap()))
    }

    @Test
    fun resumesTheMostRecentUnfinishedFile() {
        val local = mapOf(1 to progress(500, 10), 2 to progress(300, 20))
        assertEquals(PlayTarget(e2, 300L), nextTarget(files, local))
    }

    @Test
    fun movesToTheNextFileAfterAFinishedOne() {
        val local = mapOf(1 to progress(1_000, 10, completed = true))
        assertEquals(PlayTarget(e2, 0L), nextTarget(files, local))
    }

    @Test
    fun restartsTheLastFileWhenEverythingIsWatched() {
        val local = mapOf(3 to progress(1_000, 10, completed = true))
        assertEquals(PlayTarget(e3, 0L), nextTarget(files, local))
    }

    @Test
    fun fallsBackToTheServerPosition() {
        assertEquals(PlayTarget(e3, 42_000L), nextTarget(files, emptyMap(), mapOf(3 to 42_000L)))
    }

    @Test
    fun hasNoTargetWithoutMedia() {
        assertNull(nextTarget(listOf(nfo), emptyMap()))
    }

    @Test
    fun finishedFilesStartOver() {
        val local = mapOf(2 to progress(1_000, 10, completed = true))
        assertEquals(0L, resumePosition(e2, local, mapOf(2 to 5_000L)))
        assertEquals(5_000L, resumePosition(e3, local, mapOf(3 to 5_000L)))
    }

    @Test
    fun recognisesEpisodeMarkers() {
        assertEquals("S02E04", episodeLabel("Severance.S02E04.1080p.mkv"))
        assertEquals("S01E10", episodeLabel("show s1e10 web.mp4"))
        assertEquals("S03E07", episodeLabel("Show 3x07.avi"))
        assertNull(episodeLabel("Dune.Part.Two.2024.2160p.mkv"))
        assertNull(episodeLabel("x264-1920x1080.mkv"))
    }
}
