package org.crabplay.player.disc

import java.io.Closeable
import java.io.EOFException
import java.io.IOException

internal interface RandomAccessBytes : Closeable {
    val length: Long

    @Throws(IOException::class)
    fun read(offset: Long, size: Int, dest: ByteArray): Int
}

internal data class ByteExtent(
    val offset: Long,
    val length: Long,
)

internal data class VirtualFileEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val extents: List<ByteExtent>,
)

/**
 * Read-only virtual filesystem for Blu-ray ISO (UDF 2.50 with Metadata Partition) and
 * DVD ISO (UDF 1.02 / ISO 9660) images accessed over seekable byte ranges (such as HTTP Range).
 */
internal interface DiscImageFs {
    val filesystemType: String

    @Throws(IOException::class)
    fun listDirectory(path: String): List<VirtualFileEntry>

    @Throws(IOException::class)
    fun findFile(path: String): VirtualFileEntry? {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val parentPath = parts.dropLast(1).joinToString("/")
        val targetName = parts.last()
        return listDirectory(parentPath).firstOrNull { it.name.equals(targetName, ignoreCase = true) }
    }

    @Throws(IOException::class)
    fun readBytes(file: VirtualFileEntry, maxBytes: Int = 8 * 1024 * 1024): ByteArray {
        val total = minOf(file.size, maxBytes.toLong()).coerceAtLeast(0L).toInt()
        val out = ByteArray(total)
        var written = 0
        for (extent in file.extents) {
            if (written >= total) break
            val take = minOf(extent.length, (total - written).toLong()).toInt()
            var pos = 0
            while (pos < take) {
                val got = readExtentBytes(extent.offset + pos, take - pos, out, written)
                if (got <= 0) throw EOFException("Unexpected EOF reading ${file.name}")
                pos += got
                written += got
            }
        }
        return if (written == total) out else out.copyOf(written)
    }

    @Throws(IOException::class)
    fun readExtentBytes(offset: Long, size: Int, dest: ByteArray, destOffset: Int): Int

    companion object {
        @Throws(IOException::class)
        fun open(source: RandomAccessBytes): DiscImageFs {
            UdfFs.tryOpen(source)?.let { return it }
            Iso9660Fs.tryOpen(source)?.let { return it }
            throw IOException("Unsupported disc image format (neither UDF nor ISO 9660)")
        }
    }
}

private fun RandomAccessBytes.readFully(offset: Long, size: Int): ByteArray {
    val buf = ByteArray(size)
    var filled = 0
    while (filled < size) {
        val chunk = ByteArray(size - filled)
        val n = read(offset + filled, chunk.size, chunk)
        if (n <= 0) throw EOFException("Incomplete read at offset $offset ($filled/$size)")
        System.arraycopy(chunk, 0, buf, filled, n)
        filled += n
    }
    return buf
}

