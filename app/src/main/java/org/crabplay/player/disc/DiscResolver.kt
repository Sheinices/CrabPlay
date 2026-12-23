package org.crabplay.player.disc

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.crabplay.api.CrabApi
import org.crabplay.api.TorrentFile
import org.crabplay.player.RangeReader
import java.io.IOException

internal enum class DiscKind(val badge: String) {
    BDMV("BDMV"),
    BLURAY_ISO("BD ISO"),
    VIDEO_TS("VIDEO_TS"),
    DVD_ISO("DVD ISO"),
}

internal data class DiscClip(
    val uri: Uri,
    val isM2ts: Boolean,
    val durationMs: Long = 0L,
    val clipStartMs: Long = 0L,
    val clipEndMs: Long = 0L,
    val virtualSegments: List<VirtualSegment>? = null,
)

internal data class DiscTitle(
    val id: String,
    val label: String,
    val durationMs: Long,
    val chapters: List<PlayerChapter>,
    val clips: List<DiscClip>,
)

internal data class ResolvedDisc(
    val kind: DiscKind,
    val titles: List<DiscTitle>,
    val segmentMap: Map<Uri, List<VirtualSegment>>,
)

/**
 * Resolves Blu-ray BDMV folders, DVD VIDEO_TS folders, Blu-ray ISO images, and DVD ISO images
 * into playable Media3 clip sequences, chapters, and virtual extent maps over CrabServer HTTP.
 */
internal object DiscResolver {

    suspend fun resolveIso(
        client: CrabApi,
        isoUrl: String,
        isoLength: Long,
    ): ResolvedDisc = withContext(Dispatchers.IO) {
        RangeReader(client, isoUrl, isoLength).use { reader ->
            val fs = DiscImageFs.open(RangeReaderBytes(reader, isoLength))
            val rootEntries = fs.listDirectory("")
            val hasBdmv = rootEntries.any { it.isDirectory && it.name.equals("BDMV", ignoreCase = true) }
            val hasVideoTs = rootEntries.any { it.isDirectory && it.name.equals("VIDEO_TS", ignoreCase = true) }

            when {
                hasBdmv -> resolveBlurayIso(fs, isoUrl, isoLength)
                hasVideoTs -> resolveDvdIso(fs, isoUrl, isoLength)
                else -> throw IOException("ISO image contains neither BDMV nor VIDEO_TS")
            }
        }
    }

