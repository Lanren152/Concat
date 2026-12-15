package app.concat.editor.media

import org.junit.Assert.assertEquals
import org.junit.Test

class TalkCutTest {
    /** Words said back to back inside one utterance: each ends where the next begins. */
    private fun line(vararg parts: Pair<String, Double>, end: Double): List<TalkWord> {
        val out = mutableListOf<TalkWord>()
        for (i in parts.indices) {
            val at = parts[i].second
            val until = if (i + 1 < parts.size) parts[i + 1].second else end
            out += TalkWord(at, until, parts[i].first)
        }
        return out
    }

    @Test fun breathsAndPlaceholdersStandingAloneAreFillers() {
        val words = line("嗯" to 0.0, "我" to 0.3, "觉得" to 0.5, "，" to 0.8, "那个" to 0.85, end = 1.2) +
            line("方案" to 1.7, "啊" to 2.0, end = 2.5)
        assertEquals(setOf(0, 4), TalkCut.fillers(words))
    }

    @Test fun aBreathInsideASentenceIsLeftAlone() {
        val words = line("我" to 0.0, "觉" to 0.2, "得" to 0.4, "嗯" to 0.6, "可" to 0.9, "以" to 1.1, end = 1.5)
        assertEquals(emptySet<Int>(), TalkCut.fillers(words))
    }

    @Test fun aPhraseInsideAWordIsNotAFiller() {
        val words = line("那" to 0.0, "个" to 0.2, "人" to 0.4, end = 0.8)
        assertEquals(emptySet<Int>(), TalkCut.fillers(words))
    }

    @Test fun repeatedPhraseMarksTheEarlierCopyAndKeepsTheLast() {
        val words = line(
            "我" to 0.0, "觉" to 0.2, "得" to 0.4,
            "我" to 0.6, "觉" to 0.8, "得" to 1.0,
            "可" to 1.2, "以" to 1.4, end = 1.8,
        )
        assertEquals(setOf(0, 1, 2), TalkCut.repeats(words))
    }

    @Test fun aFastReduplicatedWordIsNotAStutter() {
        val words = line("看" to 0.0, "看" to 0.2, "这" to 0.4, "个" to 0.6, end = 1.0)
        assertEquals(emptySet<Int>(), TalkCut.repeats(words))
    }

    @Test fun aPronounStutterIsMarkedEvenWhenFast() {
        val words = line("我" to 0.0, "我" to 0.15, "觉" to 0.3, "得" to 0.6, end = 1.0)
        assertEquals(setOf(0), TalkCut.repeats(words))
    }

    @Test fun pausesKeepTheMarginAtBothSides() {
        val words = listOf(TalkWord(0.0, 0.5, "好"), TalkWord(2.0, 2.5, "在"))
        val pause = TalkCut.pauses(words, minPause = 0.8, keep = 0.3)
        assertEquals(1, pause.size)
        assertEquals(0, pause[0].after)
        assertEquals(1.5, pause[0].gap, 1e-9)
        assertEquals(0.8, pause[0].from, 1e-9)
        assertEquals(1.7, pause[0].to, 1e-9)
        val tighter = TalkCut.pauses(words, minPause = 0.8, keep = 0.5)
        assertEquals(1.0, tighter[0].from, 1e-9)
        assertEquals(1.5, tighter[0].to, 1e-9)
    }

    @Test fun aShortGapOrAMarginWiderThanItLeavesNoPause() {
        val short = listOf(TalkWord(0.0, 0.5, "好"), TalkWord(1.0, 1.5, "在"))
        assertEquals(emptyList<PauseMark>(), TalkCut.pauses(short, minPause = 0.8, keep = 0.3))
        val eaten = listOf(TalkWord(0.0, 0.5, "好"), TalkWord(1.3, 1.8, "在"))
        assertEquals(emptyList<PauseMark>(), TalkCut.pauses(eaten, minPause = 0.5, keep = 0.5))
    }

    @Test fun spansJoinTouchingWordsAndBridgeTheQuietBeforeAPause() {
        val words = line("嗯" to 0.0, "我" to 0.4, end = 1.0) + listOf(TalkWord(2.0, 2.5, "好"))
        val pauses = listOf(PauseMark(after = 1, gap = 1.0, from = 1.3, to = 1.7))
        val spans = TalkCut.spans(words, marked = setOf(0, 1), pauses = pauses, markedPauses = setOf(0))
        // The marked words and the pause are joined across the quiet at 1.0-1.3; the pause's far
        // margin stays because the pause edge is not stretched.
        assertEquals(listOf(0.0 to 1.7), spans)
    }

