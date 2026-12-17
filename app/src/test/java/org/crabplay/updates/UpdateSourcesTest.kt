package org.crabplay.updates

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UpdateSourcesTest {
    private val digest = "f1".repeat(32)
    private val apk = "CrabPlay-1.1.4-universal.apk"
    private val directory = "https://github.com/Sheinices/CrabServer/releases/download/v0.2.10"
    private val source = "https://example.org/updates.json"
    private val stable = """
        {
          "draft": false,
          "prerelease": false,
          "tag_name": "v0.2.10",
          "assets": [
            {"name": "updates.json", "state": "uploaded"},
            {"name": "$apk", "state": "uploaded", "digest": "sha256:$digest"}
          ]
        }
    """.trimIndent()
    private val manifest = """
        {
          "packageId": "org.crabplay",
          "versionCode": 6,
          "versionName": "1.1.4",
          "serverVersion": "0.2.10",
          "apks": {"universal": {"url":"$apk","sha256":"$digest"}}
        }
    """.trimIndent()
    private val client = manifest.replace("\"serverVersion\": \"0.2.10\",", "")
    private val custom = client.replace(apk, "https://example.org/$apk")
    private val serverApk = "CrabServer-0.2.10-arm64-v8a.apk"
    private val probeApk = "ffprobe-9.1-arm64-v8a.apk"
    private val server = """
        {
          "server": {
            "packageId": "org.crabplay.serverkit",
            "versionCode": 2,
            "versionName": "0.2.10",
            "api": 1,
            "apks": {"arm64-v8a": {"url":"$serverApk","sha256":"$digest"}}
          }
        }
    """.trimIndent()
    private val probe = """
        {
          "ffprobe": {
            "packageId": "org.crabplay.ffprobe",
            "versionCode": 1,
            "versionName": "9.1",
            "api": 1,
            "apks": {"arm64-v8a": {"url":"$probeApk","sha256":"$digest"}}
          }
        }
    """.trimIndent()
    private val abis = listOf("arm64-v8a")

    private fun check(
        index: String = "[$stable]",
        json: String = client,
        mirror: String? = null,
        otherTags: Map<String, String> = emptyMap(),
    ) = runBlocking {
        val address = if (mirror == null) "" else source
        findUpdates(address, "org.crabplay", abis) { url, limit ->
            when (url) {
                GITHUB_RELEASES -> index
                source -> requireNotNull(mirror)
                else -> {
                    assertEquals(65536L, limit)
                    if (url == "$directory/updates.json") {
                        json
                    } else {
                        otherTags[url] ?: error("Unexpected URL: $url")
                    }
                }
            }
        }
    }

    @Test
    fun skipsDraftsPreviewsAndDesktopReleasesAndKeepsTheExactTagInCache() {
        val other = stable.replace("v0.2.10", "newer-tag")
        val draft = other.replace("\"draft\": false", "\"draft\": true")
        val preview = other.replace("\"prerelease\": false", "\"prerelease\": true")
        val desktop = other.replace(apk, "CrabServer-linux-amd64.tar.gz")
        val result = check("[$draft, $preview, $desktop, $stable]")
        val release = requireNotNull(result.release)
        assertEquals("$directory/$apk", release.apk.toString())
        assertNull(release.serverVersion)
        assertEquals(result, cachedCatalog(result.manifest, abis))
    }

    @Test
    fun neitherNewClientNorItsMigrationMarkerOffersAServerInstall() {
        val current = check()
        val migration = check(json = manifest)
        for (result in listOf(current, migration)) {
            assertEquals(setOf(ModuleKind.CLIENT), result.releases.keys)
            assertEquals(6L, result.release?.versionCode)
            assertNull(result.releases[ModuleKind.SERVER])
            assertEquals(result, cachedCatalog(result.manifest, abis))
        }
        assertEquals(ServerVersion(0, 2, 10), migration.release?.serverVersion)
    }

    @Test
    fun separateTagsForEachPackageSurviveTheCacheRoundTrip() {
        val serverTag = stable.replace(apk, serverApk).replace("v0.2.10", "server-2")
        val probeTag = stable.replace(apk, probeApk).replace("v0.2.10", "probe-1")
        val serverDirectory = directory.replace("v0.2.10", "server-2")
        val probeDirectory = directory.replace("v0.2.10", "probe-1")
        val result = check(
            index = "[$serverTag, $stable, $probeTag]",
            otherTags = mapOf(
                "$serverDirectory/updates.json" to server,
                "$probeDirectory/updates.json" to probe,
            ),
        )
        assertFalse(result.partial)
        assertEquals("$directory/$apk", result.release?.apk.toString())
        val engine = result.releases.getValue(ModuleKind.SERVER)
        val ffprobe = result.releases.getValue(ModuleKind.PROBE)
        assertEquals("$serverDirectory/$serverApk", engine.apk.toString())
        assertEquals("$probeDirectory/$probeApk", ffprobe.apk.toString())
        assertEquals(2L, engine.versionCode)
        assertEquals(1L, ffprobe.versionCode)
        assertEquals(result, cachedCatalog(result.manifest, abis))
    }

    @Test
    fun standaloneServerManifestWorksWithoutAClientOrProbe() {
        val result = check(index = "[" + stable.replace(apk, serverApk) + "]", json = server)
        assertNull(result.release)
        assertEquals(setOf(ModuleKind.SERVER), result.releases.keys)
        assertEquals(result, cachedCatalog(result.manifest, abis))
        assertTrue(cachedCatalog(result.manifest, listOf("armeabi-v7a")).releases.isEmpty())
        assertTrue(cachedCatalog("invalid", abis).releases.isEmpty())
        assertTrue(cachedCatalog(null, abis).releases.isEmpty())
    }

    @Test
    fun incompatibleModuleDoesNotBlockTheClient() {
        val mixed = client.dropLast(1) + "," + server.drop(1)
        val result = check(json = mixed)
        assertTrue(result.partial)
        assertEquals(setOf(ModuleKind.CLIENT), result.releases.keys)
        assertEquals(result.releases, cachedCatalog(result.manifest, abis).releases)
    }

    @Test
    fun emptyUnpublishedAndIncompleteReleasesDoNotOfferAnInstall() {
        assertNull(check("[]").release)
        assertNull(check("[" + stable.replace("uploaded", "starter") + "]").release)
        assertNull(check("[" + stable.replace("updates.json", "other.json") + "]").release)
        assertNull(check("[" + stable.replace(apk, "CrabServerKit.aar") + "]").release)
    }

    @Test
    fun distinguishesPrivateRepositoryFromRateLimitAndCancellation() {
        for (status in listOf(404, 403, 429)) {
            val failure = assertThrows(UpdateHttpError::class.java) {
                runBlocking {
                    findUpdates("", "org.crabplay", emptyList()) { _, _ ->
                        throw UpdateHttpError(status)
                    }
                }
            }
            assertEquals(status, failure.status)
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                findUpdates("", "org.crabplay", emptyList()) { _, _ ->
                    throw CancellationException()
                }
            }
        }
    }

    @Test
    fun rejectsMissingForeignOrCorruptApksAndBadServerVersions() {
        val invalid = listOf(
            manifest.replace(apk, "unpublished.apk"),
            manifest.replace(apk, "../$apk"),
            manifest.replace(apk, "https://example.org/$apk"),
            manifest.replace(digest, "ff".repeat(32)),
            manifest.replace("0.2.10", "0.2.010"),
            manifest.replace("0.2.10", "0.2.2147483648"),
            manifest.replace("0.2.10", "v0.2.10-beta"),
            manifest.replace("universal", "unsupported"),
            "{}",
        )
        invalid.forEach { json ->
            assertThrows(InvalidUpdate::class.java) { check(json = json) }
        }
        assertThrows(InvalidUpdate::class.java) { check(index = "not valid json") }
    }

    @Test
    fun keepsTheWorkingSourceIfTheOtherSourceIsUnavailable() {
        val result = check(mirror = "{}")
        assertTrue(result.partial)
        assertEquals("$directory/$apk", result.release?.apk.toString())
        val fallback = runBlocking {
            findUpdates(source, "org.crabplay", emptyList()) { url, _ ->
                if (url == GITHUB_RELEASES) throw UpdateHttpError(404)
                custom
            }
        }
        assertTrue(fallback.partial)
        assertEquals("https://example.org/$apk", fallback.release?.apk.toString())
        assertNull(fallback.release?.serverVersion)
    }

    @Test
    fun selectsHigherVersionCodeAndPrefersGitHubOnTie() {
        assertEquals("$directory/$apk", check(mirror = custom).release?.apk.toString())
        val newer = custom.replace("Code\": 6", "Code\": 7")
        assertEquals("https://example.org/$apk", check(mirror = newer).release?.apk.toString())
    }

    @Test
    fun selectsVersionCodesIndependentlyForClientAndServer() {
        val github = stable.replace("\"assets\": [", """
            "assets": [
              {"name": "$serverApk", "state": "uploaded", "digest": "sha256:$digest"},
        """.trimIndent())
        val combined = client.dropLast(1) + "," + server.drop(1)
        val newerClient = custom.replace("Code\": 6", "Code\": 7")
        val olderServer = server.replace("Code\": 2", "Code\": 1")
            .replace(serverApk, "https://example.org/$serverApk")
        val mirror = newerClient.dropLast(1) + "," + olderServer.drop(1)
        val result = check(index = "[$github]", json = combined, mirror = mirror)
        assertFalse(result.partial)
        assertEquals(7L, result.release?.versionCode)
        assertEquals("https://example.org/$apk", result.release?.apk.toString())
        val selected = result.releases.getValue(ModuleKind.SERVER)
        assertEquals(2L, selected.versionCode)
        assertEquals("$directory/$serverApk", selected.apk.toString())
    }

    @Test
    fun missingArmUploadFallsBackToPublishedUniversalApk() {
        val missing = "\"arm64-v8a\": {\"url\":\"arm.apk\",\"sha256\":\"$digest\"},"
        val json = manifest.replace("\"universal\":", "$missing \"universal\":")
        assertEquals("universal", check(json = json).release?.abi)
    }

    @Test
    fun startupCacheHandlesDeviceClockChanges() {
        assertFalse(isRecentCheck(0, 1000))
        assertFalse(isRecentCheck(5000, 1000))
        assertTrue(isRecentCheck(1000, 2000))
        assertFalse(isRecentCheck(1000, 601000))
    }

    @Test
    fun signedApkMustContainTheAdvertisedServerMarker() {
        val file = File.createTempFile("crabplay", ".apk")
        try {
            ZipOutputStream(file.outputStream()).use { archive ->
                archive.putNextEntry(ZipEntry("assets/crabserver-version.txt"))
                archive.write("0.2.10\n".toByteArray())
                archive.closeEntry()
            }
            assertTrue(file.containsServerVersion(ServerVersion(0, 2, 10)))
            assertFalse(file.containsServerVersion(ServerVersion(0, 2, 9)))
        } finally {
            file.delete()
        }
    }
}
