package org.crabplay.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Pure-JVM 192-byte BDAV -> 188-byte MPEG-TS stream adapter.
 * Transparently strips the 4-byte BDAV TP_extra_header from Blu-ray .m2ts/.mts streams while
 * mapping seek positions accurately and passing standard 188-byte TS streams through untouched.
 */
internal class BdavM2tsStream(
    private val openUpstream: (position: Long, length: Long) -> Long,
    private val readUpstream: (dest: ByteArray, offset: Int, length: Int) -> Int,
) {
    private var bdavMode = false
    private var lastDetectedKey: String? = null
    private var lastDetectedBdav: Boolean? = null
    private var virtualPos = 0L
    private var virtualEnd = LENGTH_UNSET
    private var packetCursor = 0
    private val rawPacket = ByteArray(BDAV_PACKET_SIZE)
    private var rawFilled = 0
    private var rawReadPos = 0
    private var probeBuffer: ByteArray? = null
    private var probeLength = 0
    private var probeOffset = 0

    fun reset() {
        bdavMode = false
        virtualPos = 0L
        virtualEnd = LENGTH_UNSET
        packetCursor = 0
        rawFilled = 0
        rawReadPos = 0
        probeBuffer = null
        probeLength = 0
        probeOffset = 0
    }

    fun open(streamKey: String, isM2tsCandidate: Boolean, position: Long, length: Long): Long {
        reset()
        if (!isM2tsCandidate) {
            bdavMode = false
            return openUpstream(position, length)
        }

        if (position == 0L) {
            val upstreamLen = openUpstream(0L, length)
            val probe = ByteArray(PROBE_BYTES)
            var total = 0
            while (total < probe.size) {
                val read = readUpstream(probe, total, probe.size - total)
                if (read == END_OF_INPUT) break
                total += read
            }
            if (isBdav192Stream(probe, total)) {
                bdavMode = true
                lastDetectedKey = streamKey
                lastDetectedBdav = true
                probeBuffer = probe
                probeLength = total
                probeOffset = 0
                virtualPos = 0L
                packetCursor = 0
                val mappedLen = mapRawLengthTo188(upstreamLen)
                virtualEnd = mappedLen
                return mappedLen
            } else {
                bdavMode = false
                lastDetectedKey = streamKey
                lastDetectedBdav = false
                probeBuffer = probe
                probeLength = total
                probeOffset = 0
                return upstreamLen
            }
        }

        if (lastDetectedKey == streamKey && lastDetectedBdav == false) {
            bdavMode = false
            return openUpstream(position, length)
        }

        bdavMode = true
        val packetIndex = position / TS_PACKET_SIZE
        val offsetInTs = (position % TS_PACKET_SIZE).toInt()
        val rawPosition = packetIndex * BDAV_PACKET_SIZE + BDAV_HEADER_SIZE + offsetInTs
        val rawLength = if (length != LENGTH_UNSET) {
            val end188 = position + length
            val endPackets = (end188 + TS_PACKET_SIZE - 1) / TS_PACKET_SIZE
            (endPackets * BDAV_PACKET_SIZE - rawPosition).coerceAtLeast(0L)
        } else {
            LENGTH_UNSET
        }

        val upstreamReturned = openUpstream(rawPosition, rawLength)
        virtualPos = position
        packetCursor = offsetInTs
        rawFilled = 0
        rawReadPos = 0

        if (length != LENGTH_UNSET) {
            virtualEnd = position + length
            return length
        }
        if (upstreamReturned == LENGTH_UNSET) {
            virtualEnd = LENGTH_UNSET
            return LENGTH_UNSET
        }
        val totalRawBytes = rawPosition + upstreamReturned
        val total188 = mapRawLengthTo188(totalRawBytes)
        val remaining = (total188 - position).coerceAtLeast(0L)
        virtualEnd = position + remaining
        return remaining
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!bdavMode) {
            val buffered = probeBuffer
            if (buffered != null && probeOffset < probeLength) {
                val copy = minOf(length, probeLength - probeOffset)
                System.arraycopy(buffered, probeOffset, buffer, offset, copy)
                probeOffset += copy
                if (probeOffset >= probeLength) probeBuffer = null
                return copy
            }
            return readUpstream(buffer, offset, length)
        }

        if (virtualEnd != LENGTH_UNSET && virtualPos >= virtualEnd) {
            return END_OF_INPUT
        }

        val maxWanted = if (virtualEnd != LENGTH_UNSET) {
            minOf(length.toLong(), virtualEnd - virtualPos).toInt()
        } else {
            length
        }
        if (maxWanted <= 0) return END_OF_INPUT

        var written = 0
        while (written < maxWanted) {
            val remainingInTsPacket = TS_PACKET_SIZE - packetCursor
            if (rawReadPos < rawFilled) {
                val available = minOf(rawFilled - rawReadPos, remainingInTsPacket, maxWanted - written)
                System.arraycopy(rawPacket, rawReadPos, buffer, offset + written, available)
                rawReadPos += available
                packetCursor += available
                written += available
                virtualPos += available
                if (packetCursor == TS_PACKET_SIZE) {
                    packetCursor = 0
                    if (!skipRawBytes(BDAV_HEADER_SIZE)) {
                        return if (written > 0) written else END_OF_INPUT
                    }
                }
                continue
            }

            if (virtualPos == 0L && packetCursor == 0 && rawFilled == 0) {
                if (!skipRawBytes(BDAV_HEADER_SIZE)) {
                    return END_OF_INPUT
                }
            }
            val want = minOf(remainingInTsPacket, rawPacket.size)
            val got = readRaw(rawPacket, 0, want)
            if (got == END_OF_INPUT) {
                return if (written > 0) written else END_OF_INPUT
            }
            rawFilled = got
            rawReadPos = 0
            if (written > 0) {
                val available = minOf(rawFilled, remainingInTsPacket, maxWanted - written)
                System.arraycopy(rawPacket, 0, buffer, offset + written, available)
                rawReadPos = available
                packetCursor += available
                written += available
                virtualPos += available
                if (packetCursor == TS_PACKET_SIZE) {
                    packetCursor = 0
                    skipRawBytes(BDAV_HEADER_SIZE)
                }
                break
            }
        }
        return written
    }

    private fun skipRawBytes(count: Int): Boolean {
        var remaining = count
        val scratch = ByteArray(count)
        while (remaining > 0) {
            val read = readRaw(scratch, 0, remaining)
            if (read == END_OF_INPUT) return false
            remaining -= read
        }
        return true
    }

    private fun readRaw(dest: ByteArray, offset: Int, length: Int): Int {
        val buffered = probeBuffer
        if (buffered != null && probeOffset < probeLength) {
            val copy = minOf(length, probeLength - probeOffset)
            System.arraycopy(buffered, probeOffset, dest, offset, copy)
            probeOffset += copy
            if (probeOffset >= probeLength) probeBuffer = null
            return copy
        }
        return readUpstream(dest, offset, length)
    }

    companion object {
        const val LENGTH_UNSET = -1L
        const val END_OF_INPUT = -1
        const val BDAV_HEADER_SIZE = 4
        const val TS_PACKET_SIZE = 188
        const val BDAV_PACKET_SIZE = BDAV_HEADER_SIZE + TS_PACKET_SIZE // 192
        const val TS_SYNC_BYTE: Byte = 0x47
        private const val PROBE_PACKETS = 5
        private const val PROBE_BYTES = BDAV_PACKET_SIZE * PROBE_PACKETS

        fun isBdav192Stream(data: ByteArray, length: Int): Boolean {
            if (length < BDAV_PACKET_SIZE * 3) return false
            var hits192 = 0
            var pos = BDAV_HEADER_SIZE
            while (pos < length && hits192 < PROBE_PACKETS) {
                if (data[pos] != TS_SYNC_BYTE) return false
                hits192++
                pos += BDAV_PACKET_SIZE
            }
            if (hits192 < 3) return false
            val looks188 = length >= TS_PACKET_SIZE * 3 &&
                data[0] == TS_SYNC_BYTE &&
                data[TS_PACKET_SIZE] == TS_SYNC_BYTE &&
                data[TS_PACKET_SIZE * 2] == TS_SYNC_BYTE
            return !looks188
        }

        fun mapRawLengthTo188(rawLength: Long): Long {
            if (rawLength == LENGTH_UNSET || rawLength < 0L) return LENGTH_UNSET
            val fullPackets = rawLength / BDAV_PACKET_SIZE
            val remainder = (rawLength % BDAV_PACKET_SIZE - BDAV_HEADER_SIZE).coerceAtLeast(0L)
            return fullPackets * TS_PACKET_SIZE + minOf(remainder, TS_PACKET_SIZE.toLong())
        }
    }
}

