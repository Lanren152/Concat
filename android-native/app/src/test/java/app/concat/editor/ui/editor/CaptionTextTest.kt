package app.concat.editor.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptionTextTest {
    @Test fun sentencesSplitAfterTheirMarks() {
        assertEquals(
            listOf("你好。", "今天下雨！", "要带伞吗？"),
            captionSentences("你好。今天下雨！要带伞吗？"),
        )
    }

    @Test fun oneSentenceStaysWhole() {
        assertEquals(listOf("只有一句，没有句号"), captionSentences("只有一句，没有句号"))
        assertEquals(emptyList<String>(), captionSentences("  。  "))
    }

    @Test fun ellipsesLeaveNoEmptyPiece() {
        assertEquals(listOf("等一下…", "真的"), captionSentences("等一下……真的"))
    }

    @Test fun halfPunctuationBetweenHanIsWidened() {
        assertEquals("价格3.5元，共10元。", tidyPunctuation("价格3.5元,共10元."))
        assertEquals("真的吗？太好了！", tidyPunctuation("真的吗?太好了!"))
    }

    @Test fun fullWidthLettersAndDigitsGoHalf() {
        assertEquals("ABC123", tidyPunctuation("ＡＢＣ１２３"))
    }

    @Test fun spacesAroundHanAreDropped() {
        assertEquals("你好世界", tidyPunctuation("你好 世界"))
        assertEquals("hello world", tidyPunctuation("hello world"))
        assertEquals("你好hello世界", tidyPunctuation("你好　hello　世界"))
    }

    @Test fun cleanTextIsLeftAlone() {
        assertEquals("已经是干净的一句话。", tidyPunctuation("已经是干净的一句话。"))
    }

    @Test fun highlightFindsKeywordsNumbersAndQuotes() {
        val text = "核心观点：记住“复利”每年涨15%，3年翻倍。"
        val spans = findHighlightSpans(
            text = text,
            keywords = parseKeywords("核心 复利, 翻倍"),
            highlightNumbers = true,
            highlightQuotes = true,
        )
        val pieces = spans.map { text.substring(it.start, it.end) }
        assertEquals(listOf("核心", "“复利”", "15%", "3年", "翻倍"), pieces)
    }

    @Test fun highlightMergesOverlapsAndIgnoresCase() {
        val text = "用 AI 和 ai工具 省下 50% 时间"
        val spans = findHighlightSpans(text, listOf("ai", "AI工具"), highlightNumbers = true)
        val pieces = spans.map { text.substring(it.start, it.end) }
        assertEquals(listOf("AI", "ai工具", "50%"), pieces)
    }

    @Test fun mergeCaptionRunsOffsetsSecondLine() {
        val merged = mergeHighlightSpans(
            firstText = "第一句",
            firstSpans = listOf(HighlightSpan(0, 2)),
            secondText = "第二句",
            secondSpans = listOf(HighlightSpan(1, 3)),
            separator = "\n",
        )
        val combined = "第一句\n第二句"
        assertEquals(2, merged.size)
        assertEquals("第一", combined.substring(merged[0].start, merged[0].end))
        assertEquals("二句", combined.substring(merged[1].start, merged[1].end))
    }

    @Test fun remapRunsForReplaceShiftsFollowingHighlights() {
        val content = "我们用旧词来做重点演示"
        val remapped = remapSpansForReplace(content, "旧词", "全新的词", listOf(HighlightSpan(7, 9)))
        val replaced = content.replace("旧词", "全新的词")
        assertEquals(1, remapped.size)
        val span = remapped[0]!!
        assertEquals("重点", replaced.substring(span.start, span.end))
    }

    @Test fun remapRunsForResegmentSplitsAcrossSentences() {
        val content = "先看结论。再讲原因！"
        val parts = captionSentences(content)
        val split = remapSpansForResegment(content, parts, listOf(HighlightSpan(2, 4), HighlightSpan(7, 9)))
        assertEquals(2, split.size)
        assertEquals("结论", parts[0].substring(split[0][0].second.start, split[0][0].second.end))
        assertEquals("原因", parts[1].substring(split[1][0].second.start, split[1][0].second.end))
    }
}
