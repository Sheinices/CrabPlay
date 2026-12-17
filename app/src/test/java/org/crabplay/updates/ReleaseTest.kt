package org.crabplay.updates

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private val digest = "f1".repeat(32)
    private val manifest = """
        {
          "packageId": "org.crabplay",
          "versionCode": 2,
          "versionName": "1.1.0",
          "apks": {
            "arm64-v8a": {"url":"https://example.org/arm.apk","sha256":"$digest"},
            "armeabi-v7a": {"url":"https://example.org/armv7.apk","sha256":"$digest"},
            "universal": {"url":"https://example.org/all.apk","sha256":"$digest"}
          }
        }
    """.trimIndent()
    private val installed = ApkIdentity("org.crabplay", 1, "1.0.0", setOf("cert-a"))
    private val candidate = installed.copy(versionCode = 2, versionName = "1.1.0")

    private fun parse(json: String = manifest, vararg abis: String): Release? {
        return parseRelease(json, "org.crabplay", abis.toList())
    }

    @Test
    fun preferredAbiWinsBeforeUniversalFallback() {
        val arm = requireNotNull(parse(manifest, "arm64-v8a", "armeabi-v7a"))
        assertEquals("arm64-v8a", arm.abi)
        assertEquals("https://example.org/arm.apk", arm.apk.toString())
        assertEquals("armeabi-v7a", parse(manifest, "armeabi-v7a")?.abi)
        assertEquals("universal", parse(manifest, "x86_64")?.abi)
        assertNull(parse(manifest.replace("universal", "unsupported"), "x86_64"))
    }

    @Test
    fun bothManifestAndApkRequireHttpsWithoutCredentials() {
        val invalid = listOf(
            "http://example.org/file",
            "https://name:password@example.org/file",
            "https://example.org/file#fragment",
            "https://example.org/space here",
            "content://example.org/file",
            "file:///data/local.apk",
        )
        invalid.forEach { address ->
            assertNull(secureUrl(address))
            assertNull(parse(manifest.replace("https://example.org/all.apk", address)))
        }
    }

    @Test
    fun invalidMetadataIsRejectedBeforeDownload() {
        assertNull(parse(manifest.replace("org.crabplay", "other.app")))
        assertNull(parse(manifest.replace("1.1.0", "")))
        assertNull(parse(manifest.replace(": 2,", ": 2.5,")))
        assertNull(parse(manifest.replace(": 2,", ": -1,")))
        assertNull(parse(manifest.replace(": 2,", ": \"2\",")))
        assertNull(parse(manifest.replace(digest, digest.dropLast(1))))
        assertNull(parse(manifest.replace(digest, "z".repeat(64))))
        assertNull(parse("{}"))
        assertNull(parse("$manifest {}"))
        assertNull(parse("not JSON"))
    }

    @Test
    fun packageAndVersionMustMatchBothInstallationAndManifest() {
        val update = requireNotNull(parse())
        assertTrue(update.matches(installed, candidate))
        assertFalse(update.matches(installed, candidate.copy(packageId = "org.other")))
        assertFalse(update.matches(installed, candidate.copy(versionCode = 3)))
        assertFalse(update.matches(installed, candidate.copy(versionName = "other")))
        assertFalse(update.matches(candidate, candidate))
        assertFalse(update.matches(installed.copy(versionCode = 3), candidate))
    }

    @Test
    fun allCurrentSignersMustBeIdenticalAndNonEmpty() {
        val update = requireNotNull(parse())
        assertFalse(update.matches(installed, candidate.copy(signers = setOf("cert-b"))))
        assertFalse(update.matches(installed, candidate.copy(signers = setOf("cert-a", "cert-b"))))
        assertFalse(
            update.matches(
                installed.copy(signers = emptySet()),
                candidate.copy(signers = emptySet()),
            )
        )
    }

    @Test
    fun notificationOnlyRepeatsForANewVersionOrCompletedDownload() {
        val release = requireNotNull(parse())
        assertTrue(release.shouldNotify(ready = false, notifiedCode = 1, notifiedReady = true))
        assertFalse(release.shouldNotify(ready = false, notifiedCode = 2, notifiedReady = false))
        assertTrue(release.shouldNotify(ready = true, notifiedCode = 2, notifiedReady = false))
        assertFalse(release.shouldNotify(ready = true, notifiedCode = 2, notifiedReady = true))
        assertFalse(release.shouldNotify(ready = true, notifiedCode = 3, notifiedReady = false))
    }

    @Test
    fun cancelledVerificationStopsReadingTheApk() {
        val stream = ByteArray(128 * 1024).inputStream()
        assertThrows(CancellationException::class.java) {
            stream.sha256 { throw CancellationException("Worker stopped") }
        }
        assertEquals(128 * 1024, stream.available())
    }

    @Test
    fun binaryDownloadDigestUsesSha256() {
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, "abc".byteInputStream().sha256())
    }
}
