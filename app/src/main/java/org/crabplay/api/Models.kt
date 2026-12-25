package org.crabplay.api

import com.google.gson.annotations.SerializedName
import java.io.Serializable
import kotlin.math.roundToLong

data class Torrent(
    val hash: String,
    val title: String = "",
    val name: String = "",
    val category: String = "",
    val poster: String = "",
    val data: String = "",
    val timestamp: Long = 0,
    val size: Long = 0,
    val stat: Int = 0,
    val saved: Boolean = false,
    val error: String? = null,
    val loadedSize: Long = 0,
    val preloadedBytes: Long = 0,
    val preloadSize: Long = 0,
    val downloadSpeed: Long = 0,
    val uploadSpeed: Long = 0,
    val totalPeers: Int = 0,
    val activePeers: Int = 0,
    val connectedSeeders: Int = 0,
    val files: List<TorrentFile> = emptyList(),
) {
    val displayTitle: String
        get() = title.ifBlank { name.ifBlank { hash } }
}

data class TorrentFile(
    val id: Int,
    val path: String,
    val length: Long,
) {
    val name: String
        get() = path.substringAfterLast('/')
}

data class SearchResult(
    val title: String,
    val category: String,
    val link: String,
    val size: String,
    val tracker: String,
    val seeds: Int,
)

// /settings masks administrator fields. A null value must stay out of subsequent patches.
data class ServerSettings(
    @SerializedName("CacheSize") val cacheSize: Long,
    @SerializedName("PreloadCache") val preloadCache: Int?,
    @SerializedName("UseDisk") val useDisk: Boolean?,
    @SerializedName("DisableUpload") val disableUpload: Boolean?,
    @SerializedName("DownloadRateLimit") val downloadRateLimit: Long?,
    @SerializedName("UploadRateLimit") val uploadRateLimit: Long?,
    @SerializedName("ConnectionsLimit") val connectionsLimit: Int,
    @SerializedName("TrackTimecode") val trackTimecode: Boolean?,
    @SerializedName("EnableRutorSearch") val enableRutorSearch: Boolean? = null,
    @SerializedName("EnableTorznabSearch") val enableTorznabSearch: Boolean? = null,
    @SerializedName("ReaderReadAHead") val readAhead: Int? = null,
    @SerializedName("AdaptivePreload") val adaptivePreload: Boolean? = null,
    @SerializedName("SmartStart") val smartStart: Boolean? = null,
    @SerializedName("TorrentDisconnectTimeout") val disconnectTimeout: Int? = null,
    @SerializedName("EnableIPv6") val enableIpv6: Boolean? = null,
    @SerializedName("DisableTCP") val disableTcp: Boolean? = null,
    @SerializedName("DisableUTP") val disableUtp: Boolean? = null,
    @SerializedName("DisableDHT") val disableDht: Boolean? = null,
    @SerializedName("DisablePEX") val disablePex: Boolean? = null,
    @SerializedName("EnableLPD") val enableLpd: Boolean? = null,
    @SerializedName("LPDIPv6") val lpdIpv6: Boolean? = null,
    @SerializedName("MergeAllM3U") val mergeAllM3u: Boolean? = null,
    @SerializedName("ShowFSActiveTorr") val activeFilesOnly: Boolean? = null,
    @SerializedName("RemoveCacheOnDrop") val removeCacheOnDrop: Boolean? = null,
    @SerializedName("ResponsiveMode") val responsiveMode: Boolean? = null,
    @SerializedName("PeersListenPort") val peersListenPort: Int? = null,
    @SerializedName("DisableUPNP") val disableUpnp: Boolean? = null,
    @SerializedName("ForceEncrypt") val forceEncrypt: Boolean? = null,
    @SerializedName("EnableWebTorrent") val enableWebTorrent: Boolean? = null,
    @SerializedName("RetrackersMode") val retrackersMode: Int? = null,
    @SerializedName("UseTrackerMirrors") val useTrackerMirrors: Boolean? = null,
    @SerializedName("RutorAutoUpdate") val rutorAutoUpdate: Boolean? = null,
    @Transient val hasTorznabSources: Boolean = false,
    @Transient val readOnly: Boolean = false,
    @Transient val role: String? = null,
    @Transient val offline: Boolean = false,
    @Transient val memoryMiB: Int? = null,
    @Transient val fixedPeerPort: Int? = null,
    @Transient val tcpOnly: Boolean = false,
) : Serializable {
    val admin: Boolean
        get() = disableUpload != null

    val settingsRestricted: Boolean
        get() = role != null && role != "admin"

    val canEditSettings: Boolean
        get() = !readOnly && !settingsRestricted

    // A user may update the library without managing the server. Stopping a
    // torrent does not write to the database, but still requires more than viewer access.
    val canStopTorrents: Boolean
        get() = role != "viewer"

    val canEditLibrary: Boolean
        get() = !readOnly && canStopTorrents

    val editablePeerPort: Boolean
        get() = admin && peersListenPort != null && fixedPeerPort == null && !offline && canEditSettings

    val invalidTransport: Boolean
        get() = disableTcp == true && disableUtp == true

    // The server cancels pending preloads for these changes but keeps open readers.
    internal fun resetsStreams(previous: ServerSettings): Boolean {
        return this != previous.copy(
            preloadCache = preloadCache,
            adaptivePreload = adaptivePreload,
            smartStart = smartStart,
            trackTimecode = trackTimecode,
            mergeAllM3u = mergeAllM3u,
            activeFilesOnly = activeFilesOnly,
            enableRutorSearch = enableRutorSearch,
            rutorAutoUpdate = rutorAutoUpdate,
            enableTorznabSearch = enableTorznabSearch,
        )
    }

    // These are upper bounds. The file length and piece layout can reduce both.
    internal fun videoPreload(memoryLimitMiB: Int? = memoryMiB): VideoPreload? {
        val percent = preloadCache ?: return null
        val capacity = if (useDisk == false && memoryLimitMiB != null) {
            minOf(cacheSize, memoryLimitMiB * MIB)
        } else {
            cacheSize
        }
        val target = capacity * percent / 100
        val external = if (adaptivePreload == true || smartStart == true) {
            minOf(target, 8 * MIB)
        } else {
            target
        }
        return VideoPreload(target, external)
    }
}

internal data class VideoPreload(val internalBytes: Long, val externalBytes: Long)

internal const val MIB = 1024L * 1024

// Use the ranges in CrabServer's Settings.validate. Zero disables the rate limit
// or asks the OS for a free listening port.
internal enum class ServerNumber(private val range: LongRange) {
    Cache((16L * 1024)..(32768 * MIB)),
    Preload(0L..100),
    ReadAhead(5L..100),
    Connections(1L..512),
    Rate(0L..4_194_303),
    Timeout(1L..86_400),
    Port(1024L..65_535);

    fun parse(input: String): Long? {
        val number = if (this == Cache) {
            val mib = input.replace(',', '.').toDoubleOrNull() ?: return null
            if (!mib.isFinite()) return null
            (mib * MIB).roundToLong()
        } else {
            input.toLongOrNull() ?: return null
        }
        return number.takeIf { it in range || (this == Port && it == 0L) }
    }
}
