// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.media

/** One spoken unit of the working transcript, in timeline seconds. */
data class TalkWord(val start: Double, val end: Double, val text: String)

/**
 * One pause found between two spoken units: the silence as heard ([gap]
 * seconds) and the span that cutting takes out ([from]..[to], trimmed by
 * the margin kept at both sides).
 */
data class PauseMark(val after: Int, val gap: Double, val from: Double, val to: Double)

/** A cut span being assembled; [padLeft]/[padRight] mark edges that came from a word and may stretch into the quiet. */
private data class CutPiece(val from: Double, val to: Double, val padLeft: Boolean, val padRight: Boolean)

/**
 * The rules behind 剪口播 (the line-reader): which words are breath, which
 * are said twice by a stumble, which pauses are long enough to trim, and
 * how the ticks become the spans that one batch cut removes. Pure
 * arithmetic over the words the recogniser heard, so every rule is tested
 * off the phone.
 */
object TalkCut {
    /** Single breaths said as a word of their own: 嗯、啊、呃… */
    private val BREATHS = setOf("嗯", "呃", "额", "啊", "哎", "唉", "哦", "噢", "喔", "呀", "诶", "欸", "唔", "咦", "嘿", "哈")

    /** Placeholder phrases that say nothing when they stand alone between pauses. */
    private val PHRASES = setOf("那个", "这个", "就是说", "然后呢", "那什么", "对不对")

    /** Characters whose single-character stutter is marked even when said fast. */
    private val STARTERS = setOf("我", "你", "他", "她", "它", "这", "那", "就", "是", "还", "又", "但", "而", "跟", "和", "把", "被", "在", "有", "没", "不")

    private const val PUNCTUATION = "，。！？、；：…—,.!?;:\"'“”‘’（）()《》<>【】[]{}·～~"

    /** A cut shorter than this would not be worth the ripple. */
    private const val LEAST_CUT = 0.05

    /** Quiet around a word, in seconds, that makes it stand alone. */
    private const val ISOLATED = 0.12

    /** How far a word-edge cut reaches into the quiet beside it to cover a breath the timestamps missed. */
    private const val WORD_PAD = 0.06

    const val DEFAULT_MIN_PAUSE = 0.8
    const val DEFAULT_KEEP = 0.3
    const val DEFAULT_SILENCE_PAUSE = 0.8
    const val DEFAULT_SILENCE_KEEP = 0.3

    val KEEPS = listOf(0.15, 0.3, 0.5)
    val MIN_PAUSES = listOf(0.5, 0.8, 1.2)
    val SILENCE_LEVELS = listOf("保守" to -35.0, "标准" to -30.0, "激进" to -25.0)

    /** The letters and characters a unit says, spaces and punctuation dropped. */
    fun normalized(text: String): String = text.filterNot { it.isWhitespace() || it in PUNCTUATION }

    fun isPunctuation(text: String): Boolean = normalized(text).isEmpty()

    /** The words of one transcribed sentence joined into one readable line. */
    fun lineText(words: List<TalkWord>, first: Int, last: Int): String = buildString {
        for (i in first..last) {
            val part = words.getOrNull(i)?.text?.trim().orEmpty()
            if (part.isEmpty()) continue
            if (isNotEmpty() && asciiLetterOrDigit(last()) && asciiLetterOrDigit(part.first())) append(' ')
            append(part)
        }
    }

    private fun asciiLetterOrDigit(c: Char): Boolean = c.code < 128 && c.isLetterOrDigit()

    /** The pauses of the transcript: gaps of at least [minPause] seconds, trimmed by [keep] at each side. */
    fun pauses(words: List<TalkWord>, minPause: Double, keep: Double): List<PauseMark> {
        val out = mutableListOf<PauseMark>()
        for (i in 0 until words.size - 1) {
            val gap = words[i + 1].start - words[i].end
            if (gap + 1e-9 < minPause) continue
            val from = words[i].end + keep
            val to = words[i + 1].start - keep
            if (to - from >= LEAST_CUT) out += PauseMark(i, gap, from, to)
        }
        return out
    }

