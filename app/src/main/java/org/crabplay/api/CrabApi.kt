package org.crabplay.api

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.buffer
import okio.source
import org.crabplay.isNewerVersion
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

class ApiException(val code: Int, response: ByteArray? = null) : IOException("CrabServer · HTTP $code") {
    internal val limit = if (code == 503) ServerLimit.fromResponse(response) else null
}

internal class SettingsNotConfirmed : IOException("Server did not confirm the changed settings")

private const val MAX_TORRENT_BYTES = 8L * 1024 * 1024
private val INFO_HASH = Regex("([a-fA-F0-9]{40}|[a-zA-Z2-7]{32})")

internal fun isInfoHash(value: String) = INFO_HASH.matches(value)

class ServerLogin(val username: String, val password: String) {
    init {
        require(username.isNotBlank() && ':' !in username && password.isNotEmpty())
    }

    fun authorization(): String = okhttp3.Credentials.basic(username, password, Charsets.UTF_8)
}

class CrabApi(baseUrl: String, private val login: ServerLogin? = null) {
    val baseUrl = normalizeAddress(baseUrl)

    val authenticated get() = login != null

    /** Only the private in-app player receives this header, never another app or a redirect. */
    internal fun mediaHeaders(url: String): Map<String, String> {
        val target = url.toHttpUrlOrNull()
        require(target != null && target.toString().startsWith("$baseUrl/stream/"))
        if (login == null) return emptyMap()
        return mapOf("Authorization" to login.authorization())
    }

