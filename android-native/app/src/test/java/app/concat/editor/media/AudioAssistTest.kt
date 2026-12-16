// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.media

import app.concat.editor.api.BeatPoint
import app.concat.editor.api.Peaks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioAssistTest {
    private fun peaksWithPulses(seconds: Double, perSec: Int, pulseTimes: List<Double>, base: Float = 0.1f, peak: Float = 0.85f): Peaks {
        val count = (seconds * perSec).toInt()
        val min = FloatArray(count) { -base }
        val max = FloatArray(count) { base }
        for (t in pulseTimes) {
            val idx = (t * perSec).toInt()
            if (idx in 0 until count) {
                max[idx] = peak
                min[idx] = -peak
            }
        }
        return Peaks(min, max, perSec.toFloat())
    }

    @Test fun detectBeatsFindsClearPulsesAndRespectsSpacing() {
        val expected = listOf(1.0, 2.0, 3.0, 4.0, 5.0)
        val peaks = peaksWithPulses(6.0, 20, expected)
        val beats = AudioAssist.detectBeats(peaks, sourceStart = 0.0, clipDuration = 6.0, sensitivity = 1)
        assertEquals(expected.size, beats.size)
        for (i in expected.indices) {
            assertEquals(expected[i], beats[i], 0.06)
        }
    }

    @Test fun detectBeatsReturnsEmptyOnSilence() {
        val silent = Peaks(FloatArray(120), FloatArray(120), 20f)
        val beats = AudioAssist.detectBeats(silent, sourceStart = 0.0, clipDuration = 6.0, sensitivity = 2)
        assertTrue(beats.isEmpty())
    }

    @Test fun detectBeatsSensitivityControlsDensity() {
        // Pulses every 0.3s: sparse (0.65s gap) picks fewer than dense (0.24s gap).
        val pulses = (1..15).map { it * 0.35 }
        val peaks = peaksWithPulses(6.0, 20, pulses, base = 0.12f, peak = 0.9f)
        val sparse = AudioAssist.detectBeats(peaks, 0.0, 6.0, sensitivity = 0)
        val dense = AudioAssist.detectBeats(peaks, 0.0, 6.0, sensitivity = 2)
        assertTrue("dense (${dense.size}) should find more beats than sparse (${sparse.size})", dense.size > sparse.size)
    }

    @Test fun duckingKeysDipDuringSpeechAndRecoverAfter() {
        val keys = AudioAssist.duckingKeys(
            clipStart = 0.0,
            clipDuration = 10.0,
            speechSpans = listOf(2.0 to 5.0),
            baseVolume = 0.8,
            duckRatio = 0.25,
            rampSeconds = 0.25,
        )
        assertTrue(keys.size >= 5)
        // Starts at base volume, dips to 0.2 at 2.0s..5.0s, recovers to 0.8.
        assertEquals(0.8, keys.first().second, 1e-3)
        assertTrue(keys.any { kotlin.math.abs(it.first - 0.2) < 0.01 && kotlin.math.abs(it.second - 0.2) < 1e-3 })
        assertTrue(keys.any { kotlin.math.abs(it.first - 0.5) < 0.01 && kotlin.math.abs(it.second - 0.2) < 1e-3 })
        assertEquals(0.8, keys.last().second, 1e-3)
    }

    @Test fun duckingKeysRecoverOnLongBgmTracks() {
        val keys = AudioAssist.duckingKeys(
            clipStart = 0.0,
            clipDuration = 300.0,
            speechSpans = listOf(10.0 to 20.0),
            baseVolume = 1.0,
            duckRatio = 0.25,
            rampSeconds = 0.25,
        )
        assertTrue(keys.any { kotlin.math.abs(it.second - 1.0) < 1e-3 && it.first >= (20.25 / 300.0) - 1e-6 && it.first < 0.99 })
        assertEquals(1.0, keys.last().second, 1e-3)
    }

    @Test fun duckingKeysSkipsNearSilentBgm() {
        val keys = AudioAssist.duckingKeys(
            clipStart = 0.0,
            clipDuration = 30.0,
            speechSpans = listOf(2.0 to 5.0),
            baseVolume = 0.0,
            duckRatio = 0.25,
        )
        assertTrue(keys.isEmpty())
    }

    @Test fun detectBeatsHandlesFlatTopClippedPulses() {
        val count = 120 // 6s at 20/s
        val max = FloatArray(count) { 0.1f }
        val min = FloatArray(count) { -0.1f }
        // Flat-top 3-bucket (150ms) clipped kick drums at 1.0s and 3.0s
        for (start in listOf(20, 60)) {
            for (k in 0..2) {
                max[start + k] = 1.0f
                min[start + k] = -1.0f
            }
        }
        val beats = AudioAssist.detectBeats(Peaks(min, max, 20f), 0.0, 6.0, sensitivity = 1)
        assertEquals(2, beats.size)
        assertEquals(1.0, beats[0], 0.06)
        assertEquals(3.0, beats[1], 0.06)
    }

    @Test fun detectBeatsKeepsStrongestAcrossWholeSongWhenCapped() {
        val pulses = (1..20).map { it * 0.5 }
        val peaks = peaksWithPulses(11.0, 20, pulses, base = 0.1f, peak = 0.7f)
        // Boost the last pulse (10.0s) so it must survive a maxMarkers = 5 cap.
        val lastIdx = (10.0 * 20).toInt()
        peaks.max[lastIdx] = 1.0f
        peaks.min[lastIdx] = -1.0f
        val beats = AudioAssist.detectBeats(peaks, 0.0, 11.0, sensitivity = 2, maxMarkers = 5)
        assertEquals(5, beats.size)
        assertTrue(beats.last() > 9.5)
    }

    @Test fun speechSpansMergeShortGapsAcrossWords() {
        val count = 100 // 5s at 20/s
        val max = FloatArray(count) { i ->
            val t = i / 20.0
            if ((t in 1.0..2.0) || (t in 2.3..3.5)) 0.4f else 0.0f
        }
        val min = FloatArray(count) { -max[it] }
        val peaks = Peaks(min, max, 20f)
        val source = Silence.Source("talk.mp4", start = 0.0, duration = 5.0, sourceStart = 0.0, speed = 1.0)
        val spans = AudioAssist.speechSpans(listOf(source), { peaks }, mergeGap = 0.6)
        assertEquals(1, spans.size)
        assertEquals(1.0, spans[0].first, 0.06)
        assertEquals(3.5, spans[0].second, 0.06)
    }

    @Test fun selectNeuralBeatsFiltersDownbeatsAndRespectsClipWindow() {
        val raw = (0 until 16).map { i ->
            BeatPoint(time = 1.0 + i * 0.5, confidence = 0.9f, downbeat = i % 4 == 0)
        }
        // Clip spans source 2.0..6.0 (duration 4.0s at 1x)
        val bars = AudioAssist.selectNeuralBeats(raw, sourceStart = 2.0, clipDuration = 4.0, speed = 1.0, sensitivity = 0)
        val all = AudioAssist.selectNeuralBeats(raw, sourceStart = 2.0, clipDuration = 4.0, speed = 1.0, sensitivity = 2)
        assertTrue(bars.isNotEmpty())
        assertTrue(bars.all { it.second })
        assertTrue(all.size > bars.size)
        assertTrue(all.all { it.first in 0.05..3.95 })
    }
}
