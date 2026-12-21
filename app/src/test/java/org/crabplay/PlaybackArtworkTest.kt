package org.crabplay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaybackArtworkTest {
    private val proxy = "https://images.example.org:8443/tmdb/img/t/p"
    private val poster = "$proxy/w300/poster.jpg"

    private data class Loaded(val backdrop: String?, val logo: String?)

    private suspend fun PlaybackArtwork.resolve(available: (String) -> Boolean = { true }): Loaded {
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
        )
        return Loaded(backdrop, logo)
    }

    @Test
    fun prismaPrefersResolvedLinksOverPathsAndThePosterMirror() = runBlocking {
        val background = "https://current.example.org/t/p/w1280/scene.jpg"
        val logo = "https://current.example.org/t/p/original/title.svg"
        val data = """
            {
                "prisma": true,
                "movie": {
                    "img": "$poster",
                    "background_image": "$background",
                    "backdrop_path": "/scene.jpg",
                    "logo": "$logo",
                    "logo_path": "/title.svg"
                }
            }
        """
        assertEquals(Loaded(background, logo), playbackArtwork(data, "ru").resolve())

        val override = "https://example.org/logo.svg"
        assertEquals(override, playbackArtwork(data, "ru", logo = override).resolve().logo)
    }

    @Test
    fun lampaKeepsProxyPrefixAndPortWithoutCopyingPosterParameters() = runBlocking {
        val data = """
            {
                "lampa": true,
                "movie": {
                    "img": "$poster?email=account%40example.org#poster",
                    "backdrop_path": "/scene.jpg",
                    "logo_path": "/title.svg"
                }
            }
        """
        val result = playbackArtwork(data, "ru").resolve()
        assertEquals("$proxy/w1280/scene.jpg", result.backdrop)
        assertEquals("$proxy/original/title.svg", result.logo)
    }

    @Test
    fun lampaPosterCanHaveTwoSlashesAfterTheSize() = runBlocking {
        val data = """
            {
                "lampa": true,
                "movie": {
                    "img": "https://images.example.org/t/p/w500//poster.jpg",
                    "backdrop_path": "/scene.jpg"
                }
            }
        """
        val result = playbackArtwork(data, "ru").resolve()
        assertEquals(Loaded("https://images.example.org/t/p/w1280/scene.jpg", null), result)
    }

    @Test
    fun intentPosterSuppliesTheBaseWhenMovieImageIsMissingOrNonstandard() = runBlocking {
        val data = """
            {
                "prisma": true,
                "movie": {
                    "img": "https://example.org/thumbnail.jpg",
                    "backdrop_path": "/scene.jpg",
                    "logo_path": "/title.png"
                }
            }
        """
        val base = "http://local.example.org:9000/t/p"
        val result = playbackArtwork(data, "ru", poster = "$base/original/photo.webp").resolve()
        assertEquals("$base/w1280/scene.jpg", result.backdrop)
        assertEquals("$base/w500/title.png", result.logo)
    }

    @Test
    fun idsAndRelativePathsAreInsufficientWithoutAnImageBase() = runBlocking {
        val data = """
            {
                "prisma": true,
                "movie": {
                    "id": 12,
                    "backdrop_path": "/scene.jpg",
                    "logo_path": "/title.png",
                    "poster_path": "/cover.jpg"
                }
            }
        """
        assertEquals(Loaded(null, null), playbackArtwork(data, "ru").resolve())
        val plain = "https://example.org/cover.jpg"
        assertEquals(Loaded(plain, null), playbackArtwork(data, "ru", poster = plain).resolve())
        val idOnly = """{"prisma":true,"movie":{"id":12}}"""
        assertEquals(Loaded(poster, null), playbackArtwork(idOnly, "ru", poster = poster).resolve())
    }

    @Test
    fun brokenLinksFallThroughToLocalizedImagesAndTextFreeBackgrounds() = runBlocking {
        val data = """
            {
                "movie": {
                    "img": "$poster",
                    "background_image": "https://example.org/missing.jpg",
                    "logo": "https://example.org/missing.png",
                    "images": {
                        "backdrops": [
                            {"file_path":"/title.jpg","iso_639_1":"ru"},
                            {"file_path":"/scene.jpg","iso_639_1":null}
                        ],
                        "logos": [
                            null,
                            {"file_path":"/neutral.png"},
                            {"file_path":"/english.png","iso_639_1":"en"},
                            {"file_path":"/localized.svg","iso_639_1":"ru"}
                        ]
                    }
                }
            }
        """
        val result = playbackArtwork(data, "ru").resolve { "missing" !in it }
        assertEquals("$proxy/w1280/scene.jpg", result.backdrop)
        assertEquals("$proxy/original/localized.svg", result.logo)
        val fallback = playbackArtwork(data, "de").resolve { "missing" !in it }
        assertEquals("$proxy/w500/english.png", fallback.logo)
    }

    @Test
    fun repeatedBrokenUrlsAreSkippedAndPosterRemainsTheLastResort() = runBlocking {
        val data = """
            {
                "movie": {
                    "img": "$poster",
                    "background_image": "$proxy/w1280/scene.jpg",
                    "backdrop_path": "/scene.jpg",
                    "logo": "$proxy/w500/title.png",
                    "images": {"logos":[{"file_path":"/title.png"}]}
                }
            }
        """
        val attempts = mutableListOf<String>()
        val result = playbackArtwork(data, "en", poster = poster).resolve {
            attempts.add(it)
            it == poster
        }
        assertEquals(Loaded(poster, null), result)
        assertEquals(3, attempts.size)
        assertEquals(attempts.distinct(), attempts)
    }

    @Test
    fun directAndSignedLinksStayIntactWithoutAProxy() = runBlocking {
        val signed = "https://cdn.example.org/picture.jpg?token=private"
        val custom = "https://example.org/logo.png"
        val data = """{"logo":"$custom","movie":{"background_image":"$signed"}}"""
        assertEquals(Loaded(signed, custom), playbackArtwork(data, "en").resolve())
        assertEquals(Loaded(signed, null), playbackArtwork("invalid", "ru", poster = signed).resolve())
    }

    @Test
    fun signedPosterTakesPriorityOverARelativeThumbnail() = runBlocking {
        val data = """{"movie":{"img":"/thumbnail.jpg","logo_path":"/title.png"}}"""
        val signed = "$poster?token=private"
        val result = playbackArtwork(data, "ru", poster = signed).resolve()
        assertEquals(Loaded(signed, "$proxy/w500/title.png"), result)
    }

    @Test
    fun malformedLinksAndLocalPathsAreIgnored() = runBlocking {
        val inputs = listOf(
            "invalid",
            """{"movie":{"logo":"file:///local.png","img":"content://local/1"}}""",
            """{"movie":{"background_image":"//other.example.org/b.jpg","logo_path":"/../logo.png"}}""",
            """{"movie":{"logo":"https://user:pass@other.example.org/logo.png","images":[]}}""",
            """{"movie":{"logo":{},"background_image":false,"images":{"logos":[{"file_path":"/bad?x"}]}}}""",
        )
        for (input in inputs) {
            assertEquals(Loaded(poster, null), playbackArtwork(input, "ru", poster = poster).resolve())
        }
    }

    @Test
    fun onlyAStandardPosterPathSuppliesAnImageBase() = runBlocking {
        val data = """{"movie":{"logo_path":"/title.png"}}"""
        val invalid = listOf(
            "https://user:pass@example.org/t/p/w300/photo.jpg",
            "https://example.org/cover?path=/t/p/w300/photo.jpg",
            "https://example.org/t/p/large/photo.jpg",
            "https://example.org/t/p/w500/sub/photo.jpg",
            "https://example.org/t/p/w500/file.txt",
            "file:///t/p/w500/photo.jpg",
        )
        for (source in invalid) {
            assertNull(playbackArtwork(data, "en", poster = source).resolve().logo)
        }
    }

    @Test
    fun storedPosterCanPreviewASeparateBackgroundWithoutLoadingTheSamePosterTwice() {
        val card = playbackArtwork("", "ru", poster = poster)
        assertNull(card.previewPoster(poster))
        assertNull(card.previewPoster("https://user:pass@example.org/cover.jpg"))
        val other = "https://example.org/cover.jpg"
        assertEquals(other, card.previewPoster(other))
    }

    @Test
    fun backdropCanAppearWhileTheLogoIsStillLoadingAndCancellationPropagates() {
        val data = """{"movie":{"img":"$poster","backdrop_path":"/scene.jpg","logo_path":"/title.png"}}"""
        val card = playbackArtwork(data, "ru")
        runBlocking {
            val shown = CompletableDeferred<Unit>()
            withTimeout(2_000) {
                card.load(
                    showBackdrop = { shown.complete(Unit) },
                    showLogo = {
                        shown.await()
                        true
                    },
                )
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                card.load(showBackdrop = { true }, showLogo = { throw CancellationException() })
            }
        }
    }
}