    private fun resolveBlurayIso(
        fs: DiscImageFs,
        isoUrl: String,
        isoLength: Long,
    ): ResolvedDisc {
        val streamFiles = fs.listDirectory("BDMV/STREAM")
            .filter { !it.isDirectory && it.name.endsWith(".m2ts", ignoreCase = true) }
            .associateBy { it.name.uppercase() }

        val playlistFiles = fs.listDirectory("BDMV/PLAYLIST")
            .filter { !it.isDirectory && it.name.endsWith(".mpls", ignoreCase = true) }
            .sortedBy { it.name }

        val segmentMap = LinkedHashMap<Uri, List<VirtualSegment>>()
        val parsed = mutableListOf<MplsPlaylist>()
        for (entry in playlistFiles.take(80)) {
            val bytes = runCatching { fs.readBytes(entry, maxBytes = 1024 * 1024) }.getOrNull() ?: continue
            val mpls = MplsParser.parse(entry.name, bytes) ?: continue
            if (mpls.items.all { it.streamFileName.uppercase() in streamFiles }) {
                parsed += mpls
            }
        }

        val ranked = rankPlaylists(parsed)
        val titles = mutableListOf<DiscTitle>()
        for ((idx, mpls) in ranked.withIndex()) {
            val clips = mpls.items.mapIndexedNotNull { clipIdx, item ->
                val entry = streamFiles[item.streamFileName.uppercase()] ?: return@mapIndexedNotNull null
                val uri = "crabdisc-m2ts://iso/bdmv/${mpls.fileName}/$clipIdx/${entry.name}".toUri()
                segmentMap[uri] = entry.extents.map { ext ->
                    VirtualSegment(isoUrl, isoLength, ext.offset, ext.length)
                }
                DiscClip(
                    uri = uri,
                    isM2ts = true,
                    durationMs = item.durationMs,
                    clipStartMs = 0L,
                    clipEndMs = 0L,
                    virtualSegments = segmentMap[uri],
                )
            }
            if (clips.isNotEmpty()) {
                titles += DiscTitle(
                    id = mpls.fileName,
                    label = "Title ${idx + 1} (${mpls.fileName.substringBeforeLast('.')})",
                    durationMs = mpls.totalDurationMs,
                    chapters = mpls.chapters,
                    clips = clips,
                )
            }
        }

        // Fallback if no valid MPLS playlists were found: expose largest .m2ts files directly.
        if (titles.isEmpty()) {
            val largest = streamFiles.values.sortedByDescending { it.size }.take(10)
            for ((idx, entry) in largest.withIndex()) {
                val uri = "crabdisc-m2ts://iso/stream/${entry.name}".toUri()
                segmentMap[uri] = entry.extents.map { ext ->
                    VirtualSegment(isoUrl, isoLength, ext.offset, ext.length)
                }
                titles += DiscTitle(
                    id = entry.name,
                    label = "Stream ${idx + 1} (${entry.name})",
                    durationMs = 0L,
                    chapters = emptyList(),
                    clips = listOf(DiscClip(uri = uri, isM2ts = true, virtualSegments = segmentMap[uri])),
                )
            }
        }
        if (titles.isEmpty()) throw IOException("No playable Blu-ray streams found in ISO")
        return ResolvedDisc(DiscKind.BLURAY_ISO, titles, segmentMap)
    }

    private fun resolveDvdIso(
        fs: DiscImageFs,
        isoUrl: String,
        isoLength: Long,
    ): ResolvedDisc {
        val entries = fs.listDirectory("VIDEO_TS").filter { !it.isDirectory }
        val byName = entries.associateBy { it.name.uppercase() }
        val vtsGroups = groupDvdVobs(entries.map { it.name })
        val segmentMap = LinkedHashMap<Uri, List<VirtualSegment>>()
        val titles = mutableListOf<DiscTitle>()

        for ((vtsNum, vobNames) in vtsGroups) {
            val ifoName = "VTS_%02d_0.IFO".format(vtsNum)
            val ifoInfo = byName[ifoName]?.let { entry ->
                runCatching { fs.readBytes(entry, maxBytes = 512 * 1024) }.getOrNull()
                    ?.let { DvdIfoParser.parseVtsIfo(vtsNum, it) }
            }
            val segments = vobNames.flatMap { name ->
                val vob = byName[name.uppercase()] ?: return@flatMap emptyList()
                vob.extents.map { ext -> VirtualSegment(isoUrl, isoLength, ext.offset, ext.length) }
            }
            if (segments.isEmpty()) continue
            val uri = "crabdisc-vob://iso/video_ts/VTS_%02d.vob".format(vtsNum).toUri()
            segmentMap[uri] = segments
            val mainPgc = ifoInfo?.mainPgc
            titles += DiscTitle(
                id = "VTS_%02d".format(vtsNum),
                label = "Title %02d (VTS_%02d)".format(vtsNum, vtsNum),
                durationMs = mainPgc?.durationMs ?: 0L,
                chapters = mainPgc?.chapters.orEmpty(),
                clips = listOf(DiscClip(uri = uri, isM2ts = false, virtualSegments = segments)),
            )
        }
        if (titles.isEmpty()) throw IOException("No playable DVD titles found in ISO")
        val sorted = titles.sortedWith(
            compareByDescending<DiscTitle> { it.durationMs }
                .thenByDescending { title -> title.clips.sumOf { c -> c.virtualSegments?.sumOf { it.length } ?: 0L } },
        )
        return ResolvedDisc(DiscKind.DVD_ISO, sorted, segmentMap)
    }

