// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.media

import app.concat.editor.api.BeatPoint
import app.concat.editor.api.Peaks
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Pure audio-waveform utilities backed by `media.peaks` (20 buckets/sec):
 * - F-W7: detecting speech segments across sources and generating smooth BGM ducking volume keyframes.
 * - F-W8: detecting rhythmic energy onset peaks to place beat markers on audio/video clips.
 */
object AudioAssist {
    /**
     * Timeline intervals where speech/voice energy exceeds [thresholdDb].
     * Short pauses under [mergeGap] are bridged so background music stays steady across words.
     */
    fun speechSpans(
        sources: List<Silence.Source>,
        peaksFor: (String) -> Peaks?,
        thresholdDb: Double = -30.0,
        minSpeech: Double = 0.15,
        mergeGap: Double = 0.6,
    ): List<Pair<Double, Double>> {
        val threshold = Silence.amplitude(thresholdDb)
        val raw = mutableListOf<Pair<Double, Double>>()
        for (source in sources) {
            if (source.curved || source.duration <= 0.0 || source.speed <= 0.0) continue
            val peaks = peaksFor(source.file) ?: continue
            val per = peaks.perSecond.toDouble()
            val count = min(peaks.min.size, peaks.max.size)
            if (per <= 0.0 || count == 0) continue
            val from = source.sourceStart
            val to = source.sourceStart + source.duration * source.speed
            val first = (from * per).toInt().coerceIn(0, count)
            val last = ceil(to * per).toInt().coerceIn(first, count)
            var began = -1
            for (b in first until last) {
                val loud = max(abs(peaks.min[b]), abs(peaks.max[b]))
                if (loud >= threshold) {
                    if (began < 0) began = b
                } else if (began >= 0) {
                    val s = source.start + (began / per - from) / source.speed
                    val e = source.start + (b / per - from) / source.speed
                    val lo = max(s, source.start)
                    val hi = min(e, source.start + source.duration)
                    if (hi - lo >= minSpeech) raw += lo to hi
                    began = -1
                }
            }
            if (began >= 0) {
                val s = source.start + (began / per - from) / source.speed
                val e = source.start + (last / per - from) / source.speed
                val lo = max(s, source.start)
                val hi = min(e, source.start + source.duration)
                if (hi - lo >= minSpeech) raw += lo to hi
            }
        }
        return mergeSpans(raw, mergeGap)
    }

    /**
     * Volume keyframes (`at` in 0..1 of the clip, linear volume gain) that duck a BGM clip
     * from [baseVolume] down to `baseVolume * duckRatio` wherever [speechSpans] overlap it.
     */
    fun duckingKeys(
        clipStart: Double,
        clipDuration: Double,
        speechSpans: List<Pair<Double, Double>>,
        baseVolume: Double,
        duckRatio: Double = 0.25,
        rampSeconds: Double = 0.25,
    ): List<Pair<Double, Double>> {
        if (clipDuration <= 0.05 || speechSpans.isEmpty()) return emptyList()
        if (baseVolume <= 0.01) return emptyList()
        val clipEnd = clipStart + clipDuration
        val base = baseVolume
        val ducked = (base * duckRatio.coerceIn(0.05, 0.9)).coerceAtLeast(0.0)
        // Clip spans to this BGM clip and merge spans too close for a full ramp up/down.
        val clipped = speechSpans.mapNotNull { (s, e) ->
            val lo = max(s, clipStart)
            val hi = min(e, clipEnd)
            if (hi - lo >= 0.05) lo to hi else null
        }
        val active = mergeSpans(clipped, rampSeconds * 2.2)
        if (active.isEmpty()) return emptyList()

        // P0-1: Use an ~10ms time-based guard rather than a fixed share delta so long
        // BGM tracks (> 167s) never merge ramp-up/down transitions onto distant steps.
        val minTimeGap = 0.01
        val points = mutableListOf<Pair<Double, Double>>()
        var lastTime = -1e9
        fun addPoint(timelineTime: Double, gain: Double) {
            val clampedTime = timelineTime.coerceIn(clipStart, clipEnd)
            val share = ((clampedTime - clipStart) / clipDuration).coerceIn(0.0, 1.0)
            // Keep `points` monotonically non-decreasing in timeline time so `lastTime`
            // always reflects the point just appended rather than out-of-order/clamped points.
            if (clampedTime < lastTime - 1e-6) return
            if (points.isNotEmpty() && abs(clampedTime - lastTime) < minTimeGap) {
                points[points.lastIndex] = share to min(points.last().second, gain)
            } else {
                points += share to gain
            }
            lastTime = clampedTime
        }

        val firstStart = active.first().first
        if (firstStart > clipStart + 0.02) {
            addPoint(clipStart, base)
        }
        for ((s, e) in active) {
            val lead = s - rampSeconds
            if (lead > clipStart + 0.01) {
                addPoint(lead, base)
                addPoint(s, ducked)
            } else {
                addPoint(clipStart, ducked)
            }
            val tail = e + rampSeconds
            if (tail < clipEnd - 0.01) {
                addPoint(e, ducked)
                addPoint(tail, base)
            } else {
                addPoint(clipEnd, ducked)
            }
        }
        val lastEnd = active.last().second
        if (lastEnd + rampSeconds < clipEnd - 0.02) {
            addPoint(clipEnd, base)
        }
        return points
    }

