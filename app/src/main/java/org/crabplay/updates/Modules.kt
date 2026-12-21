package org.crabplay.updates

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import org.crabplay.BuildConfig
import java.io.DataInputStream
import java.io.File
import java.io.IOException

internal const val MODULE_API = 1
internal const val API_KEY = "org.crabplay.MODULE_API"

internal enum class ModuleKind(val packageId: String, val key: String, val library: String) {
    CLIENT("org.crabplay", "client", ""),
    SERVER("org.crabplay.serverkit", "server", "libcrabserver_kit.so"),
    PROBE("org.crabplay.ffprobe", "ffprobe", "libffprobe.so"),
}

internal data class InstalledModule(
    val versionCode: Long,
    val versionName: String,
    val sourceDir: String,
    val nativeLibraryDir: String,
)

internal fun processAbis(): List<String> {
    val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
    val supported = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    return abis.filter { it in supported }
}

@Suppress("DEPRECATION")
internal fun Context.installedModule(kind: ModuleKind): InstalledModule? {
    require(kind != ModuleKind.CLIENT)
    return try {
        val flags = PackageManager.GET_META_DATA or signingFlags()
        val info = packageManager.getPackageInfo(kind.packageId, flags)
        val application = info.applicationInfo ?: return null
        if (!application.enabled || application.metaData?.getInt(API_KEY) != MODULE_API) return null
        val owner = packageManager.getPackageInfo(packageName, signingFlags()).identity()
        val identity = info.identity()
        if (owner.signers.isEmpty() || identity.signers != owner.signers) return null
        val nativeDir = application.nativeLibraryDir ?: return null
        val library = File(nativeDir, kind.library)
        if (!library.isFile || !library.canRead()) return null
        if (kind == ModuleKind.PROBE && !library.canExecute()) return null
        if (kind == ModuleKind.SERVER && !matchesProcess(library)) return null
        InstalledModule(
            identity.versionCode,
            identity.versionName ?: return null,
            application.sourceDir ?: return null,
            nativeDir,
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IOException) {
        null
    }
}

private fun matchesProcess(library: File): Boolean {
    val header = ByteArray(20)
    DataInputStream(library.inputStream()).use { it.readFully(header) }
    return elfAbi(header) in processAbis()
}

internal fun elfAbi(header: ByteArray): String? {
    if (header.size < 20 || header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
        header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte() || header[5].toInt() != 1
    ) {
        return null
    }
    val machine = (header[18].toInt() and 0xff) or (header[19].toInt() shl 8)
    return when {
        machine == 183 && header[4].toInt() == 2 -> "arm64-v8a"
        machine == 40 && header[4].toInt() == 1 -> "armeabi-v7a"
        machine == 3 && header[4].toInt() == 1 -> "x86"
        machine == 62 && header[4].toInt() == 2 -> "x86_64"
        else -> null
    }
}

internal fun Context.installedCode(kind: ModuleKind): Long {
    return when (kind) {
        ModuleKind.CLIENT -> BuildConfig.VERSION_CODE.toLong()
        else -> installedModule(kind)?.versionCode ?: 0L
    }
}

internal fun Context.canUpgrade(release: Release, includeMissing: Boolean = false): Boolean {
    val installed = installedCode(release.kind)
    return (installed > 0L || includeMissing) && release.versionCode > installed
}