    /**
     * Units that are breath or placeholder: a single 嗯/啊/呃 said before a
     * pause or a punctuation mark (or opening the speech), and a phrase
     * like 那个/就是说 standing alone between two pauses.
     */
    fun fillers(words: List<TalkWord>): Set<Int> {
        val out = mutableSetOf<Int>()
        if (words.isEmpty()) return out
        val content = words.indices.filter { normalized(words[it].text).isNotEmpty() }
        var previousBreath = -1
        for (i in content) {
            val norm = normalized(words[i].text)
            if (norm.length == 1 && norm in BREATHS) {
                if (quietBefore(words, i) || previousBreath == i - 1) out += i
                previousBreath = i
            } else {
                previousBreath = -1
            }
        }
        for (phrase in PHRASES) {
            var c = 0
            while (c < content.size) {
                var joined = ""
                var end = c - 1
                while (end + 1 < content.size) {
                    val next = end + 1
                    if (next > c && content[next] != content[next - 1] + 1) break
                    joined += normalized(words[content[next]].text)
                    if (joined.length > phrase.length) break
                    end = next
                    if (joined == phrase) break
                }
                if (end >= c && joined == phrase) {
                    val first = content[c]
                    val last = content[end]
                    if (quietBefore(words, first) && quietAfter(words, last)) {
                        for (k in c..end) out += content[k]
                    }
                    c = end + 1
                } else {
                    c++
                }
            }
        }
        return out
    }

    /**
     * Units said twice in a row by a stumble: adjacent copies of the same
     * word or short phrase inside a few seconds. The copy said first is
     * marked, the one said again is kept. A single repeated character is
     * only marked when it commonly starts a stumble (我我、就就) or was
     * said slowly, so 看看 and 慢慢 are left alone.
     */
    fun repeats(words: List<TalkWord>): Set<Int> {
        val out = mutableSetOf<Int>()
        val content = words.indices.filter { normalized(words[it].text).isNotEmpty() }
        if (content.size < 2) return out
        val steps = content.zipWithNext { a, b -> words[b].start - words[a].start }.filter { it > 0 }.sorted()
        val median = steps.getOrNull(steps.size / 2) ?: 0.2
        var c = 0
        while (c < content.size) {
            val maxN = minOf(4, (content.size - c) / 2)
            var matched = false
            for (n in maxN downTo 1) {
                val a = content.subList(c, c + n)
                val b = content.subList(c + n, c + 2 * n)
                if (!a.indices.all { normalized(words[a[it]].text) == normalized(words[b[it]].text) }) continue
                val span = words[b.last()].end - words[a.first()].start
                if (span > 3.0) continue
                if (n == 1) {
                    val norm = normalized(words[a[0]].text)
                    if (norm.length == 1 && norm !in STARTERS) {
                        val step = words[b[0]].start - words[a[0]].start
                        val slow = step >= maxOf(0.45, median * 1.8)
                        if (!slow) continue
                    }
                }
                for (i in a) out += i
                c += 2 * n
                matched = true
                break
            }
            if (!matched) c++
        }
        return out
    }