@OptIn(UnstableApi::class)
internal class BdavM2tsDataSource(
    private val upstream: DataSource,
) : DataSource {

    private var activeSpec: DataSpec? = null
    private val stream = BdavM2tsStream(
        openUpstream = { pos, len ->
            val base = requireNotNull(activeSpec)
            val spec = if (pos == base.position && len == base.length) {
                base
            } else {
                base.buildUpon().setPosition(pos).setLength(len).build()
            }
            upstream.open(spec)
        },
        readUpstream = { dest, off, len ->
            upstream.read(dest, off, len)
        },
    )

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        activeSpec = dataSpec
        val uri = dataSpec.uri
        return stream.open(
            streamKey = uri.toString(),
            isM2tsCandidate = isM2tsCandidate(uri),
            position = dataSpec.position,
            length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) BdavM2tsStream.LENGTH_UNSET else dataSpec.length,
        )
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        stream.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        activeSpec = null
        stream.reset()
        upstream.close()
    }

    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            BdavM2tsDataSource(upstreamFactory.createDataSource())
    }

    companion object {
        internal fun isM2tsCandidate(uri: Uri): Boolean {
            val path = uri.path.orEmpty().lowercase()
            return path.endsWith(".m2ts") || path.endsWith(".mts") || uri.scheme == "crabdisc-m2ts"
        }
    }
}
