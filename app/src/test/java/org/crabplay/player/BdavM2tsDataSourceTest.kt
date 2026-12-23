package org.crabplay.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BdavM2tsDataSourceTest {

    private class MemoryStream(private val data: ByteArray) {
        private var pos = 0
        private var remaining = 0

        fun open(position: Long, length: Long): Long {
            pos = position.toInt().coerceIn(0, data.size)
            val avail = data.size - pos
            remaining = if (length != BdavM2tsStream.LENGTH_UNSET) {
                minOf(length.toInt(), avail)
            } else {
                avail
            }
            return remaining.toLong()
        }

        fun read(dest: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) return BdavM2tsStream.END_OF_INPUT
            val take = minOf(length, remaining)
            System.arraycopy(data, pos, dest, offset, take)
            pos += take
            remaining -= take
            return take
        }
    }

    private fun buildBdavStream(packetCount: Int): Pair<ByteArray, ByteArray> {
        val raw = ByteArray(packetCount * 192)
        val expected188 = ByteArray(packetCount * 188)
        for (p in 0 until packetCount) {
            val rawOff = p * 192
            val tsOff = p * 188
            raw[rawOff] = 0x11
            raw[rawOff + 1] = 0x22
            raw[rawOff + 2] = 0x33
            raw[rawOff + 3] = (p and 0xFF).toByte()
            raw[rawOff + 4] = 0x47
            expected188[tsOff] = 0x47
            for (i in 1 until 188) {
                val b = ((p * 31 + i) and 0xFF).toByte()
                raw[rawOff + 4 + i] = b
                expected188[tsOff + i] = b
            }
        }
        return raw to expected188
    }

    @Test
    fun detectsBdav192VersusStandard188Ts() {
        val (bdav, ts188) = buildBdavStream(6)
        assertTrue(BdavM2tsStream.isBdav192Stream(bdav, bdav.size))
        assertFalse(BdavM2tsStream.isBdav192Stream(ts188, ts188.size))
        assertEquals(6L * 188L, BdavM2tsStream.mapRawLengthTo188(bdav.size.toLong()))
    }

    @Test
    fun strips4ByteHeadersSequentiallyAndAcrossSeeks() {
        val (raw, expected) = buildBdavStream(10)
        val mem = MemoryStream(raw)
        val stream = BdavM2tsStream(mem::open, mem::read)
        val key = "http://127.0.0.1:8090/stream/00001.m2ts"

        val length = stream.open(key, isM2tsCandidate = true, position = 0L, length = BdavM2tsStream.LENGTH_UNSET)
        assertEquals(expected.size.toLong(), length)

        val actual = ByteArray(expected.size)
        var filled = 0
        while (filled < actual.size) {
            val n = stream.read(actual, filled, minOf(137, actual.size - filled))
            assertTrue("Expected bytes before EOF at $filled", n > 0)
            filled += n
        }
        assertEquals(BdavM2tsStream.END_OF_INPUT, stream.read(ByteArray(16), 0, 16))
        assertArrayEquals(expected, actual)

        // Seek into the middle of packet 4 (offset 4*188 + 50)
        val seekOffset = 4L * 188L + 50L
        val seekLen = stream.open(key, isM2tsCandidate = true, position = seekOffset, length = BdavM2tsStream.LENGTH_UNSET)
        assertEquals(expected.size - seekOffset, seekLen)
        val tail = ByteArray(seekLen.toInt())
        var tailFilled = 0
        while (tailFilled < tail.size) {
            val n = stream.read(tail, tailFilled, tail.size - tailFilled)
            assertTrue(n > 0)
            tailFilled += n
        }
        assertArrayEquals(expected.copyOfRange(seekOffset.toInt(), expected.size), tail)
    }

    @Test
    fun passesStandard188ByteStreamThroughUntouchedEvenOnSeek() {
        val (_, ts188) = buildBdavStream(6)
        val mem = MemoryStream(ts188)
        val stream = BdavM2tsStream(mem::open, mem::read)
        val key = "http://127.0.0.1:8090/stream/channel.m2ts"

        assertEquals(
            ts188.size.toLong(),
            stream.open(key, isM2tsCandidate = true, position = 0L, length = BdavM2tsStream.LENGTH_UNSET),
        )
        val out = ByteArray(ts188.size)
        var off = 0
        while (off < out.size) {
            val n = stream.read(out, off, out.size - off)
            assertTrue(n > 0)
            off += n
        }
        assertArrayEquals(ts188, out)

        // Subsequent seek remembers this stream is standard 188-byte TS.
        val seekStart = 300L
        assertEquals(
            ts188.size - seekStart,
            stream.open(key, isM2tsCandidate = true, position = seekStart, length = BdavM2tsStream.LENGTH_UNSET),
        )
        val rest = ByteArray((ts188.size - seekStart).toInt())
        var readRest = 0
        while (readRest < rest.size) {
            val n = stream.read(rest, readRest, rest.size - readRest)
            assertTrue(n > 0)
            readRest += n
        }
        assertArrayEquals(ts188.copyOfRange(seekStart.toInt(), ts188.size), rest)
    }
}
