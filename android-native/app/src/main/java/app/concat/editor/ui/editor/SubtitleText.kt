// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

/**
 * SRT and WebVTT conversion. The engine reads and writes SRT only, so a
 * VTT file is turned into SRT on the way in and back on the way out.
 */
internal object SubtitleText {
    /** A WebVTT file's cues as SubRip, numbered from one. */
    fun vttToSrt(text: String): String {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = StringBuilder()
        var number = 1
        var i = 0
        // The header and its metadata run to the first blank line.
        if (lines.firstOrNull()?.trim()?.startsWith("WEBVTT", ignoreCase = true) == true) {
            i = 1
            while (i < lines.size && lines[i].isNotBlank()) i++
        }
        while (i < lines.size) {
            while (i < lines.size && lines[i].isBlank()) i++
            if (i >= lines.size) break
            val block = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank()) {
                block += lines[i]
                i++
            }
            val timingAt = block.indexOfFirst { it.contains("-->") }
            if (timingAt < 0) continue
            val start = vttTime(block[timingAt].substringBefore("-->")) ?: continue
            val end = vttTime(block[timingAt].substringAfter("-->")) ?: continue
            val body = block.drop(timingAt + 1).joinToString("\n") { plain(it) }.trim()
            if (body.isEmpty()) continue
            out.append(number++).append('\n')
            out.append(start).append(" --> ").append(end).append('\n')
            out.append(body).append("\n\n")
        }
        return out.toString()
    }

    /** A SubRip file's cues as WebVTT, without their numbers. */
    fun srtToVtt(text: String): String {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = StringBuilder("WEBVTT\n\n")
        var i = 0
        while (i < lines.size) {
            while (i < lines.size && lines[i].isBlank()) i++
            if (i >= lines.size) break
            val block = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank()) {
                block += lines[i]
                i++
            }
            val timingAt = block.indexOfFirst { it.contains("-->") }
            if (timingAt < 0) continue
            val parts = block[timingAt].split("-->", limit = 2)
            if (parts.size != 2) continue
            val start = parts[0].trim().replace(',', '.')
            val end = parts[1].trim().split(Regex("\\s+")).first().replace(',', '.')
            val body = block.drop(timingAt + 1).joinToString("\n").trim()
            if (body.isEmpty()) continue
            out.append(start).append(" --> ").append(end).append('\n')
            out.append(body).append("\n\n")
        }
        return out.toString()
    }

    /** `00:01.000` or `00:00:01.000`, with any cue settings after it, as `00:00:01,000`. */
    private fun vttTime(raw: String): String? {
        val value = raw.trim().split(Regex("\\s+")).firstOrNull()?.replace(',', '.') ?: return null
        val parts = value.split(':')
        val hours: Int
        val minutes: Int
        val seconds: String
        when (parts.size) {
            3 -> {
                hours = parts[0].toIntOrNull() ?: return null
                minutes = parts[1].toIntOrNull() ?: return null
                seconds = parts[2]
            }
            2 -> {
                hours = 0
                minutes = parts[0].toIntOrNull() ?: return null
                seconds = parts[1]
            }
            else -> return null
        }
        val whole = seconds.substringBefore('.').toIntOrNull() ?: return null
        val millis = seconds.substringAfter('.', "").padEnd(3, '0').take(3).ifEmpty { "000" }
        return "%02d:%02d:%02d,%s".format(hours, minutes, whole, millis)
    }

    /** VTT's cue tags and entities, as the plain text SRT carries. */
    private fun plain(line: String): String = line
        .replace(Regex("<[^>]*>"), "")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
}
