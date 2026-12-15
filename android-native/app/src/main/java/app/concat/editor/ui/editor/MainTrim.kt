// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ProjectView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The shortest a clip may be trimmed to: one frame at 60; the engine's floor is the same. */
internal const val MIN_CLIP_LENGTH = 1.0 / 60

/** One trim the engine is asked to make: [clipId]'s [edge] ("start" or "end") moved by [delta] seconds. */
data class TrimStep(val clipId: String, val edge: String, val delta: Double)

/**
 * A trim drag on one end of a clip: how far the handle may go, and the
 * neighbour that gives way once the drag rolls the cut on the main lane.
 *
 * The main lane stays packed (0.2.88), so a split clip can be lengthened
 * again: pulling its head left, or the clip before it tail right, first
 * fills any gap and then moves the cut itself — the neighbour shortens by
 * the same amount and the total stays put. The source limits are the
 * engine's own: a constant forward pace has [Clip.sourceStart] seconds
 * before it and the rest of the file after it; without that spare the
 * handle stops at the neighbour.
 */
data class TrimPlan(
    /** Signed seconds the handle may move: negative left, positive right. */
    val low: Double,
    val high: Double,
    /** Room to the neighbour before the cut itself moves, ≥ 0. */
    val gap: Double,
    /** The neighbour that yields once the drag passes [gap]; null when none or it cannot yield. */
    val partner: Clip?,
) {
    /**
     * What the engine must trim for a drag of [delta] seconds on [clip]'s
     * [edge]: the clip itself, and when the drag passes the gap the
     * neighbour too, in the order the engine must apply them (the yielding
     * edge moves first so the lengthening trim finds the room).
     */
    fun steps(clip: Clip, edge: String, delta: Double): List<TrimStep> {
        if (high < low) return emptyList()
        val d = delta.coerceIn(low, high)
        if (abs(d) <= 1e-4) return emptyList()
        val roll = partner
        val extending = if (edge == "start") d < 0 else d > 0
        if (roll == null || !extending) return listOf(TrimStep(clip.id, edge, d))
        if (abs(d) <= gap + 1e-4) {
            // A short pull only fills the gap (the engine also stops a
            // plain trim at the neighbour if the gap is a hair short).
            val filled = if (d < 0) max(d, -gap) else min(d, gap)
            if (abs(filled) <= 1e-4) return emptyList()
            return listOf(TrimStep(clip.id, edge, filled))
        }
        val extra = abs(d) - gap
        return if (edge == "start") {
            listOf(TrimStep(roll.id, "end", -extra), TrimStep(clip.id, "start", d))
        } else {
            listOf(TrimStep(roll.id, "start", extra), TrimStep(clip.id, "end", d))
        }
    }
}

/** Where a trim handle may go, and whether pulling it past the neighbour rolls the cut. */
object MainTrim {
    fun plan(view: ProjectView, clip: Clip, edge: String): TrimPlan {
        val lane = view.clips.filter { it.trackId == clip.trackId && it.id != clip.id }
        val footage = clip.kind == ClipKind.Video || clip.kind == ClipKind.Audio
        val mediaLength = view.mediaOf(clip)?.duration
        val speed = clip.speed.coerceAtLeast(1e-6)
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        // Rolling needs the lengthening clip's source window exact: only a
        // constant forward pace has a spare the Kotlin side can name the
        // way the engine's limits do. A curved or odd pace stops at the neighbour.
        val linear = footage && clip.speedCurve.isEmpty() && clip.speed > 1e-6
        val onMain = clip.trackId == mainId
        return if (edge == "start") {
            val previous = lane.filter { it.end <= clip.start + 1e-6 }.maxByOrNull { it.end }
            val previousEnd = previous?.end ?: 0.0
            val gap = (clip.start - previousEnd).coerceAtLeast(0.0)
            var low = previousEnd - clip.start
            if (footage) low = max(low, -clip.sourceStart / speed)
            var partner: Clip? = null
            if (onMain && linear && previous != null) {
                val floor = previous.duration - MIN_CLIP_LENGTH
                val spare = clip.sourceStart / speed
                val reach = min(gap + floor, spare)
                if (floor > 1e-4 && reach > gap + 1e-4) {
                    low = min(low, -reach)
                    partner = previous
                }
            }
            TrimPlan(low, clip.duration - MIN_CLIP_LENGTH, gap, partner)
        } else {
            val next = lane.filter { it.start >= clip.end - 1e-6 }.minByOrNull { it.start }
            val nextStart = next?.start
            val gap = if (next != null) (next.start - clip.end).coerceAtLeast(0.0) else 0.0
            var high = (nextStart ?: Double.MAX_VALUE) - clip.end
            if (footage && mediaLength != null) {
                high = min(high, (mediaLength - clip.sourceStart) / speed - clip.duration)
            }
            high = max(0.0, high)
            var partner: Clip? = null
            if (onMain && linear && next != null) {
                val floor = next.duration - MIN_CLIP_LENGTH
                val spare = if (mediaLength == null) {
                    Double.MAX_VALUE
                } else {
                    (mediaLength - clip.sourceStart) / speed - clip.duration
                }
                val reach = min(gap + floor, spare)
                if (floor > 1e-4 && reach > gap + 1e-4) {
                    high = max(high, reach)
                    partner = next
                }
            }
            TrimPlan(-(clip.duration - MIN_CLIP_LENGTH), high, gap, partner)
        }
    }
}
