// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import org.json.JSONArray
import org.json.JSONObject

/** A caption's line cut after each sentence mark, the marks kept; blank pieces dropped. */
internal fun captionSentences(text: String): List<String> {
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    for (ch in text) {
        if (ch.isWhitespace()) {
            if (current.isNotEmpty() && current.last() != ' ') current.append(' ')
            continue
        }
        current.append(ch)
        if (ch in "。！？；!?;…") {
            val piece = current.toString().trim()
            if (piece.any { it.isLetterOrDigit() }) parts += piece
            current.clear()
        }
    }
    val rest = current.toString().trim()
    if (rest.any { it.isLetterOrDigit() }) parts += rest
    return parts
}

/** Full-width letters and digits back to half, Chinese punctuation made full, stray spaces squeezed. */
internal fun tidyPunctuation(text: String): String {
    fun han(c: Char) = c in '一'..'鿿'
    val chars = text.toCharArray()
    val out = StringBuilder(chars.size)
    for ((i, ch) in chars.withIndex()) {
        val prev = chars.getOrNull(i - 1)
        val next = chars.getOrNull(i + 1)
        val nearHan = (prev != null && han(prev)) || (next != null && han(next))
        val mapped = when {
            ch == '　' -> ' '
            ch in '０'..'９' -> '0' + (ch - '０')
            ch in 'Ａ'..'Ｚ' -> 'A' + (ch - 'Ａ')
            ch in 'ａ'..'ｚ' -> 'a' + (ch - 'ａ')
            nearHan && ch == ',' -> '，'
            nearHan && ch == '.' && !(prev?.isDigit() == true && next?.isDigit() == true) -> '。'
            nearHan && ch == '?' -> '？'
            nearHan && ch == '!' -> '！'
            nearHan && ch == ':' -> '：'
            nearHan && ch == ';' -> '；'
            else -> ch
        }
        if (mapped == ' ') {
            if (out.isEmpty() || out.last() == ' ') continue
            if (han(out.last()) || (next != null && han(next))) continue
        }
        out.append(mapped)
    }
    return out.toString().trim()
}

/** One character range [start, end) to emphasize inside a caption line (F-W9). */
internal data class HighlightSpan(val start: Int, val end: Int)

private val NUMBER_PATTERN = Regex("\\d+(?:\\.\\d+)?(?:%|倍|万|亿|元|块|秒|分钟|小时|天|年|岁|公里|米)?")
private val QUOTE_PATTERN = Regex("“[^”]{1,24}”|「[^」]{1,24}」|『[^』]{1,24}』|《[^》]{1,24}》|\"[^\"]{1,24}\"")

/**
 * Finds non-overlapping, sorted highlight spans inside [text] matching custom
 * [keywords] (case-insensitive), numbers/percentages, and/or quoted phrases.
 */
internal fun findHighlightSpans(
    text: String,
    keywords: List<String>,
    highlightNumbers: Boolean = false,
    highlightQuotes: Boolean = false,
): List<HighlightSpan> {
    if (text.isEmpty()) return emptyList()
    val raw = mutableListOf<HighlightSpan>()

    val cleanKeywords = keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleanKeywords.isNotEmpty()) {
        val lower = text.lowercase()
        for (kw in cleanKeywords) {
            val needle = kw.lowercase()
            var from = 0
            while (from < lower.length) {
                val idx = lower.indexOf(needle, from)
                if (idx < 0) break
                raw += HighlightSpan(idx, idx + needle.length)
                from = idx + needle.length
            }
        }
    }
    if (highlightNumbers) {
        for (m in NUMBER_PATTERN.findAll(text)) {
            raw += HighlightSpan(m.range.first, m.range.last + 1)
        }
    }
    if (highlightQuotes) {
        for (m in QUOTE_PATTERN.findAll(text)) {
            raw += HighlightSpan(m.range.first, m.range.last + 1)
        }
    }
    if (raw.isEmpty()) return emptyList()
    val sorted = raw.sortedWith(compareBy<HighlightSpan> { it.start }.thenByDescending { it.end })
    val merged = mutableListOf<HighlightSpan>()
    for (span in sorted) {
        val prev = merged.lastOrNull()
        if (prev != null && span.start < prev.end) {
            if (span.end > prev.end) merged[merged.lastIndex] = HighlightSpan(prev.start, span.end)
        } else {
            merged += span
        }
    }
    return merged
}