    /**
     * The spans to cut for the chosen [marked] units and [markedPauses],
     * in time order.
     *
     * Each chosen word is cut at its own start and end, each chosen pause
     * at the margins already trimmed into it. Two cuts whose gap holds no
     * kept speech are joined across the quiet between them, so the gap
     * does not survive as a clip of its own; a kept word in the gap keeps
     * them apart. A word edge is then stretched [WORD_PAD] into the quiet
     * beside it (never into a kept word) to cover the breath around a
     * word the timestamps leave outside it. A pause edge keeps its margin
     * and is not stretched.
     */
    fun spans(words: List<TalkWord>, marked: Set<Int>, pauses: List<PauseMark>, markedPauses: Set<Int>): List<Pair<Double, Double>> {
        val pieces = mutableListOf<CutPiece>()
        for (i in marked) {
            val word = words.getOrNull(i) ?: continue
            if (word.end > word.start) pieces += CutPiece(word.start, word.end, padLeft = true, padRight = true)
        }
        for (p in markedPauses) {
            val pause = pauses.getOrNull(p) ?: continue
            if (pause.to > pause.from) pieces += CutPiece(pause.from, pause.to, padLeft = false, padRight = false)
        }
        if (pieces.isEmpty()) return emptyList()
        // Speech nobody chose to cut: it bounds the bridges and the padding.
        val kept = words.indices
            .filter { i -> i !in marked && words[i].end > words[i].start && normalized(words[i].text).isNotEmpty() }
            .map { words[it].start to words[it].end }
        val joined = mutableListOf<CutPiece>()
        for (piece in pieces.sortedBy { it.from }) {
            val last = joined.lastOrNull()
            if (last == null) {
                joined += piece
                continue
            }
            val gap = piece.from - last.to
            val silentGap = kept.none { (start, end) -> end > last.to + 1e-9 && start < piece.from - 1e-9 }
            if (gap <= 0.02 || silentGap) {
                joined[joined.lastIndex] = CutPiece(
                    last.from,
                    maxOf(last.to, piece.to),
                    last.padLeft,
                    if (piece.to >= last.to) piece.padRight else last.padRight,
                )
            } else {
                joined += piece
            }
        }
        return joined.map { piece ->
            val from = if (piece.padLeft) {
                val bound = kept.filter { it.first < piece.from - 1e-9 }
                    .maxOfOrNull { minOf(it.second, piece.from) } ?: 0.0
                maxOf(0.0, piece.from - WORD_PAD, bound).coerceAtMost(piece.from)
            } else {
                piece.from
            }
            val to = if (piece.padRight) {
                val bound = kept.filter { it.second > piece.to + 1e-9 }
                    .minOfOrNull { maxOf(it.first, piece.to) }
                if (bound == null) piece.to + WORD_PAD else minOf(piece.to + WORD_PAD, bound)
            } else {
                piece.to
            }
            from to to
        }
    }

    /** Spans in order, the ones that touch or overlap joined into one. */
    fun merge(spans: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val out = mutableListOf<Pair<Double, Double>>()
        for ((from, to) in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && from <= last.second + 0.02) out[out.lastIndex] = last.first to maxOf(last.second, to)
            else out += from to to
        }
        return out
    }

    private fun gapBefore(words: List<TalkWord>, i: Int): Double =
        if (i <= 0) Double.MAX_VALUE else words[i].start - words[i - 1].end

    private fun gapAfter(words: List<TalkWord>, i: Int): Double =
        if (i >= words.lastIndex) Double.MAX_VALUE else words[i + 1].start - words[i].end

    private fun breakBefore(words: List<TalkWord>, i: Int): Boolean {
        if (i <= 0) return true
        val previous = words[i - 1].text
        val here = words[i].text
        return isPunctuation(previous) || isPunctuation(here) ||
            previous.trimEnd().lastOrNull()?.let { it in PUNCTUATION } == true ||
            here.trimStart().firstOrNull()?.let { it in PUNCTUATION } == true
    }

    private fun breakAfter(words: List<TalkWord>, i: Int): Boolean {
        if (i >= words.lastIndex) return true
        val here = words[i].text
        val next = words[i + 1].text
        return isPunctuation(here) || isPunctuation(next) ||
            here.trimEnd().lastOrNull()?.let { it in PUNCTUATION } == true ||
            next.trimStart().firstOrNull()?.let { it in PUNCTUATION } == true
    }

    private fun quietBefore(words: List<TalkWord>, i: Int): Boolean = gapBefore(words, i) >= ISOLATED || breakBefore(words, i)

    private fun quietAfter(words: List<TalkWord>, i: Int): Boolean = gapAfter(words, i) >= ISOLATED || breakAfter(words, i)
}
