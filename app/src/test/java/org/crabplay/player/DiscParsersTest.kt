package org.crabplay.player.disc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DiscParsersTest {

    private class MemoryBytes(private val data: ByteArray) : RandomAccessBytes {
        override val length: Long get() = data.size.toLong()
        override fun read(offset: Long, size: Int, dest: ByteArray): Int {
            if (offset >= data.size) return 0
            val count = minOf(size, (data.size - offset).toInt())
            System.arraycopy(data, offset.toInt(), dest, 0, count)
            return count
        }
        override fun close() = Unit
    }

    @Test
    fun parsesMplsMultiClipPlaylistAndChapters() {
        val buf = ByteBuffer.allocate(256).order(ByteOrder.BIG_ENDIAN)
        buf.put("MPLS0200".toByteArray(Charsets.US_ASCII))
        val playListStart = 40
        val markStart = 120
        buf.putInt(playListStart)
        buf.putInt(markStart)

        // PlayList section at offset 40
        buf.position(playListStart)
        buf.putInt(76) // length
        buf.putShort(0) // reserved
        buf.putShort(2) // 2 play items
        buf.putShort(0) // subpaths

        // PlayItem 0: 00001.m2ts, 10s -> 70s (60s duration)
        buf.putShort(24)
        buf.put("00001".toByteArray(Charsets.US_ASCII))
        buf.put("M2TS".toByteArray(Charsets.US_ASCII))
        buf.put(ByteArray(3)) // reserved/flags
        buf.putInt(10_000 * 45)
        buf.putInt(70_000 * 45)
        buf.put(ByteArray(4))

        // PlayItem 1: 00002.m2ts, 0s -> 45s (45s duration)
        buf.putShort(24)
        buf.put("00002".toByteArray(Charsets.US_ASCII))
        buf.put("M2TS".toByteArray(Charsets.US_ASCII))
        buf.put(ByteArray(3))
        buf.putInt(0)
        buf.putInt(45_000 * 45)
        buf.put(ByteArray(4))

        // PlayListMark section at offset 120
        buf.position(markStart)
        buf.putInt(30) // length
        buf.putShort(2) // 2 marks

        // Mark 1: Entry mark on PlayItem 0 at 10s (absolute 0ms)
        buf.put(0) // mark_id
        buf.put(1) // entry mark
        buf.putShort(0) // ref PlayItem 0
        buf.putInt(10_000 * 45)
        buf.putShort(0)
        buf.putInt(0)

        // Mark 2: Entry mark on PlayItem 1 at 15s (absolute 60_000 + 15_000 = 75_000ms)
        buf.put(1)
        buf.put(1)
        buf.putShort(1)
        buf.putInt(15_000 * 45)
        buf.putShort(0)
        buf.putInt(0)

        val playlist = MplsParser.parse("00800.mpls", buf.array())
        assertNotNull(playlist)
        requireNotNull(playlist)
        assertEquals(2, playlist.items.size)
        assertEquals("00001.m2ts", playlist.items[0].streamFileName)
        assertEquals(60_000L, playlist.items[0].durationMs)
        assertEquals("00002.m2ts", playlist.items[1].streamFileName)
        assertEquals(45_000L, playlist.items[1].durationMs)
        assertEquals(105_000L, playlist.totalDurationMs)
        assertEquals(2, playlist.chapters.size)
        assertEquals(0L, playlist.chapters[0].positionMs)
        assertEquals(75_000L, playlist.chapters[1].positionMs)
    }

    @Test
    fun parsesDvdVtsIfoLanguagesPgcDurationAndChapters() {
        val data = ByteArray(4096)
        "DVDVIDEO-VTS".toByteArray(Charsets.US_ASCII).copyInto(data, 0)
        // 2 audio tracks: en, ru
        data[0x203] = 2
        "en".toByteArray(Charsets.US_ASCII).copyInto(data, 0x204 + 2)
        "ru".toByteArray(Charsets.US_ASCII).copyInto(data, 0x204 + 8 + 2)
        // 1 subtitle track: ru
        data[0x255] = 1
        "ru".toByteArray(Charsets.US_ASCII).copyInto(data, 0x256 + 2)

        // VTS_PGCIT at sector 1 (offset 2048)
        data[0xCF] = 1
        val pgcit = 2048
        data[pgcit + 1] = 1 // 1 PGC
        // SRP0 -> relative offset 16
        data[pgcit + 8 + 7] = 16

        val pgc = pgcit + 16
        data[pgc + 2] = 2 // 2 programs (chapters)
        data[pgc + 3] = 2 // 2 cells
        // BCD total duration: 01:23:45 at 25fps (0x40)
        data[pgc + 4] = 0x01
        data[pgc + 5] = 0x23
        data[pgc + 6] = 0x45
        data[pgc + 7] = 0x40

        // Program map at relative offset 0xEC, Cell playback at 0xF0
        data[pgc + 0xE7] = 0xEC.toByte()
        data[pgc + 0xE9] = 0xF0.toByte()
        data[pgc + 0xEC] = 1 // chapter 1 starts at cell 1
        data[pgc + 0xED] = 2 // chapter 2 starts at cell 2

        // Cell 1 duration: 00:10:00 (600s)
        val cell1 = pgc + 0xF0
        data[cell1 + 4] = 0x00
        data[cell1 + 5] = 0x10
        data[cell1 + 6] = 0x00
        data[cell1 + 7] = 0x40

        // Cell 2 duration: 01:13:45
        val cell2 = cell1 + 24
        data[cell2 + 4] = 0x01
        data[cell2 + 5] = 0x13
        data[cell2 + 6] = 0x45
        data[cell2 + 7] = 0x40

        val info = DvdIfoParser.parseVtsIfo(1, data)
        assertNotNull(info)
        requireNotNull(info)
        assertEquals(listOf("en", "ru"), info.audioLanguages)
        assertEquals(listOf("ru"), info.subtitleLanguages)
        assertEquals(1, info.pgcs.size)
        val main = info.mainPgc!!
        assertEquals((3600 + 23 * 60 + 45) * 1000L, main.durationMs)
        assertEquals(2, main.chapters.size)
        assertEquals(0L, main.chapters[0].positionMs)
        assertEquals(600_000L, main.chapters[1].positionMs)
    }

    @Test
    fun readsIso9660VideoTsStructureAndPayload() {
        val sectorSize = 2048
        val image = ByteArray(25 * sectorSize)

        fun writeDirRecord(
            buf: ByteArray,
            offset: Int,
            sector: Int,
            size: Int,
            flags: Int,
            name: String,
        ): Int {
            val idBytes = name.toByteArray(Charsets.ISO_8859_1)
            val recLen = 33 + idBytes.size + if (idBytes.size % 2 == 0) 1 else 0
            buf[offset] = recLen.toByte()
            putLe32(buf, offset + 2, sector)
            putLe32(buf, offset + 10, size)
            buf[offset + 25] = flags.toByte()
            buf[offset + 32] = idBytes.size.toByte()
            idBytes.copyInto(buf, offset + 33)
            return recLen
        }

        // Primary Volume Descriptor at sector 16
        val pvd = 16 * sectorSize
        image[pvd] = 1
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 1)
        image[pvd + 128] = (sectorSize and 0xFF).toByte()
        image[pvd + 129] = ((sectorSize ushr 8) and 0xFF).toByte()
        // Root directory record at PVD + 156 -> sector 18, size 2048
        image[pvd + 156] = 34
        putLe32(image, pvd + 156 + 2, 18)
        putLe32(image, pvd + 156 + 10, sectorSize)
        image[pvd + 156 + 25] = 0x02

        // Sector 18: Root directory containing VIDEO_TS -> sector 19
        writeDirRecord(image, 18 * sectorSize, 19, sectorSize, 0x02, "VIDEO_TS")

        // Sector 19: VIDEO_TS containing VTS_01_1.VOB;1 -> sector 20, payload "DVDVOBDATA"
        val payload = "DVDVOBDATA".toByteArray(Charsets.US_ASCII)
        writeDirRecord(image, 19 * sectorSize, 20, payload.size, 0x00, "VTS_01_1.VOB;1")
        payload.copyInto(image, 20 * sectorSize)

        val fs = DiscImageFs.open(MemoryBytes(image))
        assertEquals("ISO 9660", fs.filesystemType)
        val entry = fs.findFile("VIDEO_TS/VTS_01_1.VOB")
        assertNotNull(entry)
        assertArrayEquals(payload, fs.readBytes(entry!!))
    }

    @Test
    fun readsUdf250BlurayMetadataPartitionAndFileData() {
        val sectorSize = 2048
        val image = ByteArray(280 * sectorSize)

        fun writeUdfTag(buf: ByteArray, off: Int, tagId: Int) {
            buf[off] = (tagId and 0xFF).toByte()
            buf[off + 1] = ((tagId ushr 8) and 0xFF).toByte()
            var sum = 0
            for (i in 0 until 16) {
                if (i == 4) continue
                sum += buf[off + i].toInt() and 0xFF
            }
            buf[off + 4] = (sum and 0xFF).toByte()
        }

        fun writeFid(buf: ByteArray, off: Int, name: String, isDir: Boolean, icbBlock: Int, icbPart: Int): Int {
            val idBytes = byteArrayOf(8) + name.toByteArray(Charsets.ISO_8859_1)
            writeUdfTag(buf, off, 257)
            buf[off + 18] = if (isDir) 0x02 else 0x00
            buf[off + 19] = idBytes.size.toByte()
            putLe32(buf, off + 20, sectorSize)
            putLe32(buf, off + 24, icbBlock)
            buf[off + 28] = (icbPart and 0xFF).toByte()
            idBytes.copyInto(buf, off + 38)
            return ((38 + idBytes.size + 3) / 4) * 4
        }

        fun writeEfe(buf: ByteArray, off: Int, isDir: Boolean, size: Int, shortAdBlock: Int, shortAdLen: Int) {
            writeUdfTag(buf, off, 266)
            buf[off + 16 + 11] = if (isDir) 4 else 5
            buf[off + 16 + 18] = 0 // short_ad
            putLe32(buf, off + 56, size)
            putLe32(buf, off + 212, 8) // adLength = 1 short_ad
            putLe32(buf, off + 216, shortAdLen)
            putLe32(buf, off + 220, shortAdBlock)
        }

        // AVDP at sector 256 -> MVDS at sector 32, length 3 sectors
        val avdp = 256 * sectorSize
        putLe32(image, avdp + 16, 3 * sectorSize)
        putLe32(image, avdp + 20, 32)
        writeUdfTag(image, avdp, 2)

        // MVDS Sector 32: Partition Descriptor (partNum = 0, startSector = 64, length = 150)
        val pd = 32 * sectorSize
        putLe32(image, pd + 188, 64)
        putLe32(image, pd + 192, 150)
        writeUdfTag(image, pd, 5)

        // MVDS Sector 33: Logical Volume Descriptor with Type 1 map (idx 0) + Type 2 UDF Metadata map (idx 1)
        val lvd = 33 * sectorSize
        putLe32(image, lvd + 212, sectorSize)
        // FSD at partitionRef 1 (metadata partition), logical block 0
        putLe32(image, lvd + 248, sectorSize)
        putLe32(image, lvd + 252, 0)
        lvd.let { image[it + 256] = 1 }
        putLe32(image, lvd + 264, 70) // mapTableLen = 6 + 64
        putLe32(image, lvd + 268, 2) // 2 maps
        // Map 0: Type 1 physical partition 0
        image[lvd + 440] = 1
        image[lvd + 441] = 6
        // Map 1: Type 2 *UDF Metadata Partition (metadata file FE at physical block 0 of partition 0)
        val m2 = lvd + 446
        image[m2] = 2
        image[m2 + 1] = 64
        "*UDF Metadata Partition".toByteArray(Charsets.US_ASCII).copyInto(image, m2 + 5)
        putLe32(image, m2 + 40, 0) // metadataFileLocation = block 0
        writeUdfTag(image, lvd, 6)

        // Physical partition 0 starts at sector 64.
        // Block 0 (sector 64): Metadata File EFE -> points to physical blocks 1..8 (8 sectors of metadata!)
        writeEfe(image, 64 * sectorSize, isDir = false, size = 8 * sectorSize, shortAdBlock = 1, shortAdLen = 8 * sectorSize)

        // Metadata Partition logical block 0 == physical sector 65: File Set Descriptor (Tag 256)
        // Root ICB at metadata block 1 (partitionRef 1)
        val fsd = 65 * sectorSize
        putLe32(image, fsd + 400, sectorSize)
        putLe32(image, fsd + 404, 1)
        image[fsd + 408] = 1
        writeUdfTag(image, fsd, 256)

        // Metadata block 1 (sector 66): Root dir EFE -> dir data in metadata block 2
        val rootDirData = 67 * sectorSize
        val fidLen = writeFid(image, rootDirData, "BDMV", isDir = true, icbBlock = 3, icbPart = 1)
        writeEfe(image, 66 * sectorSize, isDir = true, size = fidLen, shortAdBlock = 2, shortAdLen = fidLen)

        // Metadata block 3 (sector 68): BDMV dir EFE -> dir data in metadata block 4 (contains index.bdmv)
        val bdmvDirData = 69 * sectorSize
        val payload = "INDX0200TEST".toByteArray(Charsets.US_ASCII)
        val fid2Len = writeFid(image, bdmvDirData, "index.bdmv", isDir = false, icbBlock = 5, icbPart = 1)
        writeEfe(image, 68 * sectorSize, isDir = true, size = fid2Len, shortAdBlock = 4, shortAdLen = fid2Len)

        // Metadata block 5 (sector 70): index.bdmv EFE -> long_ad pointing to physical partition 0, block 20 (sector 84)
        val feOff = 70 * sectorSize
        writeUdfTag(image, feOff, 266)
        image[feOff + 16 + 11] = 5
        image[feOff + 16 + 18] = 1 // long_ad
        putLe32(image, feOff + 56, payload.size)
        putLe32(image, feOff + 212, 16)
        putLe32(image, feOff + 216, payload.size)
        putLe32(image, feOff + 220, 20) // logical block 20
        image[feOff + 224] = 0 // physical partition map 0
        payload.copyInto(image, (64 + 20) * sectorSize)

        val fs = DiscImageFs.open(MemoryBytes(image))
        assertEquals("UDF 2.50", fs.filesystemType)
        val entry = fs.findFile("BDMV/index.bdmv")
        assertNotNull(entry)
        assertArrayEquals(payload, fs.readBytes(entry!!))
    }

    @Test
    fun groupsDvdVobPartsInOrderExcludingMenus() {
        val grouped = DiscResolver.groupDvdVobs(
            listOf("VIDEO_TS.VOB", "VTS_01_0.VOB", "VTS_01_2.VOB", "VTS_01_1.VOB", "VTS_02_1.VOB"),
        )
        assertEquals(
            mapOf(
                1 to listOf("VTS_01_1.VOB", "VTS_01_2.VOB"),
                2 to listOf("VTS_02_1.VOB"),
            ),
            grouped,
        )
    }

    private fun putLe32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