private fun ByteArray.u16LE(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.u32LE(offset: Int): Long =
    (this[offset].toLong() and 0xFFL) or
        ((this[offset + 1].toLong() and 0xFFL) shl 8) or
        ((this[offset + 2].toLong() and 0xFFL) shl 16) or
        ((this[offset + 3].toLong() and 0xFFL) shl 24)

private fun ByteArray.u64LE(offset: Int): Long =
    u32LE(offset) or (u32LE(offset + 4) shl 32)

/**
 * ECMA-167 / UDF 1.02–2.50 read-only filesystem implementation.
 * Supports Type 1 physical partitions and Type 2 Metadata Partitions (Blu-ray UDF 2.50).
 */
private class UdfFs private constructor(
    private val source: RandomAccessBytes,
    private val blockSize: Int,
    private val physicalPartitions: Map<Int, PartitionInfo>,
    private val partitionMapToNumber: List<Int>,
    private val metadataPartitionIndex: Int?,
    private val metadataExtents: List<ByteExtent>,
    private val rootIcb: LongAd,
) : DiscImageFs {

    override val filesystemType: String =
        if (metadataPartitionIndex != null) "UDF 2.50" else "UDF"

    private data class PartitionInfo(val startSector: Long, val lengthSectors: Long)
    private data class LongAd(val length: Int, val block: Long, val partitionRef: Int)
    private data class FileNode(
        val isDirectory: Boolean,
        val size: Long,
        val inlineData: ByteArray?,
        val extents: List<ByteExtent>,
    )

    private val dirCache = HashMap<String, List<VirtualFileEntry>>()

    override fun readExtentBytes(offset: Long, size: Int, dest: ByteArray, destOffset: Int): Int {
        val tmp = ByteArray(size)
        val n = source.read(offset, size, tmp)
        if (n > 0) System.arraycopy(tmp, 0, dest, destOffset, n)
        return n
    }

    override fun listDirectory(path: String): List<VirtualFileEntry> {
        val key = path.trim('/').lowercase()
        dirCache[key]?.let { return it }

        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        var currentIcb = rootIcb
        for (segment in segments) {
            val entries = readDirEntries(currentIcb)
            val match = entries.firstOrNull { it.name.equals(segment, ignoreCase = true) }
                ?: return emptyList()
            if (!match.isDirectory) return emptyList()
            currentIcb = match.icb
        }

        val rawEntries = readDirEntries(currentIcb)
        val result = rawEntries.map { fid ->
            val node = readFileNode(fid.icb)
            VirtualFileEntry(
                name = fid.name,
                isDirectory = node.isDirectory,
                size = node.size,
                extents = node.extents,
            )
        }
        dirCache[key] = result
        return result
    }

    private data class FidEntry(val name: String, val isDirectory: Boolean, val icb: LongAd)

    private fun readDirEntries(icb: LongAd): List<FidEntry> {
        val node = readFileNode(icb)
        if (!node.isDirectory) return emptyList()
        val data = node.inlineData ?: readNodeData(node)
        val entries = mutableListOf<FidEntry>()
        var pos = 0
        while (pos + 38 <= data.size) {
            val tag = data.u16LE(pos)
            if (tag != TAG_FID) break
            val characteristics = data[pos + 18].toInt() and 0xFF
            val idLength = data[pos + 19].toInt() and 0xFF
            val icbLen = data.u32LE(pos + 20).toInt() and 0x3FFFFFFF
            val icbBlock = data.u32LE(pos + 24)
            val icbPart = data.u16LE(pos + 28)
            val impUseLen = data.u16LE(pos + 36)
            val nameOffset = pos + 38 + impUseLen
            val recordLen = ((38 + impUseLen + idLength + 3) / 4) * 4
            if (recordLen <= 0 || nameOffset + idLength > data.size) break

            val isDeleted = (characteristics and 0x04) != 0
            val isParent = (characteristics and 0x08) != 0
            val isDir = (characteristics and 0x02) != 0
            if (!isDeleted && !isParent && idLength > 0) {
                val name = decodeOstaUnicode(data, nameOffset, idLength)
                if (name.isNotEmpty()) {
                    entries += FidEntry(name, isDir, LongAd(icbLen, icbBlock, icbPart))
                }
            }
            pos += recordLen
        }
        return entries
    }

    private fun readNodeData(node: FileNode): ByteArray {
        val size = node.size.coerceAtMost(8L * 1024 * 1024).toInt()
        val out = ByteArray(size)
        var written = 0
        for (extent in node.extents) {
            if (written >= size) break
            val take = minOf(extent.length, (size - written).toLong()).toInt()
            val bytes = source.readFully(extent.offset, take)
            System.arraycopy(bytes, 0, out, written, take)
            written += take
        }
        return out
    }

    private fun readFileNode(icb: LongAd): FileNode {
        val blockBytes = readLogicalBlock(icb.partitionRef, icb.block, maxOf(icb.length, blockSize))
        val tag = blockBytes.u16LE(0)
        val fileType = blockBytes[16 + 11].toInt() and 0xFF // icbTag.fileType
        val flags = blockBytes.u16LE(16 + 18) // icbTag.flags
        val adType = flags and 0x07
        val isDirectory = fileType == 4

        val infoLength: Long
        val eaLength: Int
        val adLength: Int
        val adOffset: Int
        when (tag) {
            TAG_FE -> {
                infoLength = blockBytes.u64LE(56)
                eaLength = blockBytes.u32LE(168).toInt()
                adLength = blockBytes.u32LE(172).toInt()
                adOffset = 176 + eaLength
            }
            TAG_EFE -> {
                infoLength = blockBytes.u64LE(56)
                eaLength = blockBytes.u32LE(208).toInt()
                adLength = blockBytes.u32LE(212).toInt()
                adOffset = 216 + eaLength
            }
            else -> throw IOException("Unexpected UDF ICB tag $tag at block ${icb.block}")
        }

        if (adType == 3) {
            val safeEnd = (adOffset + adLength).coerceAtMost(blockBytes.size)
            val inline = if (adOffset in 0..safeEnd) blockBytes.copyOfRange(adOffset, safeEnd) else ByteArray(0)
            return FileNode(isDirectory, infoLength, inline, emptyList())
        }

        val extents = mutableListOf<ByteExtent>()
        parseAllocationDescriptors(
            data = blockBytes,
            startOffset = adOffset,
            length = adLength,
            adType = adType,
            defaultPartitionRef = icb.partitionRef,
            out = extents,
        )
        return FileNode(isDirectory, infoLength, null, coalesceExtents(extents, infoLength))
    }

    private fun parseAllocationDescriptors(
        data: ByteArray,
        startOffset: Int,
        length: Int,
        adType: Int,
        defaultPartitionRef: Int,
        out: MutableList<ByteExtent>,
        depth: Int = 0,
    ) {
        if (depth > 8) return
        val end = (startOffset + length).coerceAtMost(data.size)
        var pos = startOffset
        when (adType) {
            0 -> { // short_ad (8 bytes)
                while (pos + 8 <= end) {
                    val rawLen = data.u32LE(pos)
                    val extentType = ((rawLen ushr 30) and 0x03L).toInt()
                    val extentLen = rawLen and 0x3FFFFFFFL
                    val logicalBlock = data.u32LE(pos + 4)
                    pos += 8
                    if (extentLen == 0L) break
                    when (extentType) {
                        0 -> resolveLogicalExtent(defaultPartitionRef, logicalBlock, extentLen, out)
                        3 -> { // Continuation Allocation Extent Descriptor (Tag 258)
                            val aed = readLogicalBlock(defaultPartitionRef, logicalBlock, extentLen.toInt())
                            if (aed.size >= 24 && aed.u16LE(0) == TAG_AED) {
                                val nextLen = aed.u32LE(20).toInt()
                                parseAllocationDescriptors(aed, 24, nextLen, adType, defaultPartitionRef, out, depth + 1)
                            }
                        }
                    }
                }
            }
            1 -> { // long_ad (16 bytes)
                while (pos + 16 <= end) {
                    val rawLen = data.u32LE(pos)
                    val extentType = ((rawLen ushr 30) and 0x03L).toInt()
                    val extentLen = rawLen and 0x3FFFFFFFL
                    val logicalBlock = data.u32LE(pos + 4)
                    val partRef = data.u16LE(pos + 8)
                    pos += 16
                    if (extentLen == 0L) break
                    when (extentType) {
                        0 -> resolveLogicalExtent(partRef, logicalBlock, extentLen, out)
                        3 -> {
                            val aed = readLogicalBlock(partRef, logicalBlock, extentLen.toInt())
                            if (aed.size >= 24 && aed.u16LE(0) == TAG_AED) {
                                val nextLen = aed.u32LE(20).toInt()
                                parseAllocationDescriptors(aed, 24, nextLen, adType, partRef, out, depth + 1)
                            }
                        }
                    }
                }
            }
            2 -> { // ext_ad (20 bytes)
                while (pos + 20 <= end) {
                    val rawLen = data.u32LE(pos)
                    val extentType = ((rawLen ushr 30) and 0x03L).toInt()
                    val infoLen = data.u32LE(pos + 8) and 0x3FFFFFFFL
                    val logicalBlock = data.u32LE(pos + 12)
                    val partRef = data.u16LE(pos + 16)
                    pos += 20
                    if (infoLen == 0L) break
                    if (extentType == 0) {
                        resolveLogicalExtent(partRef, logicalBlock, infoLen, out)
                    }
                }
            }
        }
    }

    private fun resolveLogicalExtent(
        partitionRef: Int,
        logicalBlock: Long,
        byteLength: Long,
        out: MutableList<ByteExtent>,
    ) {
        if (metadataPartitionIndex != null && partitionRef == metadataPartitionIndex) {
            var remaining = byteLength
            var virtualOffset = logicalBlock * blockSize
            var cursor = 0L
            for (metaExt in metadataExtents) {
                val metaEnd = cursor + metaExt.length
                if (virtualOffset < metaEnd) {
                    val delta = (virtualOffset - cursor).coerceAtLeast(0L)
                    val avail = metaExt.length - delta
                    val take = minOf(remaining, avail)
                    out += ByteExtent(metaExt.offset + delta, take)
                    remaining -= take
                    virtualOffset += take
                    if (remaining <= 0L) break
                }
                cursor = metaEnd
            }
            return
        }
        val partNum = partitionMapToNumber.getOrNull(partitionRef)
            ?: physicalPartitions.keys.firstOrNull()
            ?: return
        val info = physicalPartitions[partNum] ?: return
        val physicalOffset = (info.startSector + logicalBlock) * blockSize
        out += ByteExtent(physicalOffset, byteLength)
    }

    private fun readLogicalBlock(partitionRef: Int, block: Long, size: Int): ByteArray {
        val extents = mutableListOf<ByteExtent>()
        resolveLogicalExtent(partitionRef, block, size.toLong(), extents)
        if (extents.isEmpty()) throw IOException("Cannot map UDF block $block in partition $partitionRef")
        val out = ByteArray(size)
        var written = 0
        for (ext in extents) {
            if (written >= size) break
            val take = minOf(ext.length, (size - written).toLong()).toInt()
            val chunk = source.readFully(ext.offset, take)
            System.arraycopy(chunk, 0, out, written, take)
            written += take
        }
        return out
    }

    companion object {
        private const val SECTOR_SIZE = 2048
        private const val TAG_AVDP = 2
        private const val TAG_PD = 5
        private const val TAG_LVD = 6
        private const val TAG_TD = 8
        private const val TAG_FSD = 256
        private const val TAG_FID = 257
        private const val TAG_AED = 258
        private const val TAG_FE = 261
        private const val TAG_EFE = 266

        fun tryOpen(source: RandomAccessBytes): UdfFs? {
            if (source.length < 257L * SECTOR_SIZE) return null
            val totalSectors = source.length / SECTOR_SIZE
            val candidates = listOf(256L, totalSectors - 257L, totalSectors - 1L, 512L)
                .filter { it in 0 until totalSectors }
                .distinct()

            var avdp: ByteArray? = null
            for (sector in candidates) {
                val data = runCatching { source.readFully(sector * SECTOR_SIZE, SECTOR_SIZE) }.getOrNull()
                    ?: continue
                if (data.u16LE(0) == TAG_AVDP && verifyDescriptorTagChecksum(data)) {
                    avdp = data
                    break
                }
            }
            if (avdp == null) return null

            val mvdsLength = avdp.u32LE(16).toInt().coerceAtMost(512 * 1024)
            val mvdsLocation = avdp.u32LE(20)
            if (mvdsLength < SECTOR_SIZE) return null
            val mvds = source.readFully(mvdsLocation * SECTOR_SIZE, mvdsLength)

            val physicalPartitions = LinkedHashMap<Int, PartitionInfo>()
            var blockSize = SECTOR_SIZE
            var fsdAd: LongAd? = null
            val partitionMaps = mutableListOf<Int>()
            var metadataPartitionIdx: Int? = null
            var metadataFileBlock: Long? = null
            var metadataPartNum: Int? = null

            var pos = 0
            while (pos + SECTOR_SIZE <= mvds.size) {
                val tag = mvds.u16LE(pos)
                if (tag == TAG_TD || tag == 0) break
                when (tag) {
                    TAG_PD -> {
                        val partNum = mvds.u16LE(pos + 22)
                        val startLoc = mvds.u32LE(pos + 188)
                        val partLen = mvds.u32LE(pos + 192)
                        physicalPartitions[partNum] = PartitionInfo(startLoc, partLen)
                    }
                    TAG_LVD -> {
                        blockSize = mvds.u32LE(pos + 212).toInt().takeIf { it in 512..65536 } ?: SECTOR_SIZE
                        val fsdLen = mvds.u32LE(pos + 248).toInt() and 0x3FFFFFFF
                        val fsdBlock = mvds.u32LE(pos + 252)
                        val fsdPart = mvds.u16LE(pos + 256)
                        fsdAd = LongAd(fsdLen, fsdBlock, fsdPart)

                        val mapTableLen = mvds.u32LE(pos + 264).toInt()
                        val mapCount = mvds.u32LE(pos + 268).toInt()
                        var mapOff = pos + 440
                        val mapEnd = (pos + 440 + mapTableLen).coerceAtMost(pos + SECTOR_SIZE)
                        var idx = 0
                        while (idx < mapCount && mapOff + 2 <= mapEnd) {
                            val mapType = mvds[mapOff].toInt() and 0xFF
                            val mapLen = mvds[mapOff + 1].toInt() and 0xFF
                            if (mapLen <= 0 || mapOff + mapLen > mapEnd) break
                            if (mapType == 1 && mapLen >= 6) {
                                val partNum = mvds.u16LE(mapOff + 4)
                                partitionMaps += partNum
                            } else if (mapType == 2 && mapLen >= 64) {
                                val ident = String(mvds, mapOff + 5, 23, Charsets.US_ASCII)
                                val partNum = mvds.u16LE(mapOff + 38)
                                partitionMaps += partNum
                                if (ident.startsWith("*UDF Metadata Partition")) {
                                    metadataPartitionIdx = idx
                                    metadataPartNum = partNum
                                    metadataFileBlock = mvds.u32LE(mapOff + 40)
                                }
                            } else {
                                partitionMaps += 0
                            }
                            mapOff += mapLen
                            idx++
                        }
                    }
                }
                pos += SECTOR_SIZE
            }

            if (physicalPartitions.isEmpty() || fsdAd == null) return null

            // Resolve Metadata Partition extents if UDF 2.50 metadata partition is present.
            val metaExtents = mutableListOf<ByteExtent>()
            if (metadataPartitionIdx != null && metadataFileBlock != null && metadataPartNum != null) {
                val basePart = physicalPartitions[metadataPartNum] ?: return null
                val metaPhysicalOffset = (basePart.startSector + metadataFileBlock) * blockSize
                val metaFe = source.readFully(metaPhysicalOffset, blockSize)
                val tempFs = UdfFs(
                    source = source,
                    blockSize = blockSize,
                    physicalPartitions = physicalPartitions,
                    partitionMapToNumber = partitionMaps,
                    metadataPartitionIndex = null,
                    metadataExtents = emptyList(),
                    rootIcb = LongAd(0, 0, 0),
                )
                val basePartRef = partitionMaps.indexOfFirst { it == metadataPartNum }.coerceAtLeast(0)
                val metaNode = tempFs.parseFeDirect(metaFe, basePartRef)
                metaExtents.addAll(metaNode.extents)
            }

            // Read File Set Descriptor to get root directory ICB.
            val bootstrap = UdfFs(
                source = source,
                blockSize = blockSize,
                physicalPartitions = physicalPartitions,
                partitionMapToNumber = partitionMaps,
                metadataPartitionIndex = metadataPartitionIdx,
                metadataExtents = metaExtents,
                rootIcb = LongAd(0, 0, 0),
            )
            val fsd = bootstrap.readLogicalBlock(fsdAd.partitionRef, fsdAd.block, maxOf(fsdAd.length, blockSize))
            if (fsd.u16LE(0) != TAG_FSD) return null
            val rootLen = fsd.u32LE(400).toInt() and 0x3FFFFFFF
            val rootBlock = fsd.u32LE(404)
            val rootPart = fsd.u16LE(408)
            return UdfFs(
                source = source,
                blockSize = blockSize,
                physicalPartitions = physicalPartitions,
                partitionMapToNumber = partitionMaps,
                metadataPartitionIndex = metadataPartitionIdx,
                metadataExtents = metaExtents,
                rootIcb = LongAd(rootLen, rootBlock, rootPart),
            )
        }

        private fun verifyDescriptorTagChecksum(sector: ByteArray): Boolean {
            if (sector.size < 16) return false
            var sum = 0
            for (i in 0 until 16) {
                if (i == 4) continue
                sum += sector[i].toInt() and 0xFF
            }
            return (sum and 0xFF) == (sector[4].toInt() and 0xFF)
        }

        internal fun decodeOstaUnicode(data: ByteArray, offset: Int, length: Int): String {
            if (length <= 0) return ""
            val compressionId = data[offset].toInt() and 0xFF
            return when (compressionId) {
                8 -> String(data, offset + 1, length - 1, Charsets.ISO_8859_1)
                16 -> String(data, offset + 1, length - 1, Charsets.UTF_16BE)
                else -> String(data, offset, length, Charsets.ISO_8859_1)
            }.trimEnd('\u0000')
        }

        private fun coalesceExtents(raw: List<ByteExtent>, infoLength: Long): List<ByteExtent> {
            if (raw.isEmpty()) return emptyList()
            val merged = mutableListOf<ByteExtent>()
            var remaining = infoLength
            for (ext in raw) {
                if (remaining <= 0L) break
                val take = minOf(ext.length, remaining)
                if (take <= 0L) continue
                val last = merged.lastOrNull()
                if (last != null && last.offset + last.length == ext.offset) {
                    merged[merged.lastIndex] = ByteExtent(last.offset, last.length + take)
                } else {
                    merged += ByteExtent(ext.offset, take)
                }
                remaining -= take
            }
            return merged
        }
    }

    private fun parseFeDirect(blockBytes: ByteArray, partitionRef: Int): FileNode {
        val tag = blockBytes.u16LE(0)
        val flags = blockBytes.u16LE(16 + 18)
        val adType = flags and 0x07
        val infoLength: Long
        val eaLength: Int
        val adLength: Int
        val adOffset: Int
        when (tag) {
            TAG_FE -> {
                infoLength = blockBytes.u64LE(56)
                eaLength = blockBytes.u32LE(168).toInt()
                adLength = blockBytes.u32LE(172).toInt()
                adOffset = 176 + eaLength
            }
            TAG_EFE -> {
                infoLength = blockBytes.u64LE(56)
                eaLength = blockBytes.u32LE(208).toInt()
                adLength = blockBytes.u32LE(212).toInt()
                adOffset = 216 + eaLength
            }
            else -> throw IOException("Expected UDF FE/EFE for Metadata File, got tag $tag")
        }
        val extents = mutableListOf<ByteExtent>()
        parseAllocationDescriptors(blockBytes, adOffset, adLength, adType, partitionRef, extents)
        return FileNode(false, infoLength, null, coalesceExtents(extents, infoLength))
    }
}

/**
 * ISO 9660 read-only filesystem implementation (fallback for DVD ISOs without UDF).
 */
private class Iso9660Fs private constructor(
    private val source: RandomAccessBytes,
    private val blockSize: Int,
    private val rootExtentSector: Long,
    private val rootDataLength: Int,
) : DiscImageFs {

    override val filesystemType: String = "ISO 9660"

    override fun readExtentBytes(offset: Long, size: Int, dest: ByteArray, destOffset: Int): Int {
        val tmp = ByteArray(size)
        val n = source.read(offset, size, tmp)
        if (n > 0) System.arraycopy(tmp, 0, dest, destOffset, n)
        return n
    }

    override fun listDirectory(path: String): List<VirtualFileEntry> {
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        var sector = rootExtentSector
        var dataLen = rootDataLength
        for (segment in segments) {
            val entries = readDirectory(sector, dataLen)
            val match = entries.firstOrNull { it.name.equals(segment, ignoreCase = true) && it.isDirectory }
                ?: return emptyList()
            sector = match.extents.first().offset / blockSize
            dataLen = match.size.toInt()
        }
        return readDirectory(sector, dataLen)
    }

    private fun readDirectory(extentSector: Long, dataLength: Int): List<VirtualFileEntry> {
        val capped = dataLength.coerceIn(0, 4 * 1024 * 1024)
        val bytes = source.readFully(extentSector * blockSize, capped)
        val result = mutableListOf<VirtualFileEntry>()
        var pos = 0
        while (pos < bytes.size) {
            val recordLen = bytes[pos].toInt() and 0xFF
            if (recordLen == 0) {
                // Skip zero-padding to next 2048-byte sector boundary.
                val nextSector = ((pos / blockSize) + 1) * blockSize
                if (nextSector <= pos || nextSector >= bytes.size) break
                pos = nextSector
                continue
            }
            if (pos + recordLen > bytes.size || recordLen < 34) break
            val loc = bytes.u32LE(pos + 2)
            val size = bytes.u32LE(pos + 10)
            val flags = bytes[pos + 25].toInt() and 0xFF
            val idLen = bytes[pos + 32].toInt() and 0xFF
            if (idLen > 0 && pos + 33 + idLen <= bytes.size) {
                val firstByte = bytes[pos + 33].toInt() and 0xFF
                if (!(idLen == 1 && (firstByte == 0 || firstByte == 1))) {
                    val rawName = String(bytes, pos + 33, idLen, Charsets.ISO_8859_1)
                    val cleanName = rawName.substringBefore(';').trimEnd('.')
                    if (cleanName.isNotEmpty()) {
                        result += VirtualFileEntry(
                            name = cleanName,
                            isDirectory = (flags and 0x02) != 0,
                            size = size,
                            extents = listOf(ByteExtent(loc * blockSize, size)),
                        )
                    }
                }
            }
            pos += recordLen
        }
        return result
    }

    companion object {
        private const val SECTOR_SIZE = 2048

        fun tryOpen(source: RandomAccessBytes): Iso9660Fs? {
            if (source.length < 17L * SECTOR_SIZE) return null
            val pvd = runCatching { source.readFully(16L * SECTOR_SIZE, SECTOR_SIZE) }.getOrNull()
                ?: return null
            if (pvd[0].toInt() != 1) return null
            val magic = String(pvd, 1, 5, Charsets.US_ASCII)
            if (magic != "CD001") return null
            val blockSize = pvd.u16LE(128).takeIf { it in 512..65536 } ?: SECTOR_SIZE
            val rootSector = pvd.u32LE(156 + 2)
            val rootSize = pvd.u32LE(156 + 10).toInt()
            if (rootSize <= 0) return null
            return Iso9660Fs(source, blockSize, rootSector, rootSize)
        }
    }
}
