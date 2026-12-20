package org.crabplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PlaybackArtworkTest {
    private val images = "https://image.tmdb.org/t/p"
    private val poster = "https://example.org/poster.jpg"

    @Test
    fun usesProvidedArtworkWithoutLookingUpTheCard() = runBlocking {
        val data = """
            {
                "prisma": true,
                "movie": {
                    "id": 12,
                    "backdrop_path": "/scene.jpg",
                    "poster_path": "/poster.jpg",
                    "logo_path": "/title.png"
                }
            }
        """
        val card = playbackArtwork(data, "ru", poster = poster)
        assertEquals("$images/w1280/scene.jpg", card.backdrop)
        assertEquals("$images/w500/title.png", card.loadLogo { _, _ -> error("Unexpected lookup") })

        val url = "https://example.org/logo.svg"
        val explicit = playbackArtwork(data, "ru", logo = url)
        assertEquals(url, explicit.loadLogo { _, _ -> error("Unexpected lookup") })
    }

    @Test
    fun prismaSeriesUsesTheLocalizedLogoAndOnlySendsCatalogFields() = runBlocking {
        val data = """{"prisma":true,"movie":{"id":42,"name":"Series","source":"luno","img":"$poster"}}"""
        val card = playbackArtwork(data, "ru")
        val logo = card.loadLogo { url, _ ->
            assertEquals(
                "https://luno.ws/api/luno/3/tv/42/images?include_image_language=ru,en,null&language=ru",
                url,
            )
            """
                {"logos":[
                    {"file_path":"/english.png","iso_639_1":"en"},
                    {"file_path":"//bad.example.org/image.png","iso_639_1":"ru"},
                    {"file_path":"/localized.svg","iso_639_1":"ru"}
                ]}
            """
        }
        assertEquals(poster, card.backdrop)
        assertEquals("$images/original/localized.svg", logo)
    }

    @Test
    fun explicitTmdbIdAndMediaTypeOverrideSourceSpecificFields() = runBlocking {
        val data = """
            {"prisma":true,"movie":{"source":"other","id":90,"tmdb_id":"12","media_type":"movie"}}
        """
        val card = playbackArtwork(data, "en", category = "tv")
        val logo = card.loadLogo { url, _ ->
            assertEquals(
                "https://luno.ws/api/luno/3/movie/12/images?include_image_language=en,null&language=en",
                url,
            )
            """{"logos":[{"file_path":"/original.png","iso_639_1":null}]}"""
        }
        assertEquals("$images/w500/original.png", logo)
    }

    @Test
    fun embeddedLogosPreferEnglishWhenNoLocalVersionExists() = runBlocking {
        val data = """
            {"movie":{"images":{"logos":[
                null,
                {"file_path":"/neutral.png"},
                {"file_path":"/english.png","iso_639_1":"en"}
            ]}}}
        """
        assertEquals("$images/w500/english.png", playbackArtwork(data, "ru").loadLogo())
    }

    @Test
    fun ignoresMalformedMetadataLocalPathsAndUnrelatedIds() = runBlocking {
        val inputs = listOf(
            "invalid",
            """{"movie":{"logo":"file:///local.png","id":12}}""",
            """{"prisma":true,"movie":{"id":"1?token=other","logo_path":"/../logo.png"}}""",
            """{"prisma":true,"movie":{"id":12,"source":"other","logo":"content://local/1"}}""",
            """{"movie":{"id":12,"images":[],"logo":{},"background_image":false}}""",
        )
        for (input in inputs) {
            val card = playbackArtwork(input, "ru", poster = poster)
            assertEquals(poster, card.backdrop)
            assertNull(card.loadLogo { _, _ -> error("Unexpected lookup") })
        }
    }

    @Test
    fun missingLogosAndNetworkFailuresAreOptionalButCancellationPropagates() {
        val card = playbackArtwork("""{"prisma":true,"movie":{"id":12}}""", "ru")
        runBlocking {
            assertNull(card.loadLogo { _, _ -> throw IOException("offline") })
            assertNull(card.loadLogo { _, _ -> "invalid" })
            assertNull(card.loadLogo { _, _ -> """{"logos":[]}""" })
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { card.loadLogo { _, _ -> throw CancellationException() } }
        }
    }
}