    @Test fun spansBridgeABreathClusterAndPadItsWordEdges() {
        val words = listOf(TalkWord(0.0, 0.2, "嗯"), TalkWord(0.5, 0.7, "呃"), TalkWord(1.0, 1.3, "我"))
        val spans = TalkCut.spans(words, marked = setOf(0, 1), pauses = emptyList(), markedPauses = emptySet())
        // The 0.3s of quiet between the two breaths goes with the cut; the word edges stretch 0.06s each,
        // clamped to 0 and to the kept word at 1.0.
        assertEquals(1, spans.size)
        assertEquals(0.0, spans[0].first, 1e-9)
        assertEquals(0.76, spans[0].second, 1e-9)
    }

    @Test fun spansKeepKeptWordsBetweenCutsAndStopPaddingAtThem() {
        val words = listOf(
            TalkWord(0.0, 0.2, "嗯"), TalkWord(0.3, 0.5, "我"),
            TalkWord(0.7, 0.9, "呃"), TalkWord(1.2, 1.4, "好"),
        )
        val spans = TalkCut.spans(words, marked = setOf(0, 2), pauses = emptyList(), markedPauses = emptySet())
        assertEquals(2, spans.size)
        assertEquals(0.0, spans[0].first, 1e-9)
        assertEquals(0.26, spans[0].second, 1e-9)
        assertEquals(0.64, spans[1].first, 1e-9)
        assertEquals(0.96, spans[1].second, 1e-9)
    }

    @Test fun spansBridgeAPauseToANearbyWordCutButKeepTheOuterMargin() {
        val words = listOf(TalkWord(0.0, 0.5, "好"), TalkWord(1.4, 1.6, "嗯"), TalkWord(2.0, 2.5, "在"))
        val pauses = listOf(PauseMark(after = 0, gap = 0.9, from = 0.8, to = 1.1))
        val spans = TalkCut.spans(words, marked = setOf(1), pauses = pauses, markedPauses = setOf(0))
        // The pause and the marked word are one cut; the left pause margin (0.8) stays and the
        // word edge stretches 0.06s toward the kept word at 2.0.
        assertEquals(1, spans.size)
        assertEquals(0.8, spans[0].first, 1e-9)
        assertEquals(1.66, spans[0].second, 1e-9)
    }

    @Test fun spansLeaveAPauseWithKeptWordsOnBothSidesAtItsMargins() {
        val words = listOf(TalkWord(0.0, 0.5, "好"), TalkWord(2.0, 2.5, "在"))
        val pauses = TalkCut.pauses(words, minPause = 0.8, keep = 0.3)
        val spans = TalkCut.spans(words, marked = emptySet(), pauses = pauses, markedPauses = setOf(0))
        assertEquals(listOf(0.8 to 1.7), spans)
    }

    @Test fun spansPaddingStopsAtTheNextKeptWord() {
        val words = listOf(TalkWord(0.0, 0.2, "嗯"), TalkWord(0.24, 0.6, "我"))
        val spans = TalkCut.spans(words, marked = setOf(0), pauses = emptyList(), markedPauses = emptySet())
        assertEquals(1, spans.size)
        assertEquals(0.0, spans[0].first, 1e-9)
        assertEquals(0.24, spans[0].second, 1e-9)
    }

    @Test fun punctuationInAGapDoesNotBlockBridging() {
        val words = listOf(TalkWord(0.0, 0.2, "嗯"), TalkWord(0.3, 0.3, "，"), TalkWord(0.4, 0.6, "呃"))
        val spans = TalkCut.spans(words, marked = setOf(0, 2), pauses = emptyList(), markedPauses = emptySet())
        assertEquals(1, spans.size)
        assertEquals(0.0, spans[0].first, 1e-9)
        assertEquals(0.66, spans[0].second, 1e-9)
    }

    @Test fun aSentenceReadsItsWordsJoinedWithoutSpacesBetweenChinese() {
        val words = line("梦" to 0.0, "里" to 0.2, "的" to 0.4, "，" to 0.6, "风" to 0.7, "景" to 0.9, end = 1.2)
        assertEquals("梦里的，风景", TalkCut.lineText(words, 0, words.size - 1))
        assertEquals("里的", TalkCut.lineText(words, 1, 2))
    }

    @Test fun englishWordsInASentenceKeepTheirSpaces() {
        val words = line(" hello " to 0.0, "world" to 0.4, "!" to 0.8, end = 1.0)
        assertEquals("hello world!", TalkCut.lineText(words, 0, words.size - 1))
    }

    @Test fun aPauseOverlappingAMarkedWordIsOneCut() {
        val words = line("我" to 0.0, "好" to 1.0, end = 1.5) + listOf(TalkWord(2.0, 2.5, "在"))
        val pauses = listOf(PauseMark(after = 1, gap = 0.5, from = 1.1, to = 2.2))
        val spans = TalkCut.spans(words, marked = setOf(1), pauses = pauses, markedPauses = setOf(0))
        assertEquals(listOf(1.0 to 2.2), spans)
    }
}
