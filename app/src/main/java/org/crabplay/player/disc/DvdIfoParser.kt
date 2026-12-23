package org.crabplay.player.disc

internal data class DvdPgcInfo(
    val pgcNumber: Int,
    val durationMs: Long,
    val chapters: List<PlayerChapter>,
    val paletteArgb: IntArray,
)

internal data class DvdVtsInfo(
    val titleSetNumber: Int,
    val pgcs: List<DvdPgcInfo>,
    val audioLanguages: List<String>,
    val subtitleLanguages: List<String>,
) {
    val mainPgc: DvdPgcInfo? get() = pgcs.maxByOrNull { it.durationMs }
}

/**
 * Binary parser for DVD-Video VTS_XX_0.IFO files (VIDEO_TS).
 * Extracts Program Chains (PGCs), BCD durations, chapter timestamps, audio/subtitle languages,
 * and 16-color YCbCr -> ARGB VobSub CLUT palettes.
 */
internal object DvdIfoParser {
    private const val SECTOR_SIZE = 2048

    fun parseVtsIfo(titleSetNumber: Int, data: ByteArray): DvdVtsInfo? {
        if (data.size < 0x300) return null
        val magic = String(data, 0, 12, Charsets.US_ASCII)
        if (magic != "DVDVIDEO-VTS") return null

        val audioCount = data.u16BE(0x202).coerceIn(0, 8)
        val audioLangs = (0 until audioCount).mapNotNull { i ->
            val base = 0x204 + i * 8
            extractIso639(data, base + 2)
        }

        val subCount = data.u16BE(0x254).coerceIn(0, 32)
        val subLangs = (0 until subCount).mapNotNull { i ->
            val base = 0x256 + i * 6
            extractIso639(data, base + 2)
        }

        val pgcitSector = data.u32BE(0xCC).toInt()
        val pgcs = if (pgcitSector > 0) {
            parsePgcit(data, pgcitSector * SECTOR_SIZE)
        } else {
            emptyList()
        }

        return DvdVtsInfo(
            titleSetNumber = titleSetNumber,
            pgcs = pgcs,
            audioLanguages = audioLangs,
            subtitleLanguages = subLangs,
        )
    }

    private fun parsePgcit(data: ByteArray, baseOffset: Int): List<DvdPgcInfo> {
        if (baseOffset < 0 || baseOffset + 8 > data.size) return emptyList()
        val pgcCount = data.u16BE(baseOffset)
        if (pgcCount <= 0 || pgcCount > 99) return emptyList()

        val result = mutableListOf<DvdPgcInfo>()
        for (i in 0 until pgcCount) {
            val srpOffset = baseOffset + 8 + i * 8
            if (srpOffset + 8 > data.size) break
            val pgcRelOffset = data.u32BE(srpOffset + 4).toInt()
            val pgcOffset = baseOffset + pgcRelOffset
            if (pgcOffset < 0 || pgcOffset + 0xEC > data.size) continue

            val programCount = data[pgcOffset + 2].toInt() and 0xFF
            val cellCount = data[pgcOffset + 3].toInt() and 0xFF
            val durationMs = decodeBcdDurationMs(data, pgcOffset + 4)

            // 16-entry YCbCr CLUT palette at offset 0xA4 (each entry is 0x00, Y, Cr, Cb).
            val palette = IntArray(16)
            for (c in 0 until 16) {
                val p = pgcOffset + 0xA4 + c * 4
                val y = data[p + 1].toInt() and 0xFF
                val cr = data[p + 2].toInt() and 0xFF
                val cb = data[p + 3].toInt() and 0xFF
                palette[c] = yCbCrToArgb(y, cb, cr)
            }

            val programMapOffset = data.u16BE(pgcOffset + 0xE6)
            val cellPlaybackOffset = data.u16BE(pgcOffset + 0xE8)
            val chapters = parseChapters(
                data = data,
                pgcOffset = pgcOffset,
                programCount = programCount,
                cellCount = cellCount,
                programMapOffset = programMapOffset,
                cellPlaybackOffset = cellPlaybackOffset,
            )
            result += DvdPgcInfo(
                pgcNumber = i + 1,
                durationMs = durationMs,
                chapters = chapters,
                paletteArgb = palette,
            )
        }
        return result
    }

