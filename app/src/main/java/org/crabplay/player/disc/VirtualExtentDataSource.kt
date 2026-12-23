package org.crabplay.player.disc

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import org.crabplay.api.CrabApi
import org.crabplay.player.RangeReader
import java.io.IOException

internal data class VirtualSegment(
    val url: String,
    val fileLength: Long,
    val startOffset: Long,
    val length: Long,
)

/**
 * Presents a sequence of byte ranges across one or more HTTP files (e.g. extents inside a
 * Blu-ray/DVD ISO image or sequential DVD VTS_01_1..N.VOB files) as a single seekable Media3
 * DataSource with authenticated RangeReader requests and TransferListener reporting.
 */
@OptIn(UnstableApi::class)
internal class VirtualExtentDataSource(
    private val client: CrabApi,
    private val segmentResolver: (Uri) -> List<VirtualSegment>?,
    private val fallback: DataSource,
) : BaseDataSource(/* isNetwork = */ true) {

    private var usingFallback = false
    private var activeUri: Uri? = null
    private var segments: List<VirtualSegment> = emptyList()
    private var segmentStarts: LongArray = LongArray(0)
    private var totalLength = 0L
    private var position = 0L
    private var remaining = 0L
    private var activeSegmentIndex = -1
    private var activeReader: RangeReader? = null

    override fun open(dataSpec: DataSpec): Long {
        val resolved = segmentResolver(dataSpec.uri)
        if (resolved == null) {
            usingFallback = true
            return fallback.open(dataSpec)
        }
        usingFallback = false
        transferInitializing(dataSpec)
        activeUri = dataSpec.uri
        segments = resolved
        segmentStarts = LongArray(resolved.size)
        var acc = 0L
        for (i in resolved.indices) {
            segmentStarts[i] = acc
            acc += resolved[i].length
        }
        totalLength = acc

        if (dataSpec.position < 0 || dataSpec.position > totalLength) {
            throw IOException("Seek offset ${dataSpec.position} outside virtual stream ($totalLength)")
        }
        position = dataSpec.position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, totalLength - position)
        } else {
            totalLength - position
        }
        closeActiveReader()
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (usingFallback) return fallback.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining <= 0L || position >= totalLength) return C.RESULT_END_OF_INPUT

        val segIdx = findSegmentIndex(position)
        if (segIdx < 0) return C.RESULT_END_OF_INPUT
        val segment = segments[segIdx]
        val offsetInSegment = position - segmentStarts[segIdx]
        val availInSegment = segment.length - offsetInSegment
        val toRead = minOf(length.toLong(), remaining, availInSegment).toInt()
        if (toRead <= 0) return C.RESULT_END_OF_INPUT

        val reader = ensureReader(segIdx, segment)
        val temp = if (offset == 0 && buffer.size == toRead) buffer else ByteArray(toRead)
        val count = reader.read(segment.startOffset + offsetInSegment, toRead, temp)
        if (count <= 0) return C.RESULT_END_OF_INPUT
        if (temp !== buffer) {
            System.arraycopy(temp, 0, buffer, offset, count)
        }
        position += count
        remaining -= count
        bytesTransferred(count)
        return count
    }

    private fun findSegmentIndex(pos: Long): Int {
        var low = 0
        var high = segments.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val start = segmentStarts[mid]
            val end = start + segments[mid].length
            when {
                pos < start -> high = mid - 1
                pos >= end -> low = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    private fun ensureReader(segIdx: Int, segment: VirtualSegment): RangeReader {
        val current = activeReader
        if (current != null && activeSegmentIndex == segIdx) return current
        closeActiveReader()
        val created = RangeReader(client, segment.url, segment.fileLength)
        activeReader = created
        activeSegmentIndex = segIdx
        return created
    }

    private fun closeActiveReader() {
        activeReader?.close()
        activeReader = null
        activeSegmentIndex = -1
    }

    override fun getUri(): Uri? = if (usingFallback) fallback.uri else activeUri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (usingFallback) fallback.responseHeaders else emptyMap()

    override fun close() {
        if (usingFallback) {
            usingFallback = false
            fallback.close()
            return
        }
        closeActiveReader()
        if (activeUri != null) {
            activeUri = null
            transferEnded()
        }
    }

    class Factory(
        private val client: CrabApi,
        private val segmentResolver: (Uri) -> List<VirtualSegment>?,
        private val fallbackFactory: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            val fallback = fallbackFactory.createDataSource()
            return VirtualExtentDataSource(client, segmentResolver, fallback)
        }
    }
}

internal class RangeReaderBytes(
    private val reader: RangeReader,
    override val length: Long,
) : RandomAccessBytes {
    override fun read(offset: Long, size: Int, dest: ByteArray): Int =
        reader.read(offset, size, dest)

    override fun close() = reader.close()
}