/** Splits a user keyword box by whitespace, commas, semicolons, or Chinese pauses. */
internal fun parseKeywords(input: String): List<String> =
    input.split(Regex("[\\s,，、;；]+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/** Pure interval merge for S-02 (JVM-testable without org.json stub). */
internal fun mergeHighlightSpans(
    firstText: String,
    firstSpans: List<HighlightSpan>,
    secondText: String,
    secondSpans: List<HighlightSpan>,
    separator: String = "\n",
): List<HighlightSpan> {
    val out = mutableListOf<HighlightSpan>()
    val hasFirst = firstText.isNotBlank()
    val hasSecond = secondText.isNotBlank()
    if (hasFirst) {
        for (sp in firstSpans) {
            val s = sp.start.coerceIn(0, firstText.length)
            val e = sp.end.coerceIn(0, firstText.length)
            if (e > s) out += HighlightSpan(s, e)
        }
    }
    if (hasSecond) {
        val offset = if (hasFirst) firstText.length + separator.length else 0
        for (sp in secondSpans) {
            val s = sp.start.coerceIn(0, secondText.length)
            val e = sp.end.coerceIn(0, secondText.length)
            if (e > s) out += HighlightSpan(s + offset, e + offset)
        }
    }
    return out
}

/** Pure interval remap across `content.replace(find, replacement)` (S-02). */
internal fun remapSpansForReplace(
    content: String,
    find: String,
    replacement: String,
    spans: List<HighlightSpan>,
): List<HighlightSpan?> {
    if (spans.isEmpty() || find.isEmpty()) return spans
    val hits = mutableListOf<Int>()
    var cursor = 0
    while (cursor <= content.length - find.length) {
        val idx = content.indexOf(find, cursor)
        if (idx < 0) break
        hits += idx
        cursor = idx + find.length
    }
    if (hits.isEmpty()) return spans
    val delta = replacement.length - find.length
    val newLen = content.length + hits.size * delta
    fun mapPos(pos: Int, isEnd: Boolean): Int {
        var shift = 0
        for (h in hits) {
            val hEnd = h + find.length
            when {
                hEnd <= pos -> shift += delta
                h < pos && pos < hEnd -> {
                    return (h + shift + if (isEnd) replacement.length else 0).coerceIn(0, newLen)
                }
                else -> break
            }
        }
        return (pos + shift).coerceIn(0, newLen)
    }
    return spans.map { sp ->
        if (sp.start < 0 || sp.end <= sp.start) {
            null
        } else {
            val ns = mapPos(sp.start, isEnd = false)
            val ne = mapPos(sp.end, isEnd = true)
            if (ne > ns) HighlightSpan(ns, ne) else null
        }
    }
}

/** Pure interval split across resegmented sentence [parts] (S-02). */
internal fun remapSpansForResegment(
    content: String,
    parts: List<String>,
    spans: List<HighlightSpan>,
): List<List<Pair<Int, HighlightSpan>>> {
    if (spans.isEmpty()) return List(parts.size) { emptyList() }
    val ranges = mutableListOf<IntRange>()
    var cursor = 0
    for (part in parts) {
        val idx = content.indexOf(part, cursor)
        if (idx >= 0) {
            ranges += idx until (idx + part.length)
            cursor = idx + part.length
        } else {
            ranges += -1..-2
        }
    }
    return ranges.map { range ->
        if (range.isEmpty()) {
            emptyList()
        } else {
            buildList {
                spans.forEachIndexed { i, sp ->
                    if (sp.start >= 0 && sp.end > sp.start) {
                        val ns = maxOf(sp.start, range.first) - range.first
                        val ne = minOf(sp.end, range.last + 1) - range.first
                        if (ne > ns) add(i to HighlightSpan(ns, ne))
                    }
                }
            }
        }
    }
}

/**
 * S-02: Preserves both captions' emphasis runs when merging [firstText] and [secondText].
 */
internal fun mergeCaptionRuns(
    firstText: String,
    firstRuns: JSONArray?,
    secondText: String,
    secondRuns: JSONArray?,
    separator: String = "\n",
): JSONArray {
    val out = JSONArray()
    val hasFirst = firstText.isNotBlank()
    val hasSecond = secondText.isNotBlank()
    if (hasFirst && firstRuns != null) {
        for (i in 0 until firstRuns.length()) {
            val run = firstRuns.optJSONObject(i) ?: continue
            val s = run.optInt("start", -1).coerceIn(0, firstText.length)
            val e = run.optInt("end", -1).coerceIn(0, firstText.length)
            if (e > s) out.put(JSONObject(run.toString()).put("start", s).put("end", e))
        }
    }
    if (hasSecond && secondRuns != null) {
        val offset = if (hasFirst) firstText.length + separator.length else 0
        for (i in 0 until secondRuns.length()) {
            val run = secondRuns.optJSONObject(i) ?: continue
            val s = run.optInt("start", -1).coerceIn(0, secondText.length)
            val e = run.optInt("end", -1).coerceIn(0, secondText.length)
            if (e > s) out.put(JSONObject(run.toString()).put("start", s + offset).put("end", e + offset))
        }
    }
    return out
}

/**
 * S-02: Remaps character-offset emphasis runs across all non-overlapping occurrences
 * of [find] replaced by [replacement].
 */
internal fun remapRunsForReplace(
    content: String,
    find: String,
    replacement: String,
    runs: JSONArray?,
): JSONArray {
    val out = JSONArray()
    if (runs == null || runs.length() == 0 || find.isEmpty()) return out
    val sourceObjs = (0 until runs.length()).mapNotNull { runs.optJSONObject(it) }
    val spans = sourceObjs.map { HighlightSpan(it.optInt("start", -1), it.optInt("end", -1)) }
    val remapped = remapSpansForReplace(content, find, replacement, spans)
    remapped.forEachIndexed { idx, mapped ->
        if (mapped != null) {
            out.put(JSONObject(sourceObjs[idx].toString()).put("start", mapped.start).put("end", mapped.end))
        }
    }
    return out
}

/**
 * S-02: Splits a caption's emphasis runs across resegmented sentence [parts].
 */
internal fun remapRunsForResegment(
    content: String,
    parts: List<String>,
    runs: JSONArray?,
): List<JSONArray> {
    if (runs == null || runs.length() == 0) return List(parts.size) { JSONArray() }
    val sourceObjs = (0 until runs.length()).mapNotNull { runs.optJSONObject(it) }
    val spans = sourceObjs.map { HighlightSpan(it.optInt("start", -1), it.optInt("end", -1)) }
    return remapSpansForResegment(content, parts, spans).map { list ->
        JSONArray().apply {
            for ((idx, mapped) in list) {
                put(JSONObject(sourceObjs[idx].toString()).put("start", mapped.start).put("end", mapped.end))
            }
        }
    }
}
