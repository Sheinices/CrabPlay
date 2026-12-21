package org.crabplay.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okio.ByteString.Companion.toByteString
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

private const val STORAGE_RESERVE = 32L * 1024 * 1024
private val downloads = Mutex()

// Accept CDN redirects only over HTTPS. No credentials or application cookies are attached.
private val client = OkHttpClient.Builder()
    .followSslRedirects(false)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        if (secureUrl(request.url.toString()) == null) {
            throw IOException("Invalid update URL")
        }
        chain.proceed(request)
    }
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.MINUTES)
    .build()

internal class InvalidUpdate : IOException()

internal suspend fun fetchDocument(source: String, limit: Long): String {
    val url = secureUrl(source) ?: throw InvalidUpdate()
    return get(url, timeoutSeconds = 15) { body ->
        if (body.source().request(limit + 1)) throw InvalidUpdate()
        body.string()
    }
}

private suspend fun <T> get(
    url: HttpUrl,
    timeoutSeconds: Long = 600,
    block: (ResponseBody) -> T,
): T = coroutineScope {
    val request = Request.Builder().url(url).build()
    val call = client.newCall(request)
    call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
    val transfer = async(Dispatchers.IO) {
        call.execute().use { response ->
            if (response.code != 200) throw UpdateHttpError(response.code)
            block(response.body ?: throw InvalidUpdate())
        }
    }
    try {
        transfer.await()
    } finally {
        // Interrupt a blocked socket read too. The scope waits for the file writer to exit.
        if (!transfer.isCompleted) call.cancel()
    }
}

private fun Context.apkFile(release: Release): File {
    return File(cacheDir, "crabplay-updates/${release.kind.key}/${release.sha256}.apk")
}

internal fun Context.hasUpdate(release: Release): Boolean = apkFile(release).isFile

internal suspend fun Context.discardInstalledDownloads() = withContext(Dispatchers.IO) {
    downloads.withLock {
        val directory = File(cacheDir, "crabplay-updates")
        if (!directory.exists()) return@withLock
        // The previous all-in-one client stored its APK directly in the parent folder.
        directory.listFiles()?.filter { it.isFile && it.extension == "apk" }?.forEach { it.delete() }
        for (release in UpdateStore(this@discardInstalledDownloads).catalog.releases.values) {
            if (release.versionCode <= installedCode(release.kind)) apkFile(release).delete()
        }
    }
}

internal suspend fun Context.cacheUpdate(
    release: Release,
    allowDownload: () -> Boolean,
    progress: (Int) -> Unit = {},
): File = withContext(Dispatchers.IO) {
    downloads.withLock {
        val apk = apkFile(release)
        if (apk.isFile) {
            // Always validate again before handing a cached APK to the installer.
            if (verify(apk, release)) return@withLock apk
            apk.delete()
            throw InvalidUpdate()
        }

        if (!allowDownload()) throw IOException("Download no longer allowed")
        val directory = requireNotNull(apk.parentFile)
        directory.mkdirs()
        val partial = File.createTempFile("download-", ".apk", directory)
        try {
            download(release, partial, allowDownload, progress)
            if (!verify(partial, release)) throw InvalidUpdate()
            currentCoroutineContext().ensureActive()
            if (!allowDownload()) throw IOException("Download no longer allowed")
            if (!partial.renameTo(apk)) throw IOException("Unable to store APK")
        } finally {
            partial.delete()
        }

        directory.listFiles()?.filter { it != apk }?.forEach { it.delete() }
        apk
    }
}

private suspend fun download(
    release: Release,
    partial: File,
    allowDownload: () -> Boolean,
    progress: (Int) -> Unit,
) {
    val job = currentCoroutineContext()
    get(release.apk) { body ->
        val expected = body.contentLength()
        if (expected > MAX_APK_BYTES) throw InvalidUpdate()
        val required = if (expected > 0) expected else MAX_APK_BYTES
        if (partial.usableSpace < required + STORAGE_RESERVE) throw IOException("Low storage")
        partial.outputStream().use { out ->
            val input = body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var size = 0L
            var nextCheck = 0L
            while (true) {
                job.ensureActive()
                if (size >= nextCheck) {
                    if (!allowDownload() || partial.usableSpace < STORAGE_RESERVE) {
                        throw IOException("Download conditions changed")
                    }
                    nextCheck = size + 1024 * 1024
                }
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                if (size > MAX_APK_BYTES) throw InvalidUpdate()
                out.write(buffer, 0, count)
                if (expected > 0) progress((size * 100 / expected).toInt())
            }
        }
    }
}

internal fun Context.installer(apk: File): Intent {
    val uri = FileProvider.getUriForFile(this, "$packageName.updates", apk)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

@Suppress("DEPRECATION")
private suspend fun Context.verify(apk: File, release: Release): Boolean {
    if (apk.length() !in 1..MAX_APK_BYTES) return false
    val job = currentCoroutineContext()
    val digest = apk.inputStream().use { it.sha256 { job.ensureActive() } }
    if (digest != release.sha256) return false

    val signatures = signingFlags()
    val owner = packageManager.getPackageInfo(packageName, signatures).identity()
    val flags = archiveFlags(Build.VERSION.SDK_INT, signatures)
    val candidate = packageManager.getPackageArchiveInfo(apk.path, flags) ?: return false
    if (release.kind != ModuleKind.CLIENT) {
        val module = release.kind
        if (candidate.applicationInfo?.metaData?.getInt(API_KEY) != MODULE_API) return false
        val trusted = owner.copy(packageId = module.packageId, versionCode = installedCode(module))
        if (!release.matches(trusted, candidate.identity()) || release.abi !in processAbis()) return false
        return ZipFile(apk).use { archive ->
            val entry = archive.getEntry("lib/${release.abi}/${module.library}") ?: return false
            val header = ByteArray(20)
            DataInputStream(archive.getInputStream(entry)).use { it.readFully(header) }
            elfAbi(header) == release.abi
        }
    }
    if (!release.matches(owner, candidate.identity())) return false
    val server = release.serverVersion ?: return true
    return apk.containsServerVersion(server)
}

@Suppress("DEPRECATION")
internal fun signingFlags(): Int {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }
}

@Suppress("DEPRECATION")
internal fun archiveFlags(sdk: Int, signatures: Int): Int {
    val flags = PackageManager.GET_META_DATA or signatures
    // On Android 9 and 10 only GET_SIGNATURES triggers certificate collection
    // for an APK file. Keep GET_SIGNING_CERTIFICATES to read current signers.
    return if (sdk in Build.VERSION_CODES.P..Build.VERSION_CODES.Q) {
        flags or PackageManager.GET_SIGNATURES
    } else {
        flags
    }
}

internal fun File.containsServerVersion(expected: ServerVersion): Boolean {
    return ZipFile(this).use { archive ->
        val entry = archive.getEntry("assets/crabserver-version.txt") ?: return false
        if (entry.size !in 1..64L) return false
        archive.getInputStream(entry).bufferedReader().use { reader ->
            reader.readText().trim() == expected.toString()
        }
    }
}

@Suppress("DEPRECATION")
internal fun PackageInfo.identity(): ApkIdentity {
    // Match all current signers. Historical certificates alone do not authorize an update.
    val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners
    } else {
        signatures
    }
    return ApkIdentity(
        packageId = packageName,
        versionCode = PackageInfoCompat.getLongVersionCode(this),
        versionName = versionName,
        signers = current.orEmpty().map { it.toByteArray().toByteString().sha256().hex() }.toSet(),
    )
}