    suspend fun resolveBdmvFolder(
        client: CrabApi,
        hash: String,
        files: List<TorrentFile>,
        rootPrefix: String,
    ): ResolvedDisc = withContext(Dispatchers.IO) {
        val streamByName = files.filter { file ->
            val rel = relativeTo(file.path, rootPrefix)
            rel.startsWith("BDMV/STREAM/", ignoreCase = true) && rel.endsWith(".m2ts", ignoreCase = true)
        }.associateBy { it.name.uppercase() }

        val playlistFiles = files.filter { file ->
            val rel = relativeTo(file.path, rootPrefix)
            rel.startsWith("BDMV/PLAYLIST/", ignoreCase = true) && rel.endsWith(".mpls", ignoreCase = true)
        }.sortedBy { it.name }

        val parsed = mutableListOf<MplsPlaylist>()
        for (file in playlistFiles.take(40)) {
            if (file.length <= 0L || file.length > 2 * 1024 * 1024) continue
            val bytes = runCatching {
                val url = client.streamUrl(hash, file)
                RangeReader(client, url, file.length).use { r ->
                    val out = ByteArray(file.length.toInt())
                    val n = r.read(0L, out.size, out)
                    if (n > 0) out.copyOf(n) else null
                }
            }.getOrNull() ?: continue
            val mpls = MplsParser.parse(file.name, bytes) ?: continue
            if (mpls.items.all { it.streamFileName.uppercase() in streamByName }) {
                parsed += mpls
            }
        }

        val ranked = rankPlaylists(parsed)
        val titles = mutableListOf<DiscTitle>()
        for ((idx, mpls) in ranked.withIndex()) {
            val clips = mpls.items.mapNotNull { item ->
                val file = streamByName[item.streamFileName.uppercase()] ?: return@mapNotNull null
                DiscClip(
                    uri = client.streamUrl(hash, file).toUri(),
                    isM2ts = true,
                    durationMs = item.durationMs,
                )
            }
            if (clips.isNotEmpty()) {
                titles += DiscTitle(
                    id = mpls.fileName,
                    label = "Title ${idx + 1} (${mpls.fileName.substringBeforeLast('.')})",
                    durationMs = mpls.totalDurationMs,
                    chapters = mpls.chapters,
                    clips = clips,
                )
            }
        }
        if (titles.isEmpty()) {
            val largest = streamByName.values.sortedByDescending { it.length }.take(10)
            for ((idx, file) in largest.withIndex()) {
                titles += DiscTitle(
                    id = file.name,
                    label = "Stream ${idx + 1} (${file.name})",
                    durationMs = 0L,
                    chapters = emptyList(),
                    clips = listOf(DiscClip(uri = client.streamUrl(hash, file).toUri(), isM2ts = true)),
                )
            }
        }
        if (titles.isEmpty()) throw IOException("No playable BDMV streams found")
        ResolvedDisc(DiscKind.BDMV, titles, emptyMap())
    }

