// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.media

import app.concat.editor.api.Peaks
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Where a film's own sound goes quiet long enough to take out, found from
 * the waveform (`media.peaks`) rather than from the captions: the pauses
 * between sentences, the thinking spaces, the dead air before and after.
 *
 * Only the sound the picture lane plays is read. A source that is quiet
 * from end to end is left whole - its picture is still wanted - and a
 * clip whose speed graph bends is left alone, since its file time cannot
 * be mapped onto the timeline by one factor.
 */
object Silence {
    /** One video clip's stretch of a file, as the timeline places it. */
    data class Source(
        /** The file whose sound the clip plays. */
        val file: String,
        /** Where the clip begins on the timeline. */
        val start: Double,
        /** How long it runs there, in timeline seconds. */
        val duration: Double,
        /** The file time the clip's first frame comes from. */
        val sourceStart: Double,
        /** How much file time one timeline second covers. */
        val speed: Double,
        /** A speed graph bends that factor, so the clip is left alone. */
        val curved: Boolean = false,
    )

    /** A stretch of the timeline to take out: [from] up to, not including, [to]. */
    data class Cut(val from: Double, val to: Double)

    /**
     * The quiet stretches of a source's [from]..[to], in its own time: runs
     * where every bucket stays under [threshold] (an amplitude, see
     * [amplitude]) and which last at least [minPause] seconds.
     */
    fun quiet(peaks: Peaks, from: Double, to: Double, threshold: Float, minPause: Double): List<Pair<Double, Double>> {
        val per = peaks.perSecond.toDouble()
        val count = min(peaks.min.size, peaks.max.size)
        if (per <= 0.0 || count == 0 || to <= from) return emptyList()
        val first = (from * per).toInt().coerceIn(0, count)
        val last = ceil(to * per).toInt().coerceIn(first, count)
        val runs = mutableListOf<Pair<Double, Double>>()
        var began = -1
        for (bucket in first until last) {
            val loud = max(abs(peaks.min[bucket]), peaks.max[bucket])
            if (loud < threshold) {
                if (began < 0) began = bucket
            } else if (began >= 0) {
                if (bucket.toDouble() / per - began / per >= minPause) runs += began / per to bucket / per
                began = -1
            }
        }
        if (began >= 0 && last.toDouble() / per - began / per >= minPause) runs += began / per to last.toDouble() / per
        return runs
    }

    /**
     * The stretches of the timeline to cut, latest first, so a caller can
     * take them out one by one without the earlier cuts moving the later
     * ones. [keep] seconds of sound stay at each side of a cut that meets
     * speech; an end that is already the clip's edge keeps none, so a
     * silent tail leaves nothing behind.
     */
    fun plan(
        sources: List<Source>,
        peaksFor: (String) -> Peaks?,
        threshold: Float,
        minPause: Double,
        keep: Double = KEEP,
    ): List<Cut> {
        val spans = mutableListOf<Pair<Double, Double>>()
        for (source in sources) {
            if (source.curved || source.duration <= 0.0 || source.speed <= 0.0) continue
            val peaks = peaksFor(source.file) ?: continue
            val sourceTo = source.sourceStart + source.duration * source.speed
            val quiet = quiet(peaks, source.sourceStart, sourceTo, threshold, minPause)
            if (quiet.isEmpty()) continue
            // Quiet from the first frame to the last is a silent picture,
            // not a pause in one: cutting it would take the picture too.
            if (quiet.any { (a, b) -> a <= source.sourceStart + EDGE && b >= sourceTo - EDGE }) continue
            for ((a, b) in quiet) {
                val from = if (a <= source.sourceStart + EDGE) {
                    source.start
                } else {
                    source.start + (a - source.sourceStart) / source.speed + keep
                }
                val to = if (b >= sourceTo - EDGE) {
                    source.start + source.duration
                } else {
                    source.start + (b - source.sourceStart) / source.speed - keep
                }
                val lo = max(from, source.start)
                val hi = min(to, source.start + source.duration)
                if (hi - lo >= LEAST) spans += lo to hi
            }
        }
        return joined(spans).sortedByDescending { it.first }.map { Cut(it.first, it.second) }
    }

    /** The level under which a bucket counts as quiet, as an amplitude in 0..1. */
    fun amplitude(decibels: Double): Float = 10.0.pow(decibels / 20.0).toFloat()

    /** Spans in order, the ones that touch or overlap joined into one. */
    private fun joined(spans: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val out = mutableListOf<Pair<Double, Double>>()
        for (span in spans.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && span.first <= last.second + GAP) out[out.lastIndex] = last.first to max(last.second, span.second)
            else out += span
        }
        return out
    }

    /** A cut shorter than this would not be worth the ripple. */
    private const val LEAST = 0.05

    /** How near a clip's edge a quiet run must reach to count as touching it. */
    private const val EDGE = 1e-3

    /** Spans this close are one cut. */
    private const val GAP = 0.02

    /** The breath kept at either side of a cut that meets speech. */
    const val KEEP = 0.15
}

/** What a silence search found: the cuts, latest first, and the seconds they take out. */
data class SilenceFound(val cuts: List<Silence.Cut>) {
    val saved: Double = cuts.sumOf { it.to - it.from }
}
