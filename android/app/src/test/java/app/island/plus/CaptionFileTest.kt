package app.island.plus

import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class CaptionFileTest {
    private fun parse(input: String) = CaptionFile.parse(input.toByteArray())
    private val timing = "00:00:00,000 --> 00:00:02,000"

    @Test fun srtReadsBomAndPreservesMultilineDialogueAcrossWindowsAndMacNewlines() {
        val text = "\uFEFF1\r\n 00:00:01,025  -->   00:00:02,400 \r\n" +
            "  {\\an8}<i>门开了吗？</i>  \r\n <b>开了。</b> \r\n \t \r\n" +
            "2\r00:00:03,000-->00:00:04,020\r我在楼下等。"
        assertEquals(listOf(
            CaptionCue(1025, 2400, "门开了吗？\n开了。"),
            CaptionCue(3000, 4020, "我在楼下等。")
        ), parse(text))
    }

    @Test fun vttIgnoresHeadersStyleNotesRegionsAndInlineFormatting() {
        val text = """
            WEBVTT
            Kind: captions
            Language: zh-CN

            NOTE 时间轴示例，不应显示
            00:00.000 --> 00:01.000
            这是注释

            STYLE
            ::cue { color: blue }

            REGION
            id:desk

            first-speaker
            00:01.2 --> 00:02.34 line:80% position:50% align:center
            <v 访客><c.blue>请问<00:01.900>几楼？</c></v>

            second-speaker
            01:02:03.004 --> 01:02:05.006
            <lang zh>三楼。<br />右边第一间。</lang>
        """.trimIndent()
        assertEquals(listOf(
            CaptionCue(1200, 2340, "请问几楼？"),
            CaptionCue(3723004, 3725006, "三楼。\n右边第一间。")
        ), parse(text))
    }

    @Test fun numericAndNamedEntitiesAreDecodedAsTextWithoutCreatingNewCues() {
        val text = "$timing\n请看&nbsp;&quot;A &amp; B&quot;，3 &lt; 4。&#x1F642;&#33;&#10;&#xD800;&#9999999;"
        val cue = parse(text).single()
        assertEquals("请看 \"A & B\"，3 < 4。🙂!", cue.text)
        val exported = CaptionFile.toSrt(listOf(cue), CaptionDisplay.ORIGINAL)
        assertTrue(exported.contains("A &amp; B"))
        assertEquals(cue, parse(exported).single())
    }

    @Test fun parsesCommonChineseEncodingsAndUtf16WithByteOrderMarks() {
        val input = "$timing\n今天可以试用吗？"
        for (encoding in listOf("GBK", "GB18030", "GB2312", "UTF-16")) {
            val cues = CaptionFile.parse(input.toByteArray(Charset.forName(encoding)))
            assertEquals(encoding, "今天可以试用吗？", cues.single().text)
        }
        val littleEndian = byteArrayOf(-1, -2) + input.toByteArray(Charsets.UTF_16LE)
        assertEquals("今天可以试用吗？", CaptionFile.parse(littleEndian).single().text)
    }

    @Test fun missingSrtSeparatorsAreHandledAndOnlyEmptyCuesAreSkipped() {
        val input = "1\n$timing\n还有几页？\n2\n00:02.0 --> 00:03.0\n3\n\n" +
            "00:03.000 --> 00:04.000\n<i></i>\n\n00:04.000 --> 00:06.000\n我看完了。"
        assertEquals(listOf("还有几页？", "3", "我看完了。"), parse(input).map { it.text })
    }

    @Test fun overlappingCuesUseLatestStartThenFileOrderAndResumeLongerCues() {
        val cues = parse(
            "00:02.000 --> 00:05.000\n请稍等。\n\n" +
                "00:00.100 --> 00:10.000\n我还在登记。\n\n" +
                "00:02.000 --> 00:03.000\n好的。"
        )
        assertEquals(listOf("我还在登记。", "请稍等。", "好的。"), cues.map { it.text })
        assertNull(CaptionFile.active(cues, -1))
        assertNull(CaptionFile.active(cues, 99))
        assertEquals(cues[0], CaptionFile.active(cues, 100))
        assertEquals(cues[2], CaptionFile.active(cues, 2000))
        assertEquals(cues[1], CaptionFile.active(cues, 3000))
        assertEquals(cues[0], CaptionFile.active(cues, 5000))
        assertNull(CaptionFile.active(cues, 10000))
        assertNull(CaptionFile.active(emptyList(), Long.MAX_VALUE))
    }

    @Test fun indexedSeeksMatchTheLastActiveCueAcrossGapsAndNestedOverlaps() {
        val raw = List(257) { n ->
            val start = (n * 41 % 100) * 130L
            CaptionCue(start, start + (n * 31 % 16 + 1) * 50L, "第 $n 号窗口。")
        }
        val indexed = CaptionFile.timeline(raw)
        val ordered = raw.sortedBy { it.startMs }
        for (p in 15000L downTo 0L step 17) {
            val expected = ordered.lastOrNull { it.startMs <= p && p < it.endMs }
            assertEquals(expected, CaptionFile.active(indexed, p))
            assertEquals(expected, CaptionFile.active(raw, p))
        }
        assertSame(indexed, CaptionFile.timeline(indexed))
        val translated = CaptionFile.timeline(indexed.map { it.copy(translation = "This window.") })
        assertEquals("This window.", CaptionFile.active(translated, 0)?.translation)
    }

    @Test fun bothModesFallbackForMissingOrIdenticalTranslationsAndExportInOrder() {
        val cues = listOf(
            CaptionCue(0, 2000, "Good morning.", "早上好。"),
            CaptionCue(3000, 4000, "请进。", "  "),
            CaptionCue(5000, 6000, "OK", "OK")
        )
        assertEquals("Good morning.\n早上好。\n请进。\nOK", CaptionFile.plainText(cues, CaptionDisplay.BOTH))
        assertEquals("早上好。\n请进。\nOK", CaptionFile.plainText(cues, CaptionDisplay.TRANSLATED))
        assertEquals("Good morning.\n请进。\nOK", CaptionFile.plainText(cues, CaptionDisplay.ORIGINAL))
        val srt = CaptionFile.toSrt(cues, CaptionDisplay.BOTH)
        assertTrue(srt.startsWith("1\n$timing\nGood morning.\n早上好。\n\n2\n00:00:03,000"))
        assertEquals(cues.map { CaptionFile.displayText(it, CaptionDisplay.BOTH) }, parse(srt).map { it.text })
        assertEquals("", CaptionFile.toSrt(emptyList(), CaptionDisplay.TRANSLATED))
    }

    @Test fun multipleDayTimestampsAreNeverWrappedOrConvertedToInt() {
        val input = "678:00:01,001 --> 999:59:59,999\n下一轮明天开始。"
        val cues = parse(input)
        assertEquals(3_599_999_999L, cues.single().endMs)
        assertEquals("1\n$input", CaptionFile.toSrt(cues, CaptionDisplay.ORIGINAL))
    }

    @Test fun invalidFormatEncodingAndTimingsFailWithChineseMessages() {
        val inputs = listOf(
            "", "没有时间轴", "WEBVTT\n\nNOTE 不是正文",
            "$timing\n\u0000", "$timing\n<i></i>",
            "00:61:02,500 --> 00:62:03,000\n无效。",
            "00:00.1234 --> 00:01.000\n无效。",
            "00:04.000 --> 00:04.000\n无效。",
            "00:05.000 --> 00:04.000\n无效。",
            "9999999999999999999:01:01.100 --> 01:01:01.100\n无效。"
        )
        for (text in inputs) {
            val error = assertThrows(IllegalArgumentException::class.java) { parse(text) }
            assertTrue(error.message.orEmpty().any { it in '\u4E00'..'\u9FFF' })
        }
        val broken = "\uFEFF$timing\n".toByteArray() + byteArrayOf(-1, -1)
        assertThrows(IllegalArgumentException::class.java) { CaptionFile.parse(broken) }
    }

    @Test fun boundsCannotBeBypassedWithManyShortCuesOrOneHugeLine() {
        val max = "甲".repeat(CaptionFile.MAX_CUE_CHARS)
        assertEquals(max, parse("$timing\n$max").single().text)
        assertThrows(IllegalArgumentException::class.java) { parse("$timing\n$max\n乙") }
        assertThrows(IllegalArgumentException::class.java) { parse("$timing\n" + "a".repeat(4097)) }
        assertThrows(IllegalArgumentException::class.java) { parse("$timing\n" + "下一行。\n".repeat(33)) }
        assertThrows(IllegalArgumentException::class.java) { CaptionFile.parse(ByteArray(CaptionFile.MAX_BYTES + 1)) }
        val many = "$timing\n到了。\n\n".repeat(CaptionFile.MAX_CUES)
        assertEquals(CaptionFile.MAX_CUES, parse(many).size)
        assertThrows(IllegalArgumentException::class.java) { parse(many + "$timing\n到了。") }
    }
}