    suspend fun resolveVideoTsFolder(
        client: CrabApi,
        hash: String,
        files: List<TorrentFile>,
        rootPrefix: String,
    ): ResolvedDisc = withContext(Dispatchers.IO) {
        val videoTsFiles = files.filter { file ->
            val rel = relativeTo(file.path, rootPrefix)
            rel.startsWith("VIDEO_TS/", ignoreCase = true)
        }
        val byName = videoTsFiles.associateBy { it.name.uppercase() }
        val vtsGroups = groupDvdVobs(videoTsFiles.map { it.name })
        val segmentMap = LinkedHashMap<Uri, List<VirtualSegment>>()
        val titles = mutableListOf<DiscTitle>()

        for ((vtsNum, vobNames) in vtsGroups) {
            val ifoName = "VTS_%02d_0.IFO".format(vtsNum)
            val ifoFile = byName[ifoName]
            val ifoInfo = if (ifoFile != null && ifoFile.length in 1..(512 * 1024)) {
                runCatching {
                    val url = client.streamUrl(hash, ifoFile)
                    RangeReader(client, url, ifoFile.length).use { r ->
                        val out = ByteArray(ifoFile.length.toInt())
                        val n = r.read(0L, out.size, out)
                        if (n > 0) DvdIfoParser.parseVtsIfo(vtsNum, out.copyOf(n)) else null
                    }
                }.getOrNull()
            } else {
                null
            }

            val segments = vobNames.mapNotNull { name ->
                val vob = byName[name.uppercase()] ?: return@mapNotNull null
                if (vob.length <= 0L) return@mapNotNull null
                VirtualSegment(
                    url = client.streamUrl(hash, vob),
                    fileLength = vob.length,
                    startOffset = 0L,
                    length = vob.length,
                )
            }
            if (segments.isEmpty()) continue
            val uri = "crabdisc-vob://folder/$hash/VTS_%02d.vob".format(vtsNum).toUri()
            segmentMap[uri] = segments
            val mainPgc = ifoInfo?.mainPgc
            titles += DiscTitle(
                id = "VTS_%02d".format(vtsNum),
                label = "Title %02d (VTS_%02d)".format(vtsNum, vtsNum),
                durationMs = mainPgc?.durationMs ?: 0L,
                chapters = mainPgc?.chapters.orEmpty(),
                clips = listOf(DiscClip(uri = uri, isM2ts = false, virtualSegments = segments)),
            )
        }
        if (titles.isEmpty()) throw IOException("No playable VIDEO_TS titles found")
        val sorted = titles.sortedWith(
            compareByDescending<DiscTitle> { it.durationMs }
                .thenByDescending { title -> title.clips.sumOf { c -> c.virtualSegments?.sumOf { it.length } ?: 0L } },
        )
        ResolvedDisc(DiscKind.VIDEO_TS, sorted, segmentMap)
    }

    internal fun rankPlaylists(playlists: List<MplsPlaylist>): List<MplsPlaylist> {
        if (playlists.isEmpty()) return emptyList()
        // Deduplicate playlists with identical ordered clip sequences, keeping the one with most chapters.
        val deduped = playlists
            .groupBy { pl -> pl.items.map { "${it.clipName}:${it.inTimeMs}:${it.outTimeMs}" } }
            .values
            .map { group -> group.maxBy { it.chapters.size } }
            .sortedByDescending { it.totalDurationMs }
        val substantial = deduped.filter { it.totalDurationMs >= 30_000L }
        return (substantial.ifEmpty { deduped }).take(20)
    }

    private val VOB_REGEX = Regex("^VTS_(\\d{2})_([1-9])\\.VOB$", RegexOption.IGNORE_CASE)

    internal fun groupDvdVobs(fileNames: List<String>): Map<Int, List<String>> {
        val grouped = LinkedHashMap<Int, MutableList<Pair<Int, String>>>()
        for (name in fileNames) {
            val match = VOB_REGEX.matchEntire(name) ?: continue
            val vts = match.groupValues[1].toInt()
            val part = match.groupValues[2].toInt()
            grouped.getOrPut(vts) { mutableListOf() } += part to name
        }
        return grouped.entries.sortedBy { it.key }.associate { (vts, list) ->
            vts to list.sortedBy { it.first }.map { it.second }
        }
    }

    private fun relativeTo(path: String, rootPrefix: String): String {
        val norm = path.trimStart('/')
        if (rootPrefix.isEmpty()) return norm
        val prefix = rootPrefix.trim('/') + "/"
        return if (norm.startsWith(prefix, ignoreCase = true)) norm.substring(prefix.length) else norm
    }
}
