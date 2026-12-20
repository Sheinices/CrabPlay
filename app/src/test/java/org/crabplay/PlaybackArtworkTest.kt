package org.crabplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class PlaybackArtworkTest {
    private val images = "https://luno.ws/t/p"
    private val tmdb = "https://image.tmdb.org/t/p"
    private val poster = "https://example.org/poster.jpg"
    private val idOnly = """{"prisma":true,"movie":{"id":12}}"""
    private val noLookup = ArtworkCatalog { _, _ -> error("Unexpected lookup") }

    private data class Loaded(val backdrop: String?, val logo: String?)

    private suspend fun PlaybackArtwork.resolve(
        catalog: ArtworkCatalog = noLookup,
        available: (String) -> Boolean = { true },
    ): Loaded {
        var backdrop: String? = null
        var logo: String? = null
        load(
            showBackdrop = { url ->
                backdrop = url.takeIf(available)
                backdrop != null
            },
            showLogo = { url ->
                logo = url.takeIf(available)
                logo != null
            },
            catalog = catalog,
        )
        return Loaded(backdrop, logo)
    }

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
        val result = playbackArtwork(data, "ru", poster = poster).resolve()
        assertEquals("$images/w1280/scene.jpg", result.backdrop)
        assertEquals("$images/w500/title.png", result.logo)

        val url = "https://example.org/logo.svg"
        assertEquals(url, playbackArtwork(data, "ru", logo = url).resolve().logo)
    }

    @Test
    fun prismaSeriesUsesOneLookupForTheLocalizedLogoAndTextFreeBackdrop() = runBlocking {
        val data = """{"prisma":true,"movie":{"id":42,"name":"Series","source":"luno","img":"$poster"}}"""
        var requests = 0
        val catalog = ArtworkCatalog { url, _ ->
            requests++
            assertEquals(
                "https://luno.ws/api/luno/3/tv/42/images?include_image_language=ru,en,null&language=ru",
                url,
            )
            """
                {
                    "logos": [
                        {"file_path":"/english.png","iso_639_1":"en"},
                        {"file_path":"//bad.example.org/image.png","iso_639_1":"ru"},
                        {"file_path":"/localized.svg","iso_639_1":"ru"}
                    ],
                    "backdrops": [
                        {"file_path":"/title.jpg","iso_639_1":"ru"},
                        {"file_path":"/scene.jpg","iso_639_1":null}
                    ]
                }
            """
        }
        val card = playbackArtwork(data, "ru")
        assertEquals(poster, card.previewPoster)
        val result = card.resolve(catalog)
        assertEquals("$images/w1280/scene.jpg", result.backdrop)
        assertEquals("$images/original/localized.svg", result.logo)
        assertEquals(1, requests)
    }

    @Test
    fun explicitTmdbIdAndMediaTypeOverrideSourceSpecificFields() = runBlocking {
        val data = """
            {"prisma":true,"movie":{"source":"other","id":90,"tmdb_id":"12","media_type":"movie"}}
        """
        val catalog = ArtworkCatalog { url, _ ->
            assertEquals(
                "https://luno.ws/api/luno/3/movie/12/images?include_image_language=en,null&language=en",
                url,
            )
            """{"logos":[{"file_path":"/original.png","iso_639_1":null}]}"""
        }
        val result = playbackArtwork(data, "en", category = "tv", poster = poster).resolve(catalog)
        assertEquals(poster, result.backdrop)
        assertEquals("$images/w500/original.png", result.logo)
    }

    @Test
    fun brokenLinksFallThroughToEmbeddedArtworkBeforeTheCatalog() = runBlocking {
        val data = """
            {
                "prisma": true,
                "movie": {
                    "id": 12,
                    "background_image": "https://example.org/missing.jpg",
                    "logo": "https://example.org/missing.png",
                    "images": {
                        "backdrops": [{"file_path":"/scene.jpg"}],
                        "logos": [
                            null,
                            {"file_path":"/neutral.png"},
                            {"file_path":"/english.png","iso_639_1":"en"}
                        ]
                    }
                }
            }
        """
        val result = playbackArtwork(data, "ru").resolve { "missing" !in it }
        assertEquals("$images/w1280/scene.jpg", result.backdrop)
        assertEquals("$images/w500/english.png", result.logo)
    }

    @Test
    fun failedImageAndItsMirrorAreSkippedWhenTheyReappearInTheCatalog() = runBlocking {
        val data = """{"prisma":true,"movie":{"id":12,"logo_path":"/missing.png"}}"""
        val catalog = ArtworkCatalog { _, _ ->
            """
                {
                    "logos": [{"file_path":"/missing.png"},{"file_path":"/other.png"}],
                    "posters": [{"file_path":"/poster.jpg"}]
                }
            """
        }
        val attempts = mutableListOf<String>()
        val result = playbackArtwork(data, "en").resolve(catalog) {
            attempts.add(it)
            "missing" !in it && !it.startsWith(images)
        }
        assertEquals("$tmdb/w500/other.png", result.logo)
        assertEquals("$tmdb/w780/poster.jpg", result.backdrop)
        assertEquals(2, attempts.count { "missing" in it })
        assertEquals(attempts.distinct(), attempts)
    }

    @Test
    fun customAndSignedLinksAreNeverSentToImageMirrors() = runBlocking {
        val custom = "https://example.org/t/p/w500/secret.png"
        val signed = "$images/w1280/picture.jpg?token=private"
        val data = """{"prisma":true,"movie":{"id":12,"logo":"$custom","background_image":"$signed"}}"""
        val attempts = mutableListOf<String>()
        val catalog = ArtworkCatalog { _, _ -> """{"logos":[]}""" }
        playbackArtwork(data, "ru").resolve(catalog) {
            attempts.add(it)
            false
        }
        assertEquals(setOf(custom, signed), attempts.toSet())
    }

    @Test
    fun catalogUsesTheBackupAndCachesSuccessByLanguage() = runBlocking {
        val requests = mutableListOf<String>()
        val catalog = ArtworkCatalog { url, _ ->
            requests.add(url)
            if (url.startsWith("https://luno.ws/")) throw IOException("offline")
            """{"backdrops":[{"file_path":"/fallback.jpg"}]}"""
        }
        for (language in listOf("ru", "ru", "en")) {
            val result = playbackArtwork(idOnly, language).resolve(catalog)
            assertEquals("https://imgru.stull.xyz/t/p/w1280/fallback.jpg", result.backdrop)
        }
        assertEquals(4, requests.size)
        assertEquals(2, requests.count { it.startsWith("https://api.stull.xyz/api/luno/3/movie/12/") })
    }

    @Test
    fun retriesEmptyResultsOnTheNextLaunch() = runBlocking {
        var online = false
        val catalog = ArtworkCatalog { _, _ ->
            if (online) """{"logos":[{"file_path":"/title.png"}]}""" else "{}"
        }
        val card = playbackArtwork(idOnly, "ru")
        assertNull(card.resolve(catalog).logo)
        online = true
        assertEquals("$images/w500/title.png", card.resolve(catalog).logo)
    }

    @Test
    fun prismaImagePathsCanUseAMirrorWithoutAnId() = runBlocking {
        val data = """{"prisma":true,"movie":{"backdrop_path":"/scene.jpg","logo_path":"/title.png"}}"""
        val result = playbackArtwork(data, "ru").resolve { it.startsWith(tmdb) }
        assertEquals("$tmdb/w1280/scene.jpg", result.backdrop)
        assertEquals("$tmdb/w500/title.png", result.logo)
    }

    @Test
    fun nonPrismaCardsKeepTheOriginalImageHostAndDoNotRequestMetadata() = runBlocking {
        val data = """{"movie":{"id":12,"backdrop_path":"/scene.jpg","logo_path":"/title.png"}}"""
        val result = playbackArtwork(data, "ru").resolve()
        assertEquals("$tmdb/w1280/scene.jpg", result.backdrop)
        assertEquals("$tmdb/w500/title.png", result.logo)
    }

    @Test
    fun suppliedBackdropCanAppearWhileTheLogoIsStillLoading() = runBlocking {
        val data = """{"prisma":true,"movie":{"id":12,"backdrop_path":"/scene.jpg"}}"""
        val shown = CompletableDeferred<Unit>()
        val catalog = ArtworkCatalog { _, _ ->
            shown.await()
            """{"logos":[{"file_path":"/title.png"}]}"""
        }
        withTimeout(2_000) {
            playbackArtwork(data, "ru").load(
                showBackdrop = { shown.complete(Unit) },
                showLogo = { true },
                catalog = catalog,
            )
        }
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
            val result = playbackArtwork(input, "ru", poster = poster).resolve()
            assertEquals(poster, result.backdrop)
            assertNull(result.logo)
        }
    }

    @Test
    fun missingImagesAndNetworkFailuresAreOptionalButCancellationPropagates() {
        val card = playbackArtwork(idOnly, "ru")
        runBlocking {
            val offline = ArtworkCatalog { _, _ -> throw IOException("offline") }
            val invalid = ArtworkCatalog { _, _ -> "invalid" }
            val empty = ArtworkCatalog { _, _ -> """{"logos":[]}""" }
            for (catalog in listOf(offline, invalid, empty)) {
                assertEquals(Loaded(null, null), card.resolve(catalog))
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                card.resolve(ArtworkCatalog { _, _ -> throw CancellationException() })
            }
        }
    }
}
