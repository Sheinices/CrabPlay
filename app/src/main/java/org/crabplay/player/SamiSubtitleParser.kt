package org.crabplay.player

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.common.util.Consumer
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

internal const val MIME_TYPE_SAMI = "application/x-sami"

/**
 * Parses SAMI (.smi / .sami) subtitles into Media3 cues.
 * Handles UTF-8 / UTF-16 BOM, legacy CP1251/CP1252 fallback, SYNC Start timestamps,
 * P Class blocks, HTML entities, line breaks, and inline styling.
 */
@OptIn(UnstableApi::class)
internal class SamiSubtitleParser : SubtitleParser {

    override fun getCueReplacementBehavior(): Int = Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE

    override fun parse(
        data: ByteArray,
        offset: Int,
        length: Int,
        outputOptions: SubtitleParser.OutputOptions,
        output: Consumer<CuesWithTiming>,
    ) {
        if (length <= 0) return
        val text = decodeSamiBytes(data, offset, length)
        val entries = parseSamiEntries(text)
        if (entries.isEmpty()) return

        val startFilterUs = outputOptions.startTimeUs
        val remainingBeforeStart = mutableListOf<CuesWithTiming>()

        for (index in entries.indices) {
            val current = entries[index]
            if (current.text.isEmpty()) continue

            val startUs = current.startMs * 1_000L
            val nextStartUs = entries.getOrNull(index + 1)?.startMs?.times(1_000L)
            val durationUs = when {
                nextStartUs != null && nextStartUs > startUs ->
                    (nextStartUs - startUs).coerceAtMost(MAX_CUE_DURATION_US)
                else -> DEFAULT_CUE_DURATION_US
            }
            val cueText: CharSequence = if (current.spans.isEmpty()) {
                current.text
            } else {
                SpannableStringBuilder(current.text).apply {
                    for (span in current.spans) {
                        val s = span.start.coerceIn(0, length)
                        val e = span.end.coerceIn(s, length)
                        if (e <= s) continue
                        val androidSpan: Any = when (span.kind) {
                            SamiSpanKind.ITALIC -> StyleSpan(Typeface.ITALIC)
                            SamiSpanKind.BOLD -> StyleSpan(Typeface.BOLD)
                            SamiSpanKind.UNDERLINE -> UnderlineSpan()
                            SamiSpanKind.COLOR -> ForegroundColorSpan(span.colorArgb)
                        }
                        setSpan(androidSpan, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            val cue = Cue.Builder().setText(cueText).build()
            val timed = CuesWithTiming(listOf(cue), startUs, durationUs)
            val endUs = startUs + durationUs
            if (startFilterUs == C.TIME_UNSET || endUs > startFilterUs) {
                output.accept(timed)
            } else if (outputOptions.outputAllCues) {
                remainingBeforeStart += timed
            }
        }
        for (timed in remainingBeforeStart) {
            output.accept(timed)
        }
    }

    internal enum class SamiSpanKind { ITALIC, BOLD, UNDERLINE, COLOR }

    internal data class SamiSpan(
        val kind: SamiSpanKind,
        val start: Int,
        val end: Int,
        val colorArgb: Int = 0,
    )

    internal data class RawEntry(
        val startMs: Long,
        val className: String?,
        val text: String,
        val spans: List<SamiSpan>,
    )

    companion object {
        private const val DEFAULT_CUE_DURATION_US = 5_000_000L
        private const val MAX_CUE_DURATION_US = 30_000_000L

        private val COMMENT_REGEX = Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL))
        private val STYLE_REGEX = Regex(
            "<style\\b[^>]*>.*?</style>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val HEAD_REGEX = Regex(
            "<head\\b[^>]*>.*?</head>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        private val SYNC_REGEX = Regex(
            "<sync\\b[^>]*?\\bstart\\s*=\\s*[\"']?(-?\\d+)[\"']?[^>]*>",
            RegexOption.IGNORE_CASE,
        )
        private val P_CLASS_REGEX = Regex(
            "<p\\b[^>]*?\\bclass\\s*=\\s*[\"']?([A-Za-z0-9_-]+)[\"']?[^>]*>",
            RegexOption.IGNORE_CASE,
        )
        private val BODY_END_REGEX = Regex("</(?:body|sami)\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val TAG_REGEX = Regex("<(/?)([a-zA-Z0-9]+)([^>]*)>")
        private val COLOR_ATTR_REGEX = Regex("\\bcolor\\s*=\\s*[\"']?([^\"'\\s>]+)[\"']?", RegexOption.IGNORE_CASE)
        private val NUMERIC_ENTITY_REGEX = Regex("&#(x[0-9a-fA-F]+|\\d+);")

        private val NAMED_COLORS = mapOf(
            "white" to 0xFFFFFFFF.toInt(),
            "black" to 0xFF000000.toInt(),
            "yellow" to 0xFFFFFF00.toInt(),
            "red" to 0xFFFF0000.toInt(),
            "green" to 0xFF008000.toInt(),
            "lime" to 0xFF00FF00.toInt(),
            "blue" to 0xFF0000FF.toInt(),
            "cyan" to 0xFF00FFFF.toInt(),
            "aqua" to 0xFF00FFFF.toInt(),
            "magenta" to 0xFFFF00FF.toInt(),
            "silver" to 0xFFC0C0C0.toInt(),
            "gray" to 0xFF808080.toInt(),
            "orange" to 0xFFFFA500.toInt(),
        )

        internal fun decodeSamiBytes(data: ByteArray, offset: Int, length: Int): String {
            if (length >= 3 &&
                data[offset] == 0xEF.toByte() &&
                data[offset + 1] == 0xBB.toByte() &&
                data[offset + 2] == 0xBF.toByte()
            ) {
                return String(data, offset + 3, length - 3, Charsets.UTF_8)
            }
            if (length >= 2) {
                val b0 = data[offset].toInt() and 0xFF
                val b1 = data[offset + 1].toInt() and 0xFF
                if (b0 == 0xFF && b1 == 0xFE) {
                    return String(data, offset + 2, length - 2, Charsets.UTF_16LE)
                }
                if (b0 == 0xFE && b1 == 0xFF) {
                    return String(data, offset + 2, length - 2, Charsets.UTF_16BE)
                }
            }
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                return decoder.decode(ByteBuffer.wrap(data, offset, length)).toString()
            } catch (_: CharacterCodingException) {
                var cyrillicLike = 0
                var highBytes = 0
                for (i in offset until offset + length) {
                    val v = data[i].toInt() and 0xFF
                    if (v >= 0x80) {
                        highBytes++
                        if (v >= 0xC0) cyrillicLike++
                    }
                }
                val charset = if (highBytes > 0 && cyrillicLike * 10 >= highBytes * 6) {
                    runCatching { Charset.forName("windows-1251") }.getOrDefault(Charsets.ISO_8859_1)
                } else {
                    runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
                }
                return String(data, offset, length, charset)
            }
        }

        internal fun parseSamiEntries(source: String): List<RawEntry> {
            val cleaned = source
                .replace(COMMENT_REGEX, "")
                .replace(STYLE_REGEX, "")
                .replace(HEAD_REGEX, "")
            val matches = SYNC_REGEX.findAll(cleaned).toList()
            if (matches.isEmpty()) return emptyList()

            val parsed = mutableListOf<RawEntry>()
            for (i in matches.indices) {
                val match = matches[i]
                val startMs = match.groupValues[1].toLongOrNull()?.coerceAtLeast(0L) ?: continue
                val bodyStart = match.range.last + 1
                val rawEnd = matches.getOrNull(i + 1)?.range?.first ?: cleaned.length
                var slice = cleaned.substring(bodyStart, rawEnd)
                val endTag = BODY_END_REGEX.find(slice)
                if (endTag != null) {
                    slice = slice.substring(0, endTag.range.first)
                }
                val className = P_CLASS_REGEX.find(slice)?.groupValues?.getOrNull(1)
                val (plain, spans) = formatSamiBody(slice)
                parsed += RawEntry(startMs, className, plain, spans)
            }

            val nonEmptyClasses = parsed.mapNotNull { it.className?.takeIf { _ -> it.text.isNotEmpty() } }
                .distinct()
            val chosenClass = if (nonEmptyClasses.size > 1) nonEmptyClasses.first() else null
            val filtered = if (chosenClass != null) {
                parsed.filter { it.className == null || it.className.equals(chosenClass, ignoreCase = true) }
            } else {
                parsed
            }
            return filtered.sortedBy { it.startMs }
        }

        internal fun formatSamiBody(raw: String): Pair<String, List<SamiSpan>> {
            val normalized = raw
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace(Regex("[ \\t\\n]+"), " ")

            val builder = StringBuilder()
            val spans = mutableListOf<SamiSpan>()
            val styleStack = ArrayDeque<Pair<SamiSpanKind, Int>>()
            val colorStack = ArrayDeque<Pair<Int, Int>>()

            var cursor = 0
            for (tag in TAG_REGEX.findAll(normalized)) {
                if (tag.range.first > cursor) {
                    builder.append(decodeEntities(normalized.substring(cursor, tag.range.first)))
                }
                val closing = tag.groupValues[1] == "/"
                val name = tag.groupValues[2].lowercase()
                val attrs = tag.groupValues[3]
                when (name) {
                    "br" -> builder.append('\n')
                    "p" -> if (!closing && builder.isNotEmpty() && builder.last() != '\n') {
                        builder.append('\n')
                    }
                    "i", "em", "b", "strong", "u" -> {
                        val kind = when (name) {
                            "i", "em" -> SamiSpanKind.ITALIC
                            "b", "strong" -> SamiSpanKind.BOLD
                            else -> SamiSpanKind.UNDERLINE
                        }
                        if (!closing) {
                            styleStack.addLast(kind to builder.length)
                        } else {
                            val opened = styleStack.lastOrNull { it.first == kind }
                            if (opened != null) {
                                styleStack.remove(opened)
                                val end = builder.length
                                if (end > opened.second) {
                                    spans += SamiSpan(kind, opened.second, end)
                                }
                            }
                        }
                    }
                    "font" -> {
                        if (!closing) {
                            val colorHex = COLOR_ATTR_REGEX.find(attrs)?.groupValues?.getOrNull(1)
                            val parsedColor = colorHex?.let(::parseHtmlColor)
                            if (parsedColor != null) {
                                colorStack.addLast(parsedColor to builder.length)
                            }
                        } else if (colorStack.isNotEmpty()) {
                            val (color, start) = colorStack.removeLast()
                            val end = builder.length
                            if (end > start) {
                                spans += SamiSpan(SamiSpanKind.COLOR, start, end, color)
                            }
                        }
                    }
                }
                cursor = tag.range.last + 1
            }
            if (cursor < normalized.length) {
                builder.append(decodeEntities(normalized.substring(cursor)))
            }

            var start = 0
            var end = builder.length
            while (start < end && isTrimChar(builder[start])) start++
            while (end > start && isTrimChar(builder[end - 1])) end--
            if (start >= end) return "" to emptyList()

            val trimmed = builder.substring(start, end)
            val shifted = spans.mapNotNull { span ->
                val s = (span.start - start).coerceIn(0, trimmed.length)
                val e = (span.end - start).coerceIn(0, trimmed.length)
                if (e > s) span.copy(start = s, end = e) else null
            }
            return trimmed to shifted
        }

        private fun isTrimChar(c: Char): Boolean = c.isWhitespace() || c == '\u00A0'

        private fun decodeEntities(text: String): String {
            if ('&' !in text) return text
            val named = text
                .replace("&nbsp;", "\u00A0", ignoreCase = true)
                .replace("&amp;", "&", ignoreCase = true)
                .replace("&lt;", "<", ignoreCase = true)
                .replace("&gt;", ">", ignoreCase = true)
                .replace("&quot;", "\"", ignoreCase = true)
                .replace("&apos;", "'", ignoreCase = true)
            return NUMERIC_ENTITY_REGEX.replace(named) { match ->
                val raw = match.groupValues[1]
                val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull(10)
                }
                if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                    String(Character.toChars(codePoint))
                } else {
                    match.value
                }
            }
        }

        internal fun parseHtmlColor(value: String): Int? {
            val trimmed = value.trim().lowercase()
            NAMED_COLORS[trimmed]?.let { return it }
            val hex = trimmed.removePrefix("#")
            return when (hex.length) {
                6 -> hex.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
                8 -> hex.toLongOrNull(16)?.toInt()
                else -> null
            }
        }
    }
}