    suspend fun measureDownload(mib: Int, progress: (Long) -> Unit): Long {
        require(mib in 1..256)
        val expected = mib * 1024L * 1024L
        return request("download/$mib") { body ->
            val input = body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (bytes > expected) throw IOException("Unexpected payload size")
                progress(bytes)
            }
            if (bytes != expected) throw IOException("Incomplete download")
            bytes
        }
    }

    suspend fun probeAvailable(): Boolean = request("ffp/status") { body ->
        gson.fromJson(body.charStream(), JsonObject::class.java).get("available").asBoolean
    }

    suspend fun echo(): String = request("echo") { body ->
        if (body.source().request(256)) {
            throw IOException("Сервер не распознан")
        }
        val version = body.string().trim().removePrefix("1.2 ")
        if (!version.startsWith("CrabServer ")) {
            throw IOException("Сервер не распознан")
        }
        version
    }

    // Summary excludes file lists and opaque metadata. Opening a torrent activates it via get.
    suspend fun list(): List<Torrent> = request("torrents", command("summary")) { body ->
        gson.readArray(body.charStream(), JsonObject::toTorrent)
    }

    suspend fun get(hash: String): Torrent = request("torrents", command("get", hash)) {
        it.torrent()
    }

    suspend fun preload(hash: String, id: Int, external: Boolean = false): Torrent {
        require(isInfoHash(hash) && id > 0)
        // Older CrabServer versions treat either value as a plain preload flag.
        val mode = if (external) "preload=external" else "preload"
        return request("stream?link=$hash&index=$id&$mode") { it.torrent() }
    }

    internal suspend fun playbackCache(hash: String, id: Int): PlaybackCache {
        require(isInfoHash(hash) && id > 0)
        val body = json("action" to "get", "hash" to hash, "playback_file" to id)
        return request("cache", body) { response ->
            // Legacy servers send the entire piece table and file list.
            if (response.source().request(512L * 1024 + 1)) {
                throw IOException("Cache report too large")
            }
            gson.fromJson(response.charStream(), JsonObject::class.java).playbackCache(hash, id)
        }
    }

    suspend fun add(
        link: String,
        title: String = "",
        category: String = "",
        poster: String = "",
        save: Boolean = true,
        data: String = "",
    ): Torrent {
        val value = link.trim()
        require(value.isNotEmpty() && value.toByteArray().size <= 64 * 1024) {
            "Введите ссылку размером до 64 КиБ"
        }

        val body = json(
            "action" to "add",
            "link" to value,
            "title" to title,
            "category" to category,
            "poster" to poster,
            "save_to_db" to save,
            "data" to data.takeIf { it.isNotBlank() },
        )
        return request("torrents", body) { it.torrent() }
    }

    /** The caller owns [input] and must close it after the call. */
    suspend fun upload(
        input: InputStream,
        title: String = "",
        category: String = "",
        poster: String = "",
        save: Boolean = true,
        data: String = "",
    ): Torrent {
        val file = withContext(Dispatchers.IO) {
            val source = input.source().buffer()
            require(!source.request(MAX_TORRENT_BYTES + 1)) {
                "Размер файла .torrent не должен превышать 8 МиБ"
            }
            require(!source.exhausted()) { "Файл .torrent пуст" }
            source.readByteString().toRequestBody("application/x-bittorrent".toMediaType())
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("save", save.toString())
            .addFormDataPart("title", title)
            .addFormDataPart("category", category)
            .addFormDataPart("poster", poster)
            .apply {
                if (data.isNotBlank()) {
                    addFormDataPart("data", data)
                }
            }
            .addFormDataPart("file", "upload.torrent", file)
            .build()

        return request("torrent/upload", body) { it.torrent() }
    }

    suspend fun edit(hash: String, title: String, category: String, poster: String) {
        require(isInfoHash(hash)) { "Некорректный хеш раздачи" }
        // Omitting data preserves the opaque metadata already in the server's library.
        val body = json(
            "action" to "set",
            "hash" to hash,
            "title" to title,
            "category" to category,
            "poster" to poster,
        )
        request("torrents", body) { Unit }
    }

    suspend fun magnet(hash: String): String = request("torrents", command("magnet", hash)) {
        val link = gson.fromJson(it.charStream(), JsonObject::class.java).get("magnet").asString
        require(link.startsWith("magnet:?"))
        link
    }

    suspend fun positions(hash: String): Map<Int, Long> {
        return request("viewed", command("list", hash)) { body ->
            gson.readArray(body.charStream()) { record ->
                val id = record.get("file_index").asInt
                val seconds = record.get("timecode")?.asDouble ?: 0.0
                if (id > 0 && seconds.isFinite() && seconds > 0.0) {
                    id to (seconds * 1000).toLong()
                } else {
                    null
                }
            }.toMap()
        }
    }

    suspend fun setPosition(hash: String, id: Int, seconds: Double) {
        require(isInfoHash(hash) && id > 0 && seconds.isFinite() && seconds >= 0)
        val body = json("action" to "set", "hash" to hash, "file_index" to id, "timecode" to seconds)
        request("viewed", body) { Unit }
    }

    suspend fun clearPositions(hash: String) {
        require(isInfoHash(hash))
        val body = json("action" to "rem", "hash" to hash, "file_index" to -1)
        request("viewed", body) { Unit }
    }

    suspend fun remove(hash: String) {
        request("torrents", command("rem", hash)) { Unit }
    }

    suspend fun drop(hash: String) {
        request("torrents", command("drop", hash)) { Unit }
    }

    suspend fun settings(): ServerSettings {
        val settings = request("settings", command("get")) { body ->
            val fields = gson.fromJson(body.charStream(), JsonObject::class.java)
            val values = gson.fromJson(fields, ServerSettings::class.java)
            require(values.cacheSize > 0 && values.connectionsLimit > 0)

            // Indexer keys and addresses belong to the server. Keep only the availability flag.
            val sources = fields.get("TorznabUrls")?.takeIf { it.isJsonArray }?.asJsonArray
            values.copy(
                hasTorznabSources = sources?.any {
                    !it.asJsonObject.get("Host")?.asString.isNullOrBlank()
                } == true,
            )
        }

        // Non-admin clients learn which indexes are enabled from /version.
        val (version, visible) = request("version") { body ->
            val info = gson.fromJson(body.charStream(), JsonObject::class.java)
            fun field(name: String) = info.get(name)?.takeUnless { it.isJsonNull }

            val account = settings.copy(role = field("role")?.asString)
            // Authenticated users and viewers can read settings but only an
            // anonymous LAN client can change the limited set without admin rights.
            val admin = account.admin && !account.settingsRestricted && field("admin")?.asBoolean != false
            val torznab = settings.enableTorznabSearch ?: field("torznab")?.asBoolean
            val remoteSource = !admin && torznab == true
            field("version")?.asString to account.copy(
                disableUpload = settings.disableUpload.takeIf { admin },
                smartStart = settings.smartStart.takeIf { admin },
                responsiveMode = settings.responsiveMode.takeIf { admin },
                enableRutorSearch = settings.enableRutorSearch ?: field("rutor")?.asBoolean,
                enableTorznabSearch = torznab,
                hasTorznabSources = settings.hasTorznabSources || remoteSource,
                readOnly = field("read_only")?.asBoolean ?: false,
                offline = field("offline")?.asBoolean ?: false,
                memoryMiB = field("memory_mib")?.asInt?.takeIf { it > 0 },
                fixedPeerPort = field("fixed_peer_port")?.asInt,
                tcpOnly = field("tcp_only")?.asBoolean ?: false,
            )
        }

        // After a downgrade, /settings can echo unknown fields left in the database.
        // Only probe conflicting reports. A development build can have an older version
        // number and still include SmartStart in its built-in defaults.
        if (visible.smartStart != null && version != null && isNewerVersion(version, "0.4.4")) {
            if (!hasSmartStartDefault()) return visible.copy(smartStart = null)
        }
        return visible
    }

    private suspend fun hasSmartStartDefault(): Boolean {
        return try {
            request("settings", command("defaults")) { body ->
                val value = gson.fromJson(body.charStream(), JsonObject::class.java).get("SmartStart")
                value != null && value.isJsonPrimitive && value.asJsonPrimitive.isBoolean
            }
        } catch (_: IOException) {
            false
        }
    }

    internal suspend fun serverLoad(): ServerLoad? = request("version") { body ->
        gson.fromJson(body.charStream(), JsonObject::class.java).serverLoad()
    }

    internal suspend fun saveAndReadSettings(previous: ServerSettings, draft: ServerSettings): ServerSettings {
        val patch = updateSettings(previous, draft)
        val saved = settings()
        // A successful HTTP response alone does not mean the server applied the edits.
        val actual = gson.toJsonTree(saved).asJsonObject
        if (patch.entrySet().any { (key, value) -> actual.get(key) != value }) {
            throw SettingsNotConfirmed()
        }
        return saved
    }

    internal suspend fun updateSettings(previous: ServerSettings, settings: ServerSettings): JsonObject {
        check(previous.canEditSettings)
        // Never replay stale values from the form over changes made in the web panel.
        // Gson omits nulls, so a field missing on an older server cannot be introduced.
        val original = gson.toJsonTree(previous).asJsonObject
        val patch = JsonObject()
        for ((key, value) in gson.toJsonTree(settings).asJsonObject.entrySet()) {
            if (!original.has(key) || original.get(key) == value) continue
            if (!previous.admin && key !in LAN_SETTINGS) continue
            patch.add(key, value)
        }
        if (patch.size() > 0) {
            val body = json("action" to "set", "sets" to patch)
            request("settings", body) { Unit }
        }
        return patch
    }

    suspend fun search(query: String, torznab: Boolean): List<SearchResult> {
        val text = query.trim()
        require(text.isNotEmpty() && text.toByteArray().size <= 1024) {
            "Укажите поисковый запрос длиной до 1024 байт"
        }

        val path = if (torznab) "torznab/search/" else "search/"
        return request(path, query = text) { body ->
            gson.readArray(body.charStream(), JsonObject::toSearchResult)
        }
    }

    suspend fun updateRutor() {
        request("rutor/update", json()) { Unit }
    }

    fun streamUrl(hash: String, file: TorrentFile): String {
        require(isInfoHash(hash)) { "Некорректный хеш раздачи" }
        require(file.id > 0) { "Некорректный номер файла" }

        val name = file.name.takeUnless { it.isBlank() || it == "." || it == ".." }
        return "$baseUrl/stream".toHttpUrl().newBuilder()
            .addPathSegment(name ?: "video")
            .addQueryParameter("link", hash)
            .addQueryParameter("index", file.id.toString())
            .addQueryParameter("play", null)
            .build()
            .toString()
    }

    private fun command(action: String, hash: String? = null): RequestBody {
        require(hash == null || isInfoHash(hash)) { "Некорректный хеш раздачи" }
        return json("action" to action, "hash" to hash)
    }

    private fun json(vararg fields: Pair<String, Any?>): RequestBody {
        return gson.toJson(mapOf(*fields)).toRequestBody("application/json".toMediaType())
    }

    private fun ResponseBody.torrent(): Torrent {
        return gson.fromJson(charStream(), JsonObject::class.java).toTorrent()
    }

    internal suspend fun <T> request(
        path: String,
        body: RequestBody? = null,
        query: String? = null,
        decode: (ResponseBody) -> T,
    ): T = suspendCancellableCoroutine { continuation ->
        val url = "$baseUrl/$path".toHttpUrl().newBuilder()
        if (query != null) {
            url.addQueryParameter("query", query)
        }
        val request = Request.Builder().url(url.build())
        if (login != null && path != "echo") {
            request.header("Authorization", login.authorization())
        }
        if (body != null) {
            request.post(body)
        }
        val http = if (query != null || path.startsWith("ffp/")) searchClient else client
        val call = http.newCall(request.build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use { it.parse(decode) }
                }
                continuation.resumeWith(result)
            }
        })
    }

    private fun <T> Response.parse(decode: (ResponseBody) -> T): T {
        if (!isSuccessful) {
            val details = if (code == 503) {
                try {
                    peekBody(ServerLimit.MAX_BYTES + 1L).bytes()
                } catch (_: IOException) {
                    null
                }
            } else {
                null
            }
            throw ApiException(code, details)
        }
        return try {
            decode(body ?: throw IOException("Пустой ответ CrabServer"))
        } catch (_: RuntimeException) {
            throw IOException("Некорректный ответ CrabServer")
        }
    }

    companion object {
        // Mirrors mask_admin_fields in CrabServer. Search flags from /version
        // are for display only and never belong in an anonymous LAN update.
        private val LAN_SETTINGS = setOf(
            "CacheSize", "ReaderReadAHead", "PreloadCache", "AdaptivePreload", "UseDisk",
            "TorrentDisconnectTimeout", "EnableIPv6", "DisableTCP", "DisableUTP",
            "DisableDHT", "DisablePEX", "DownloadRateLimit", "ConnectionsLimit",
            "EnableLPD", "LPDIPv6", "TrackTimecode", "MergeAllM3U", "ShowFSActiveTorr",
        )
        private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()
        private val client = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
        private val searchClient = client.newBuilder()
            .readTimeout(100, TimeUnit.SECONDS)
            .callTimeout(105, TimeUnit.SECONDS)
            .build()

        fun normalizeAddress(value: String): String {
            val address = value.trim()
            val url = address.toHttpUrlOrNull()
            require(
                url != null &&
                    address.startsWith("${url.scheme}://", ignoreCase = true) &&
                    address.none { it.isWhitespace() || it == '\\' || it.isISOControl() } &&
                    url.username.isEmpty() && url.password.isEmpty() &&
                    url.query == null && url.fragment == null
            ) {
                "Укажите адрес HTTP или HTTPS без логина, пароля и параметров"
            }
            return url.toString().trimEnd('/')
        }
    }
}
