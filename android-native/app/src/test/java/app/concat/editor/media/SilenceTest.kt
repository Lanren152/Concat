// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.media

import app.concat.editor.api.Peaks
import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceTest {
    /** A waveform of [seconds] at ten buckets a second, quiet except in [loud]. */
    private fun wave(seconds: Double, loud: List<Pair<Double, Double>>): Peaks {
        val count = (seconds * 10).toInt()
        val min = FloatArray(count)
        val max = FloatArray(count)
        for (i in 0 until count) {
            val t = i / 10.0
            val speaking = loud.any { (a, b) -> t >= a && t < b }
            max[i] = if (speaking) 0.5f else 0f
            min[i] = if (speaking) -0.5f else 0f
        }
        return Peaks(min, max, 10f)
    }

    @Test fun quietRunsAreFoundAndShortGapsIgnored() {
        val peaks = wave(10.0, listOf(2.0 to 3.0, 5.0 to 5.2))
        val runs = Silence.quiet(peaks, 0.0, 10.0, 0.03f, minPause = 0.5)
        assertEquals(listOf(0.0 to 2.0, 3.0 to 5.0, 5.2 to 10.0), runs)
    }

    @Test fun aClipAtSpeedMapsItsOwnTimeOntoTheTimeline() {
        val peaks = wave(8.0, listOf(0.0 to 2.0, 6.0 to 8.0))
        val source = Silence.Source("a.mp4", start = 5.0, duration = 4.0, sourceStart = 0.0, speed = 2.0)
        val cuts = Silence.plan(listOf(source), { peaks }, 0.03f, minPause = 0.5)
        assertEquals(1, cuts.size)
        assertEquals(6.15, cuts[0].from, 1e-6)
        assertEquals(7.85, cuts[0].to, 1e-6)
    }

    @Test fun theEndsOfAClipKeepNoBreath() {
        val peaks = wave(8.0, listOf(2.0 to 6.0))
        val source = Silence.Source("a.mp4", start = 10.0, duration = 8.0, sourceStart = 0.0, speed = 1.0)
        val cuts = Silence.plan(listOf(source), { peaks }, 0.03f, minPause = 0.5)
        assertEquals(listOf(Silence.Cut(16.15, 18.0), Silence.Cut(10.0, 11.85)), cuts)
    }

    @Test fun aSilentPictureIsLeftWhole() {
        val peaks = wave(4.0, emptyList())
        val source = Silence.Source("a.mp4", start = 0.0, duration = 4.0, sourceStart = 0.0, speed = 1.0)
        assertEquals(emptyList<Silence.Cut>(), Silence.plan(listOf(source), { peaks }, 0.03f, 0.5))
    }

    @Test fun quietAcrossTwoClipsIsOneCut() {
        // The first file says nothing in its second half, the second file
        // nothing in its first: together one pause across the cut.
        val tail = wave(2.0, listOf(0.0 to 1.0))
        val head = wave(2.0, listOf(1.0 to 2.0))
        val first = Silence.Source("tail.mp4", start = 0.0, duration = 2.0, sourceStart = 0.0, speed = 1.0)
        val second = Silence.Source("head.mp4", start = 2.0, duration = 2.0, sourceStart = 0.0, speed = 1.0)
        val cuts = Silence.plan(listOf(first, second), { if (it == "tail.mp4") tail else head }, 0.03f, minPause = 0.5)
        assertEquals(listOf(Silence.Cut(1.15, 2.85)), cuts)
    }

    @Test fun aCurvedSpeedLeavesItsClipAlone() {
        val peaks = wave(8.0, listOf(0.0 to 2.0, 6.0 to 8.0))
        val source = Silence.Source("a.mp4", start = 0.0, duration = 8.0, sourceStart = 0.0, speed = 1.0, curved = true)
        assertEquals(emptyList<Silence.Cut>(), Silence.plan(listOf(source), { peaks }, 0.03f, 0.5))
    }

    @Test fun decibelsAreAmplitudes() {
        assertEquals(0.0316f, Silence.amplitude(-30.0), 1e-4f)
        assertEquals(0.0178f, Silence.amplitude(-35.0), 1e-4f)
    }
}