    /**
     * Detects rhythmic beat positions (seconds from clip start) from waveform [peaks].
     * [sensitivity]: 0 = sparse (heavy beats), 1 = standard, 2 = dense.
     */
    fun detectBeats(
        peaks: Peaks,
        sourceStart: Double,
        clipDuration: Double,
        speed: Double = 1.0,
        sensitivity: Int = 1,
        maxMarkers: Int = 160,
    ): List<Double> {
        val per = peaks.perSecond.toDouble()
        val count = min(peaks.min.size, peaks.max.size)
        if (per <= 0.0 || count < 4 || clipDuration <= 0.1 || speed <= 0.0) return emptyList()

        val from = sourceStart.coerceAtLeast(0.0)
        val to = from + clipDuration * speed
        val first = (from * per).toInt().coerceIn(0, count - 1)
        val last = ceil(to * per).toInt().coerceIn(first, count)
        val len = last - first
        if (len < 4) return emptyList()

        val energy = FloatArray(len) { idx ->
            val b = first + idx
            max(abs(peaks.min[b]), abs(peaks.max[b]))
        }
        val maxEnergy = energy.maxOrNull() ?: 0f
        if (maxEnergy < 0.06f) return emptyList()

        val (minGapSec, ratio, floorRel, fluxRel) = when (sensitivity.coerceIn(0, 2)) {
            0 -> BeatParams(minGapSec = 0.65, ratio = 1.55f, floorRel = 0.38f, fluxRel = 0.14f)
            2 -> BeatParams(minGapSec = 0.24, ratio = 1.18f, floorRel = 0.18f, fluxRel = 0.06f)
            else -> BeatParams(minGapSec = 0.40, ratio = 1.32f, floorRel = 0.26f, fluxRel = 0.10f)
        }
        val floor = max(0.06f, maxEnergy * floorRel)
        val fluxMin = max(0.02f, maxEnergy * fluxRel)
        val halfWin = max(4, (per * 0.6).toInt())

        // Prefix sums for O(n) local mean energy.
        val prefix = FloatArray(len + 1)
        for (i in 0 until len) prefix[i + 1] = prefix[i] + energy[i]

        val candidates = mutableListOf<Pair<Double, Float>>()
        var lastBeat = -1e9
        for (i in 1 until len - 1) {
            val e = energy[i]
            if (e < floor) continue
            // P1-3: Capture both sharp peaks and leading edge of flat-top/clipped beats.
            if (e <= energy[i - 1] || e < energy[i + 1]) continue
            val backStart = max(0, i - 3)
            var prevBase = energy[i - 1]
            for (k in backStart until i) {
                if (energy[k] < prevBase) prevBase = energy[k]
            }
            val flux = e - prevBase
            if (flux < fluxMin) continue

            val wLo = max(0, i - halfWin)
            val wHi = min(len, i + halfWin + 1)
            val mean = (prefix[wHi] - prefix[wLo]) / (wHi - wLo).coerceAtLeast(1)
            if (e < mean * ratio) continue

            val sourceTime = (first + i) / per
            val clipTime = (sourceTime - from) / speed
            if (clipTime < 0.05 || clipTime > clipDuration - 0.05) continue
            if (clipTime - lastBeat < minGapSec) continue
            candidates += clipTime to (e * 0.6f + flux * 0.4f)
            lastBeat = clipTime
        }
        return if (candidates.size <= maxMarkers) {
            candidates.map { it.first }
        } else {
            // P1-3: Keep the strongest beats across the entire track, then restore chronological order.
            candidates
                .sortedByDescending { it.second }
                .take(maxMarkers)
                .map { it.first }
                .sorted()
        }
    }

