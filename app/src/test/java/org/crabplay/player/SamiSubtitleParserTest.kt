package org.crabplay.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class SamiSubtitleParserTest {

    @Test
    fun parsesSyncCuesLineBreaksEntitiesStylesAndClearCues() {
        val sami = """
            <SAMI>
            <HEAD>
            <TITLE>Sample</TITLE>
            <STYLE TYPE="text/css"><!-- .ENCC { lang: en-US; } --></STYLE>
            </HEAD>
            <BODY>
            <SYNC Start=1000><P Class=ENCC><i>Hello</i> &amp; <font color="#FFCC00">welcome</font><br><b>Second</b> line</P>
            <SYNC Start=3500><P Class=ENCC>&nbsp;
            <SYNC Start=5000><P Class=ENCC>Line with &#39;quotes&#39; &lt;ok&gt;
            </BODY>
            </SAMI>
        """.trimIndent()

        val entries = SamiSubtitleParser.parseSamiEntries(sami)
        assertEquals(3, entries.size)
        assertEquals(1000L, entries[0].startMs)
        assertEquals("Hello & welcome\nSecond line", entries[0].text)
        assertEquals(3, entries[0].spans.size)
        assertEquals(SamiSubtitleParser.SamiSpanKind.ITALIC, entries[0].spans[0].kind)
        assertEquals(SamiSubtitleParser.SamiSpanKind.COLOR, entries[0].spans[1].kind)
        assertEquals(0xFFFFCC00.toInt(), entries[0].spans[1].colorArgb)
        assertEquals(SamiSubtitleParser.SamiSpanKind.BOLD, entries[0].spans[2].kind)
        assertEquals(3500L, entries[1].startMs)
        assertEquals("", entries[1].text)
        assertEquals(5000L, entries[2].startMs)
        assertEquals("Line with 'quotes' <ok>", entries[2].text)
    }

    @Test
    fun filtersMultiLanguageClassesToPrimaryTrack() {
        val sami = """
            <SAMI><BODY>
            <SYNC Start=1000><P Class=RUCC>Привет
            <SYNC Start=1000><P Class=ENCC>Hello
            <SYNC Start=3000><P Class=RUCC>Пока
            <SYNC Start=3000><P Class=ENCC>Bye
            </BODY></SAMI>
        """.trimIndent()

        val entries = SamiSubtitleParser.parseSamiEntries(sami)
        assertEquals(2, entries.size)
        assertEquals("Привет", entries[0].text)
        assertEquals("Пока", entries[1].text)
    }

    @Test
    fun decodesUtf8BomUtf16AndCp1251Gracefully() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "<SYNC Start=100>Привет".toByteArray(Charsets.UTF_8)
        assertEquals("<SYNC Start=100>Привет", SamiSubtitleParser.decodeSamiBytes(utf8Bom, 0, utf8Bom.size))

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "<SYNC Start=200>Test".toByteArray(Charsets.UTF_16LE)
        assertEquals("<SYNC Start=200>Test", SamiSubtitleParser.decodeSamiBytes(utf16Le, 0, utf16Le.size))

        val cp1251 = "<SYNC Start=300>Тест кириллицы".toByteArray(Charset.forName("windows-1251"))
        val decoded = SamiSubtitleParser.decodeSamiBytes(cp1251, 0, cp1251.size)
        assertTrue(decoded.contains("Тест кириллицы"))
    }
}
