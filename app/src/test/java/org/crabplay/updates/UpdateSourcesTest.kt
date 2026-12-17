package org.crabplay.updates

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    private val directory = "https://github.com/Sheinices/CrabPlay/releases/download/v1.1.4"
    private val serverDownloads = "https://github.com/Sheinices/CrabServer/releases/download"
    private val serverDirectory = "$serverDownloads/server-2"
    private val source = "https://example.org/updates.json"
    private val stable = """
        {
          "draft": false,
          "prerelease": false,
          "tag_name": "v1.1.4",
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
    private val serverTag = stable.replace(apk, serverApk).replace("v1.1.4", "server-2")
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

    private fun combine(app: String, vararg modules: String): String {
        val root = JsonParser.parseString(app).asJsonObject
        for (module in modules) {
            for ((key, value) in JsonParser.parseString(module).asJsonObject.entrySet()) {
                root.add(key, value)
            }
        }
        return root.toString()
    }

    private fun withAssets(tag: String, vararg names: String): String {
        val release = JsonParser.parseString(tag).asJsonObject
        val assets = release.getAsJsonArray("assets")
        for (name in names) {
            val asset = """{"name":"$name","state":"uploaded","digest":"sha256:$digest"}"""
            assets.add(JsonParser.parseString(asset))
        }
        return release.toString()
    }

    private fun check(
        index: String = "[$stable]",
        json: String = client,
        serverIndex: String = "[]",
        serverJson: String = server,
        mirror: String? = null,
        otherTags: Map<String, String> = emptyMap(),
        failures: Map<String, Int> = emptyMap(),
    ) = runBlocking {
        val address = if (mirror == null) "" else source
        val manifests = otherTags + mapOf(
            "$directory/updates.json" to json,
            "$serverDirectory/updates.json" to serverJson,
        )
        findUpdates(address, "org.crabplay", abis) { url, limit ->
            failures[url]?.let { throw UpdateHttpError(it) }
            when (url) {
                CLIENT_RELEASES -> index
                SERVER_RELEASES -> serverIndex
                source -> requireNotNull(mirror)
                else -> {
                    assertEquals(65536L, limit)
                    manifests[url] ?: throw AssertionError("Unexpected URL: $url")
                }
            }
        }
    }

    @Test
    fun queriesBothOfficialRepositoriesInParallelEvenWhenNoReleasesExist() = runBlocking {
        val repos = "https://api.github.com/repos/Sheinices"
        assertEquals("$repos/CrabPlay/releases", CLIENT_RELEASES.substringBefore('?'))
        assertEquals("$repos/CrabServer/releases", SERVER_RELEASES.substringBefore('?'))
        val clientStarted = CompletableDeferred<Unit>()
        val serverStarted = CompletableDeferred<Unit>()
        val result = withTimeout(5_000) {
            findUpdates("", "org.crabplay", abis) { url, _ ->
                when (url) {
                    CLIENT_RELEASES -> {
                        clientStarted.complete(Unit)
                        serverStarted.await()
                    }
                    SERVER_RELEASES -> {
                        serverStarted.complete(Unit)
                        clientStarted.await()
                    }
                    else -> throw AssertionError("Unexpected URL: $url")
                }
                "[]"
            }
        }
        assertTrue(clientStarted.isCompleted)
        assertTrue(serverStarted.isCompleted)
        assertEquals(UpdateCheck(), result)
    }

    @Test
    fun skipsDraftsPreviewsAndDesktopReleasesAndKeepsTheExactTagInCache() {
        val other = stable.replace("v1.1.4", "newer-tag")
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
        val olderServerTag = serverTag.replace("server-2", "server-1")
        val probeTag = serverTag.replace(serverApk, probeApk).replace("server-2", "probe-1")
        val olderDirectory = "$serverDownloads/server-1"
        val probeDirectory = "$serverDownloads/probe-1"
        val result = check(
            serverIndex = "[$serverTag, $olderServerTag, $probeTag]",
            otherTags = mapOf(
                "$olderDirectory/updates.json" to server.replace("Code\": 2", "Code\": 1"),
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
        val result = check(index = "[]", serverIndex = "[$serverTag]")
        assertNull(result.release)
        assertEquals(setOf(ModuleKind.SERVER), result.releases.keys)
        assertEquals(result, cachedCatalog(result.manifest, abis))
        assertTrue(cachedCatalog(result.manifest, listOf("armeabi-v7a")).releases.isEmpty())
        assertTrue(cachedCatalog("invalid", abis).releases.isEmpty())
        assertTrue(cachedCatalog(null, abis).releases.isEmpty())
    }

    @Test
    fun missingModuleAssetDoesNotBlockTheClient() {
        val result = check(serverIndex = "[$serverTag]", serverJson = probe)
        assertTrue(result.partial)
        assertEquals(setOf(ModuleKind.CLIENT), result.releases.keys)
        assertEquals(result.releases, cachedCatalog(result.manifest, abis).releases)
    }

    @Test
    fun rejectsCatalogsThatOfferOnlyPackagesFromTheOtherRepository() {
        assertThrows(InvalidUpdate::class.java) {
            check(index = "[${withAssets(stable, serverApk, probeApk)}]", json = combine(server, probe))
        }
        assertThrows(InvalidUpdate::class.java) {
            check(index = "[]", serverIndex = "[${withAssets(serverTag, apk)}]", serverJson = client)
        }
        assertThrows(InvalidUpdate::class.java) {
            check(index = "[]", mirror = server.replace(serverApk, "https://example.org/$serverApk"))
        }
    }

    @Test
    fun ignoresForeignEntriesEvenWithValidAssetsAndHigherVersionCodes() {
        val newerServer = server.replace("Code\": 2", "Code\": 77")
        val newerProbe = probe.replace("Code\": 1", "Code\": 88")
        val newerClient = client.replace("Code\": 6", "Code\": 99")
        val result = check(
            index = "[${withAssets(stable, serverApk, probeApk)}]",
            json = combine(client, newerServer, newerProbe),
            serverIndex = "[${withAssets(serverTag, apk, probeApk)}]",
            serverJson = combine(newerClient, server, probe),
        )
        assertFalse(result.partial)
        val app = result.releases.getValue(ModuleKind.CLIENT)
        val engine = result.releases.getValue(ModuleKind.SERVER)
        val ffprobe = result.releases.getValue(ModuleKind.PROBE)
        assertEquals(6L, app.versionCode)
        assertEquals(2L, engine.versionCode)
        assertEquals(1L, ffprobe.versionCode)
        assertEquals("$directory/$apk", app.apk.toString())
        assertEquals("$serverDirectory/$serverApk", engine.apk.toString())
        assertEquals("$serverDirectory/$probeApk", ffprobe.apk.toString())
        assertEquals(result, cachedCatalog(result.manifest, abis))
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
    fun oneErrorAndAnEmptyRepositoryPreserveTheOriginalFailure() {
        for (failing in listOf(CLIENT_RELEASES, SERVER_RELEASES)) {
            val error = assertThrows(UpdateHttpError::class.java) {
                check(index = "[]", failures = mapOf(failing to 429))
            }
            assertEquals(429, error.status)
        }
    }

    @Test
    fun keepsAvailablePackagesIfTheOtherRepositoryFails() {
        val clientOnly = check(failures = mapOf(SERVER_RELEASES to 403))
        assertTrue(clientOnly.partial)
        assertEquals(setOf(ModuleKind.CLIENT), clientOnly.releases.keys)
        assertEquals("$directory/$apk", clientOnly.release?.apk.toString())

        val serverOnly = check(
            serverIndex = "[$serverTag]",
            failures = mapOf("$directory/updates.json" to 404),
        )
        assertTrue(serverOnly.partial)
        assertEquals(setOf(ModuleKind.SERVER), serverOnly.releases.keys)
        val engine = serverOnly.releases.getValue(ModuleKind.SERVER)
        assertEquals("$serverDirectory/$serverApk", engine.apk.toString())
    }

    @Test
    fun keepsServerWhenFetchingAnOlderProbeTagFails() {
        val probeTag = serverTag.replace(serverApk, probeApk).replace("server-2", "probe-1")
        val result = check(
            index = "[]",
            serverIndex = "[$serverTag, $probeTag]",
            failures = mapOf("$serverDownloads/probe-1/updates.json" to 503),
        )
        assertTrue(result.partial)
        assertEquals(setOf(ModuleKind.SERVER), result.releases.keys)
        assertEquals(2L, result.releases.getValue(ModuleKind.SERVER).versionCode)
    }

    @Test
    fun keepsTheWorkingClientSourceIfTheOtherSourceIsUnavailable() {
        val result = check(mirror = "{}")
        assertTrue(result.partial)
        assertEquals("$directory/$apk", result.release?.apk.toString())
        val fallback = check(mirror = custom, failures = mapOf(CLIENT_RELEASES to 404))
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
    fun mirrorCanUpgradeTheClientButCannotReplaceOrAddNativeModules() {
        val newerClient = custom.replace("Code\": 6", "Code\": 7")
        val newerServer = server.replace("Code\": 2", "Code\": 77")
            .replace(serverApk, "https://example.org/$serverApk")
        val mirrorProbe = probe.replace(probeApk, "https://example.org/$probeApk")
        val result = check(
            serverIndex = "[$serverTag]",
            mirror = combine(newerClient, newerServer, mirrorProbe),
        )
        assertFalse(result.partial)
        assertEquals(7L, result.release?.versionCode)
        assertEquals("https://example.org/$apk", result.release?.apk.toString())
        val selected = result.releases.getValue(ModuleKind.SERVER)
        assertEquals(2L, selected.versionCode)
        assertEquals("$serverDirectory/$serverApk", selected.apk.toString())
        assertNull(result.releases[ModuleKind.PROBE])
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