    private fun parseChapters(
        data: ByteArray,
        pgcOffset: Int,
        programCount: Int,
        cellCount: Int,
        programMapOffset: Int,
        cellPlaybackOffset: Int,
    ): List<PlayerChapter> {
        if (programCount <= 0 || cellCount <= 0 || programMapOffset == 0 || cellPlaybackOffset == 0) {
            return emptyList()
        }
        val pmStart = pgcOffset + programMapOffset
        val cpStart = pgcOffset + cellPlaybackOffset
        if (pmStart + programCount > data.size || cpStart + cellCount * 24 > data.size) {
            return emptyList()
        }

        // Compute start time of each 1-based cell by accumulating prior cell playback durations.
        val cellStartsMs = LongArray(cellCount + 1)
        var accMs = 0L
        for (cellIdx in 0 until cellCount) {
            cellStartsMs[cellIdx + 1] = accMs
            val cellEntry = cpStart + cellIdx * 24
            accMs += decodeBcdDurationMs(data, cellEntry + 4)
        }

        val chapters = mutableListOf<PlayerChapter>()
        for (progIdx in 0 until programCount) {
            val startCell = data[pmStart + progIdx].toInt() and 0xFF
            if (startCell in 1..cellCount) {
                chapters += PlayerChapter(
                    index = progIdx + 1,
                    title = "Chapter ${progIdx + 1}",
                    positionMs = cellStartsMs[startCell],
                )
            }
        }
        return chapters
    }

    internal fun decodeBcdDurationMs(data: ByteArray, offset: Int): Long {
        if (offset + 4 > data.size) return 0L
        val hours = bcd(data[offset].toInt() and 0xFF)
        val minutes = bcd(data[offset + 1].toInt() and 0xFF)
        val seconds = bcd(data[offset + 2].toInt() and 0xFF)
        val frameByte = data[offset + 3].toInt() and 0xFF
        val frames = bcd(frameByte and 0x3F)
        val fps = when ((frameByte ushr 6) and 0x03) {
            1 -> 25.0
            3 -> 29.97
            else -> 25.0
        }
        val totalSeconds = hours * 3600L + minutes * 60L + seconds
        return totalSeconds * 1000L + ((frames / fps) * 1000.0).toLong()
    }

    private fun bcd(value: Int): Int = ((value ushr 4) * 10) + (value and 0x0F)

    private fun extractIso639(data: ByteArray, offset: Int): String? {
        if (offset + 2 > data.size) return null
        val a = data[offset].toInt() and 0xFF
        val b = data[offset + 1].toInt() and 0xFF
        if (a !in 'a'.code..'z'.code || b !in 'a'.code..'z'.code) return null
        return "${a.toChar()}${b.toChar()}"
    }

    private fun yCbCrToArgb(y: Int, cb: Int, cr: Int): Int {
        val r = (y + 1.402 * (cr - 128)).toInt().coerceIn(0, 255)
        val g = (y - 0.344136 * (cb - 128) - 0.714136 * (cr - 128)).toInt().coerceIn(0, 255)
        val b = (y + 1.772 * (cb - 128)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun ByteArray.u16BE(offset: Int): Int =
        ((this[offset].toInt() and 0xFF) shl 8) or (this[offset + 1].toInt() and 0xFF)

    private fun ByteArray.u32BE(offset: Int): Long =
        ((this[offset].toLong() and 0xFFL) shl 24) or
            ((this[offset + 1].toLong() and 0xFFL) shl 16) or
            ((this[offset + 2].toLong() and 0xFFL) shl 8) or
            (this[offset + 3].toLong() and 0xFFL)
}
