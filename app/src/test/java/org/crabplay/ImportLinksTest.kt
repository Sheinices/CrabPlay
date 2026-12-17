package org.crabplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportLinksTest {
    private val hash = "4021b4eca9fefa6b733ab3a0be3c16c6c8a57428"

    @Test
    fun recognisesMagnetLinksWithTheirName() {
        val link = "magnet:?xt=urn:btih:$hash&dn=Shogun.S01.2160p%20WEB-DL&tr=udp%3A%2F%2Ftracker"
        assertEquals(DetectedLink(link, "Shogun.S01.2160p WEB-DL", hash), detectLink("  $link\n"))
    }

    @Test
    fun recognisesHashesTorrsAndTorrentUrls() {
        assertEquals(hash, detectLink(hash.uppercase())?.hash)
        assertEquals("torrs://abc", detectLink("torrs://abc")?.link)
        val url = detectLink("https://example.org/files/Dune%202021.torrent?key=1")
        assertEquals("Dune 2021", url?.name)
        assertNull(url?.hash)
    }

    @Test
    fun ignoresOrdinaryText() {
        assertNull(detectLink(""))
        assertNull(detectLink("hello world"))
        assertNull(detectLink("https://example.org/page.html"))
        assertNull(detectLink("magnet:?dn=no-hash"))
    }

    @Test
    fun guessesCategoriesFromReleaseNames() {
        assertEquals("tv", guessCategory("Shogun.S01.2160p.DSNP.WEB-DL"))
        assertEquals("tv", guessCategory("Разделение (сезон 2)"))
        assertEquals("music", guessCategory("Pink Floyd - The Dark Side of the Moon [FLAC]"))
        assertEquals("movie", guessCategory("Dune.Part.Two.2024.2160p.WEB-DL"))
        assertEquals("", guessCategory("Some archive"))
        assertEquals("", guessCategory(null))
    }
}