    /**
     * Maps neural Beat This! detections onto a clip's timeline span and filters
     * by density:
     * - 0 (bar / downbeats): downbeats only (falls back to every 2nd beat if none).
     * - 1 (standard): every second beat when dense (median gap < 0.45s), else all beats.
     * - 2 (all beats): every detected beat.
     */
    fun selectNeuralBeats(
        beats: List<BeatPoint>,
        sourceStart: Double,
        clipDuration: Double,
        speed: Double = 1.0,
        sensitivity: Int = 1,
        maxMarkers: Int = 240,
    ): List<Pair<Double, Boolean>> {
        if (beats.isEmpty() || clipDuration <= 0.1 || speed <= 0.0) return emptyList()
        val from = sourceStart.coerceAtLeast(0.0)
        val inClip = beats.mapNotNull { b ->
            val at = (b.time - from) / speed
            if (at >= 0.05 && at <= clipDuration - 0.05) Triple(at, b.downbeat, b.confidence) else null
        }.sortedBy { it.first }
        if (inClip.isEmpty()) return emptyList()
        val picked = when (sensitivity.coerceIn(0, 2)) {
            0 -> {
                val bars = inClip.filter { it.second }
                bars.ifEmpty { inClip.filterIndexed { i, _ -> i % 2 == 0 } }
            }
            1 -> {
                val gaps = inClip.zipWithNext { a, b -> b.first - a.first }.sorted()
                val medianGap = gaps.getOrNull(gaps.size / 2) ?: 0.6
                if (medianGap < 0.45) inClip.filterIndexed { i, _ -> i % 2 == 0 } else inClip
            }
            else -> inClip
        }
        return if (picked.size <= maxMarkers) {
            picked.map { it.first to it.second }
        } else {
            val stride = picked.size.toDouble() / maxMarkers
            (0 until maxMarkers).map { i ->
                val item = picked[(i * stride).toInt().coerceIn(0, picked.lastIndex)]
                item.first to item.second
            }
        }
    }

    private data class BeatParams(
        val minGapSec: Double,
        val ratio: Float,
        val floorRel: Float,
        val fluxRel: Float,
    )

    private fun mergeSpans(spans: List<Pair<Double, Double>>, gap: Double): List<Pair<Double, Double>> {
        if (spans.isEmpty()) return emptyList()
        val out = mutableListOf<Pair<Double, Double>>()
        for (span in spans.sortedBy { it.first }) {
            val prev = out.lastOrNull()
            if (prev != null && span.first <= prev.second + gap) {
                out[out.lastIndex] = prev.first to max(prev.second, span.second)
            } else {
                out += span
            }
        }
        return out
    }
}
