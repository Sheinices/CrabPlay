package org.crabplay.updates

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

internal const val CLIENT_RELEASES = "https://api.github.com/repos/Sheinices/CrabPlay/releases?per_page=20"
internal const val SERVER_RELEASES = "https://api.github.com/repos/Sheinices/CrabServer/releases?per_page=20"
private const val INDEX_LIMIT = 2L * 1024 * 1024
private const val MANIFEST_LIMIT = 64L * 1024
private val apkName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,199}\\.apk")

internal class UpdateHttpError(val status: Int) : IOException("HTTP $status")

internal fun isRecentCheck(checkedAt: Long, now: Long): Boolean {
    return checkedAt > 0 && now - checkedAt in 0 until 10 * 60_000L
}

internal data class UpdateCheck(
    val releases: Map<ModuleKind, Release> = emptyMap(),
    val partial: Boolean = false,
) {
    val release get() = releases[ModuleKind.CLIENT]

    // Persist only the selected APK for each component, with its immutable tag URL.
    val manifest: String?
        get() {
            if (releases.isEmpty()) return null
            val root = JsonObject()
            for ((kind, release) in releases) {
                val fields = if (kind == ModuleKind.CLIENT) root else JsonObject()
                fields.addProperty("packageId", kind.packageId)
                fields.addProperty("versionName", release.versionName)
                fields.addProperty("versionCode", release.versionCode)
                release.serverVersion?.let { fields.addProperty("serverVersion", it.toString()) }
                val file = JsonObject()
                file.addProperty("url", release.apk.toString())
                file.addProperty("sha256", release.sha256)
                fields.add("apks", JsonObject().apply { add(release.abi, file) })
                if (kind != ModuleKind.CLIENT) {
                    fields.addProperty("api", MODULE_API)
                    root.add(kind.key, fields)
                }
            }
            return root.toString()
        }
}

private enum class Repository(
    val index: String,
    val downloads: String,
    val components: Set<ModuleKind>,
) {
    CLIENT(
        CLIENT_RELEASES,
        "https://github.com/Sheinices/CrabPlay/releases/download/",
        setOf(ModuleKind.CLIENT),
    ),
    SERVER(
        SERVER_RELEASES,
        "https://github.com/Sheinices/CrabServer/releases/download/",
        setOf(ModuleKind.SERVER, ModuleKind.PROBE),
    ),
}

private data class GitHubRelease(
    val repository: Repository,
    val tag: String,
    val assets: Map<String, String?>,
) {
    fun url(name: String): String {
        return repository.downloads.toHttpUrl().newBuilder()
            .addPathSegment(tag)
            .addPathSegment(name)
            .build()
            .toString()
    }

    fun resolve(fields: JsonObject) {
        val files = fields.getAsJsonObject("apks")
        for ((abi, value) in files.entrySet().toList()) {
            val file = value.asJsonObject
            val name = file.get("url").asString
            if (!apkName.matches(name) || ".." in name) throw InvalidUpdate()
            if (name !in assets) {
                files.remove(abi)
                continue
            }
            val digest = assets[name]
            if (digest != null && !digest.equals("sha256:" + file.get("sha256").asString, ignoreCase = true)) {
                throw InvalidUpdate()
            }
            file.addProperty("url", url(name))
        }
    }
}

private fun androidReleases(repository: Repository, index: String): List<GitHubRelease> {
    val results = mutableListOf<GitHubRelease>()
    for (item in updateJson.fromJson(index, JsonArray::class.java)) {
        val release = item.asJsonObject
        if (release.get("draft").asBoolean || release.get("prerelease").asBoolean) continue
        val tag = release.get("tag_name").asString
        if (tag.isBlank() || tag == "." || tag == "..") continue
        val assets = release.getAsJsonArray("assets")
            .map { it.asJsonObject }
            .filter { it.get("state").asString == "uploaded" }
            .associate { asset ->
                val digest = asset.get("digest")?.takeUnless { it.isJsonNull }?.asString
                asset.get("name").asString to digest
            }
        if ("updates.json" in assets && assets.keys.any(apkName::matches)) {
            results.add(GitHubRelease(repository, tag, assets))
        }
    }
    return results
}

