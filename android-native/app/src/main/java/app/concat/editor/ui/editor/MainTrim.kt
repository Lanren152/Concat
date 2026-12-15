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
 * A trim drag on one end of a clip: how far the handle may go, and whether
 * the main lane ripples behind it.
 *
 * On the main lane the trim ripples: lengthening a clip by δ — its tail
 * pulled right or its head pulled left — moves everything that starts at or
 * after the clip's old end later by δ, and shortening it pulls them earlier
 * to stay packed. The clip keeps its own timeline start, so a head pulled
 * left shows earlier source and grows the end; the clip before never
 * changes and no gap is needed. The source limits are the engine's own: a
 * constant forward pace has [Clip.sourceStart] seconds before it and the
 * rest of the file after it. Off the main lane the trim stops at the
 * neighbour.
 */
data class TrimPlan(
    /** Signed seconds the handle may move: negative left, positive right. */
    val low: Double,
    val high: Double,
    /** Whether the engine ripples the lane (and the linked lanes) behind this trim. */
    val ripple: Boolean,
) {
    /** What the engine must trim for a drag of [delta] seconds on [clip]'s [edge]. */
    fun steps(clip: Clip, edge: String, delta: Double): List<TrimStep> {
        if (high < low) return emptyList()
        val d = delta.coerceIn(low, high)
        if (abs(d) <= 1e-4) return emptyList()
        return listOf(TrimStep(clip.id, edge, d))
    }
}

/** Where a trim handle may go, and whether the trim ripples the main lane. */
object MainTrim {
    fun plan(view: ProjectView, clip: Clip, edge: String): TrimPlan {
        val lane = view.clips.filter { it.trackId == clip.trackId && it.id != clip.id }
        val footage = clip.kind == ClipKind.Video || clip.kind == ClipKind.Audio
        val mediaLength = view.mediaOf(clip)?.duration
        val speed = clip.speed.coerceAtLeast(1e-6)
        val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id
        val onMain = clip.trackId == mainId
        return if (edge == "start") {
            var low: Double
            if (onMain) {
                // The clip's start stays put; pulling the head left shows
                // earlier source for as long as the file has it.
                low = if (footage) -clip.sourceStart / speed else -Double.MAX_VALUE
            } else {
                val previous = lane.filter { it.end <= clip.start + 1e-6 }.maxByOrNull { it.end }
                val previousEnd = previous?.end ?: 0.0
                low = previousEnd - clip.start
                if (footage) low = max(low, -clip.sourceStart / speed)
            }
            TrimPlan(low, clip.duration - MIN_CLIP_LENGTH, onMain)
        } else {
            var high: Double
            if (onMain) {
                high = if (footage && mediaLength != null) {
                    (mediaLength - clip.sourceStart) / speed - clip.duration
                } else {
                    Double.MAX_VALUE
                }
            } else {
                val next = lane.filter { it.start >= clip.end - 1e-6 }.minByOrNull { it.start }
                high = (next?.start ?: Double.MAX_VALUE) - clip.end
                if (footage && mediaLength != null) {
                    high = min(high, (mediaLength - clip.sourceStart) / speed - clip.duration)
                }
            }
            high = max(0.0, high)
            TrimPlan(-(clip.duration - MIN_CLIP_LENGTH), high, onMain)
        }
    }
}
