package org.crabplay.player.disc

internal data class PlayerChapter(
    val index: Int,
    val title: String,
    val positionMs: Long,
)

internal data class MplsPlayItem(
    val clipName: String, // e.g., "00001" -> STREAM/00001.m2ts
    val inTimeMs: Long,
    val outTimeMs: Long,
) {
    val durationMs: Long get() = (outTimeMs - inTimeMs).coerceAtLeast(0L)
    val streamFileName: String get() = "$clipName.m2ts"
}

internal data class MplsPlaylist(
    val fileName: String,
    val items: List<MplsPlayItem>,
    val chapters: List<PlayerChapter>,
) {
    val totalDurationMs: Long get() = items.sumOf { it.durationMs }
}

/**
 * Binary parser for Blu-ray Disc MPLS playlists (BDMV/PLAYLIST/XXXXX.mpls).
 * Extracts seamless-branching PlayItem clip sequences (in/out 45 kHz timestamps)
 * and PlayListMark chapter markers.
 */
internal object MplsParser {
    private const val TICKS_PER_MS = 45L

    fun parse(fileName: String, data: ByteArray): MplsPlaylist? {
        if (data.size < 40) return null
        val magic = String(data, 0, 4, Charsets.US_ASCII)
        if (magic != "MPLS") return null

        val playListStart = data.u32BE(8).toInt()
        val markStart = data.u32BE(12).toInt()
        if (playListStart <= 0 || playListStart + 10 > data.size) return null

        val playItemCount = data.u16BE(playListStart + 6)
        if (playItemCount <= 0) return null

        val items = mutableListOf<MplsPlayItem>()
        var cursor = playListStart + 10
        repeat(playItemCount) {
            if (cursor + 2 > data.size) return@repeat
            val itemLength = data.u16BE(cursor)
            val bodyStart = cursor + 2
            val bodyEnd = bodyStart + itemLength
            if (itemLength < 22 || bodyEnd > data.size) return@repeat

            val clipName = String(data, bodyStart, 5, Charsets.US_ASCII).trim()
            val codecId = String(data, bodyStart + 5, 4, Charsets.US_ASCII)
            val inTicks = data.u32BE(bodyStart + 12)
            val outTicks = data.u32BE(bodyStart + 16)
            if (clipName.isNotEmpty() && (codecId == "M2TS" || clipName.all { it.isDigit() })) {
                items += MplsPlayItem(
                    clipName = clipName,
                    inTimeMs = inTicks / TICKS_PER_MS,
                    outTimeMs = outTicks / TICKS_PER_MS,
                )
            }
            cursor = bodyEnd
        }
        if (items.isEmpty()) return null

        val chapters = parseMarks(data, markStart, items)
        return MplsPlaylist(fileName = fileName, items = items, chapters = chapters)
    }

    private fun parseMarks(
        data: ByteArray,
        markStart: Int,
        items: List<MplsPlayItem>,
    ): List<PlayerChapter> {
        if (markStart <= 0 || markStart + 6 > data.size) return emptyList()
        val markCount = data.u16BE(markStart + 4)
        if (markCount <= 0) return emptyList()

        // Precompute cumulative timeline start for each PlayItem.
        val itemOffsetsMs = LongArray(items.size)
        var acc = 0L
        for (i in items.indices) {
            itemOffsetsMs[i] = acc
            acc += items[i].durationMs
        }

        val chapters = mutableListOf<PlayerChapter>()
        var cursor = markStart + 6
        var chapterIndex = 1
        repeat(markCount) {
            if (cursor + 14 > data.size) return@repeat
            val markType = data[cursor + 1].toInt() and 0xFF
            val refPlayItemId = data.u16BE(cursor + 2)
            val markTicks = data.u32BE(cursor + 4)
            cursor += 14

            if (markType == 1 && refPlayItemId in items.indices) {
                val item = items[refPlayItemId]
                val markMs = markTicks / TICKS_PER_MS
                val relativeMs = (markMs - item.inTimeMs).coerceIn(0L, item.durationMs)
                val absoluteMs = itemOffsetsMs[refPlayItemId] + relativeMs
                if (chapters.isEmpty() || absoluteMs - chapters.last().positionMs >= 1_000L) {
                    chapters += PlayerChapter(
                        index = chapterIndex,
                        title = "Chapter $chapterIndex",
                        positionMs = absoluteMs,
                    )
                    chapterIndex++
                }
            }
        }
        return chapters
    }

    private fun ByteArray.u16BE(offset: Int): Int =
        ((this[offset].toInt() and 0xFF) shl 8) or (this[offset + 1].toInt() and 0xFF)

    private fun ByteArray.u32BE(offset: Int): Long =
        ((this[offset].toLong() and 0xFFL) shl 24) or
            ((this[offset + 1].toLong() and 0xFFL) shl 16) or
            ((this[offset + 2].toLong() and 0xFFL) shl 8) or
            (this[offset + 3].toLong() and 0xFFL)
}