private fun parseCatalog(
    json: String,
    packageId: String,
    abis: List<String>,
    components: Collection<ModuleKind> = ModuleKind.entries,
    github: GitHubRelease? = null,
): UpdateCheck {
    val root = updateJson.fromJson(json, JsonObject::class.java)
    val releases = mutableMapOf<ModuleKind, Release>()
    var partial = false
    for (kind in components) {
        val client = kind == ModuleKind.CLIENT
        if (!root.has(if (client) "packageId" else kind.key)) continue
        try {
            val fields = if (client) root else root.getAsJsonObject(kind.key)
            github?.resolve(fields)
            val target = if (client) packageId else kind.packageId
            val release = parseRelease(fields.toString(), target, abis, kind) ?: throw InvalidUpdate()
            releases[kind] = release
        } catch (_: InvalidUpdate) {
            partial = true
        } catch (_: RuntimeException) {
            partial = true
        }
    }
    if (releases.isEmpty()) throw InvalidUpdate()
    return UpdateCheck(releases, partial)
}

internal fun cachedCatalog(json: String?, abis: List<String>): UpdateCheck {
    if (json == null) return UpdateCheck()
    return try {
        parseCatalog(json, ModuleKind.CLIENT.packageId, abis)
    } catch (_: InvalidUpdate) {
        UpdateCheck()
    } catch (_: RuntimeException) {
        UpdateCheck()
    }
}

private suspend fun repositoryUpdates(
    repository: Repository,
    packageId: String,
    abis: List<String>,
    fetch: suspend (String, Long) -> String,
): UpdateCheck {
    val index = fetch(repository.index, INDEX_LIMIT)
    val results = mutableMapOf<ModuleKind, Release>()
    var partial = false
    for (tag in androidReleases(repository, index)) {
        if (results.keys.containsAll(repository.components)) break
        // A server release may omit ffprobe. Keep looking for its last stable package.
        try {
            val json = fetch(tag.url("updates.json"), MANIFEST_LIMIT)
            val catalog = parseCatalog(json, packageId, abis, repository.components, tag)
            partial = partial || catalog.partial
            for ((kind, release) in catalog.releases) {
                results.putIfAbsent(kind, release)
            }
        } catch (_: InvalidUpdate) {
            partial = true
        } catch (error: IOException) {
            if (results.isEmpty()) throw error
            partial = true
            break
        }
    }
    if (results.isEmpty() && partial) throw InvalidUpdate()
    return UpdateCheck(results, partial)
}

private suspend fun checkSource(block: suspend () -> UpdateCheck): Result<UpdateCheck> {
    return try {
        Result.success(block())
    } catch (error: IOException) {
        Result.failure(error)
    } catch (error: CancellationException) {
        throw error
    } catch (_: RuntimeException) {
        Result.failure(InvalidUpdate())
    }
}

internal suspend fun findUpdates(
    address: String,
    packageId: String,
    abis: List<String>,
    fetch: suspend (String, Long) -> String = ::fetchDocument,
): UpdateCheck = withContext(Dispatchers.IO) {
    val repositories = Repository.entries.map { repo ->
        async { checkSource { repositoryUpdates(repo, packageId, abis, fetch) } }
    }
    val mirror = if (address.isNotEmpty()) {
        checkSource {
            val json = fetch(address, MANIFEST_LIMIT)
            parseCatalog(json, packageId, abis, Repository.CLIENT.components)
        }
    } else {
        null
    }
    val checks = repositories.map { it.await() } + listOfNotNull(mirror)
    val sources = checks.mapNotNull { it.getOrNull() }
    val selected = sources.flatMap { it.releases.values }
        .groupBy { it.kind }
        .mapValues { (_, options) -> options.maxBy { it.versionCode } }
    val failure = checks.firstNotNullOfOrNull { it.exceptionOrNull() }
    if (selected.isEmpty() && failure != null) throw failure
    UpdateCheck(selected, failure != null || sources.any { it.partial })
}
