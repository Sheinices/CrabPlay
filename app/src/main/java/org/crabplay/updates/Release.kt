package org.crabplay.updates

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.toByteString
import java.io.InputStream
import java.security.MessageDigest

internal const val MAX_APK_BYTES = 300L * 1024 * 1024
private val digestFormat = Regex("[0-9a-fA-F]{64}")
private val versionFormat = Regex("[0-9A-Za-z][0-9A-Za-z.+_-]{0,63}")
private val serverFormat = Regex("(0|[1-9][0-9]{0,9})\\.(0|[1-9][0-9]{0,9})\\.(0|[1-9][0-9]{0,9})")
internal val updateJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal data class ServerVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ServerVersion> {
    override fun compareTo(other: ServerVersion): Int {
        return compareValuesBy(this, other, ServerVersion::major, ServerVersion::minor, ServerVersion::patch)
    }

    override fun toString() = "$major.$minor.$patch"

    companion object {
        fun parse(value: String): ServerVersion? {
            val parts = serverFormat.matchEntire(value)?.destructured ?: return null
            val (major, minor, patch) = parts
            return ServerVersion(
                major.toIntOrNull() ?: return null,
                minor.toIntOrNull() ?: return null,
                patch.toIntOrNull() ?: return null,
            )
        }
    }
}

internal fun secureUrl(text: String): HttpUrl? {
    if (text.length > 4096 || !text.startsWith("https://", ignoreCase = true)) return null
    if (text.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val url = text.toHttpUrlOrNull() ?: return null
    return url.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null
    }
}

internal data class Release(
    val versionCode: Long,
    val versionName: String,
    val abi: String,
    val apk: HttpUrl,
    val sha256: String,
    val serverVersion: ServerVersion? = null,
    val kind: ModuleKind = ModuleKind.CLIENT,
) {
    fun isUpdate(installedCode: Int, installedServer: ServerVersion): Boolean {
        return versionCode > installedCode && (serverVersion == null || serverVersion >= installedServer)
    }

    fun updatesServer(installedServer: ServerVersion): Boolean {
        return serverVersion != null && serverVersion > installedServer
    }
}

// An earlier availability notice can be upgraded once when the same APK is ready.
internal fun Release.shouldNotify(ready: Boolean, notifiedCode: Long, notifiedReady: Boolean): Boolean {
    return versionCode > notifiedCode || (versionCode == notifiedCode && ready && !notifiedReady)
}

internal data class ApkIdentity(
    val packageId: String,
    val versionCode: Long,
    val versionName: String?,
    val signers: Set<String>,
)

internal fun Release.matches(installed: ApkIdentity, candidate: ApkIdentity): Boolean {
    return candidate.packageId == installed.packageId &&
        candidate.versionCode > installed.versionCode &&
        candidate.versionCode == versionCode &&
        candidate.versionName == versionName &&
        installed.signers.isNotEmpty() &&
        candidate.signers == installed.signers
}

internal fun parseRelease(
    json: String,
    packageId: String,
    abis: List<String>,
    kind: ModuleKind = ModuleKind.CLIENT,
): Release? {
    return try {
        val fields = updateJson.fromJson(json, JsonObject::class.java)
        if (fields.get("packageId").asString != packageId) return null
        if (kind != ModuleKind.CLIENT) {
            val api = fields.getAsJsonPrimitive("api")
            if (!api.isNumber || api.asString != MODULE_API.toString() || packageId != kind.packageId) return null
        }

        val code = fields.getAsJsonPrimitive("versionCode")
        val versionCode = code.asString.toLongOrNull() ?: return null
        if (!code.isNumber || versionCode !in 1..Int.MAX_VALUE.toLong()) return null
        val version = fields.getAsJsonPrimitive("versionName")
        if (!version.isString || !versionFormat.matches(version.asString)) return null
        val server = if (fields.has("serverVersion")) {
            val value = fields.getAsJsonPrimitive("serverVersion")
            if (!value.isString) return null
            ServerVersion.parse(value.asString) ?: return null
        } else {
            null
        }

        val files = fields.getAsJsonObject("apks")
        val supported = if (kind == ModuleKind.CLIENT) abis + "universal" else abis
        val abi = supported.firstOrNull(files::has) ?: return null
        val file = files.getAsJsonObject(abi)
        val url = secureUrl(file.get("url").asString) ?: return null
        val digest = file.getAsJsonPrimitive("sha256")
        if (!digest.isString || !digestFormat.matches(digest.asString)) return null

        Release(versionCode, version.asString, abi, url, digest.asString.lowercase(), server, kind)
    } catch (_: RuntimeException) {
        // Missing keys and incorrect JSON types invalidate the manifest.
        null
    }
}

internal fun InputStream.sha256(checkActive: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        checkActive()
        val count = read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    return digest.digest().toByteString().hex()
}
