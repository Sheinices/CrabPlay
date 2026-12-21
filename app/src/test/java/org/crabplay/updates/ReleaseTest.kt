package org.crabplay.updates

import android.content.pm.PackageManager
import android.os.Build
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
    fun x86ModulesAreSelectedOnlyFor32BitProcesses() {
        for (kind in listOf(ModuleKind.SERVER, ModuleKind.PROBE)) {
            val json = """
                {
                  "packageId": "${kind.packageId}",
                  "api": 1,
                  "versionCode": 2,
                  "versionName": "1.1.0",
                  "apks": {
                    "x86": {"url":"https://example.org/x86.apk","sha256":"$digest"}
                  }
                }
            """.trimIndent()
            val release = parseRelease(json, kind.packageId, listOf("x86", "armeabi-v7a"), kind)
            assertEquals("x86", release?.abi)
            assertNull(parseRelease(json, kind.packageId, listOf("x86_64"), kind))
            assertNull(parseRelease(json, kind.packageId, listOf("armeabi-v7a"), kind))
        }
    }

    @Test
    fun moduleRequiresMatchingPackageApiAndProcessAbi() {
        val kind = ModuleKind.SERVER
        val json = manifest.replace("\"org.crabplay\"", "\"org.crabplay.serverkit\", \"api\": 1")
        val abis = listOf("armeabi-v7a")
        val release = requireNotNull(parseRelease(json, kind.packageId, abis, kind))
        assertEquals(kind, release.kind)
        assertEquals("armeabi-v7a", release.abi)
        assertNull(parseRelease(json, kind.packageId, listOf("x86_64"), kind))
        assertNull(parseRelease(json, kind.packageId, emptyList(), kind))
        assertNull(parseRelease(json, kind.packageId, abis, ModuleKind.PROBE))
        assertNull(parseRelease(json, ModuleKind.PROBE.packageId, abis, ModuleKind.PROBE))

        val incompatible = listOf(
            json.replace(kind.packageId, "other.server"),
            json.replace(", \"api\": 1", ""),
            json.replace("\"api\": 1", "\"api\": 2"),
            json.replace("\"api\": 1", "\"api\": \"1\""),
        )
        for (invalid in incompatible) {
            assertNull(parseRelease(invalid, kind.packageId, abis, kind))
        }
    }

    @Test
    fun firstModuleInstallRequiresTheClientSignerAndTheModuleIdentity() {
        val kind = ModuleKind.PROBE
        val json = manifest.replace("\"org.crabplay\"", "\"org.crabplay.ffprobe\", \"api\": 1")
        val release = requireNotNull(parseRelease(json, kind.packageId, listOf("arm64-v8a"), kind))
        val trusted = installed.copy(packageId = kind.packageId, versionCode = 0)
        val module = candidate.copy(packageId = kind.packageId)
        assertTrue(release.matches(trusted, module))
        assertFalse(release.matches(trusted, candidate))
        assertFalse(release.matches(trusted, module.copy(signers = setOf("cert-b"))))
        assertFalse(release.matches(module, module))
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

    @Suppress("DEPRECATION")
    @Test
    fun androidNineAndTenCollectArchiveCertificatesAndExposeCurrentSigners() {
        val current = PackageManager.GET_SIGNING_CERTIFICATES
        val legacy = PackageManager.GET_SIGNATURES
        val metadata = PackageManager.GET_META_DATA
        for (sdk in listOf(Build.VERSION_CODES.P, Build.VERSION_CODES.Q)) {
            assertEquals(metadata or current or legacy, archiveFlags(sdk, current))
        }
        assertEquals(metadata or legacy, archiveFlags(Build.VERSION_CODES.O_MR1, legacy))
        assertEquals(metadata or current, archiveFlags(Build.VERSION_CODES.R, current))
    }

    @Test
    fun allCurrentSignersMustBeIdenticalAndNonEmpty() {
        val update = requireNotNull(parse())
        assertFalse(update.matches(installed, candidate.copy(signers = emptySet())))
        assertFalse(update.matches(installed.copy(signers = emptySet()), candidate))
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
