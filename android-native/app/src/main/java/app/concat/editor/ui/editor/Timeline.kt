// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.ui.editor

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.ProjectView
import app.concat.editor.media.MediaCache
import app.concat.editor.media.StripKey
import app.concat.editor.ui.icons.ConcatIcons
import app.concat.editor.ui.secondsLabel
import app.concat.editor.ui.theme.ConcatColors
import app.concat.editor.ui.theme.Dimens
import app.concat.editor.ui.theme.Inter
import app.concat.editor.ui.theme.KindColors
import app.concat.editor.ui.theme.Motion
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Where a dragged clip lands: a lane that exists, or a new one in front of
 * every other (made on top of the stack; drawn as the bottom row on screen).
 */
sealed interface LaneTarget {
    data class Existing(val trackId: String) : LaneTarget
    data object NewTop : LaneTarget
}

/** What a finger is doing to a clip right now, drawn over the edit until it lifts. */
private data class DragPreview(
    val clipId: String,
    val start: Double,
    val duration: Double,
    /** Display row; `rows` for a new lane below the last one (in front of all). */
    val row: Int,
    val snappedAt: Double?,
    /** Where the preview strip's source starts, when a head trim moves it. */
    val sourceStart: Double? = null,
    /** With a ripple trim: every clip starting at or after this time moves by [shiftBy]. */
    val shiftFrom: Double? = null,
    val shiftBy: Double = 0.0,
    /** With a main-track head recovery (delta < 0): every clip ending at or before this time shifts left by [shiftBeforeBy]. */
    val shiftBefore: Double? = null,
    val shiftBeforeBy: Double = 0.0,
    /** Live floating hint shown during a main-track head trim (U1 B+C). */
    val trimBadge: String? = null,
)

/** One lane on screen: which track, where, how tall, and whether it is the main one. */
private class LaneRow(val trackIndex: Int, val trackId: String, val top: Float, val height: Float, val main: Boolean) {
    val bottom get() = top + height
    val centre get() = top + height / 2f
}

/**
 * The lanes on screen, main first. The document stores its tracks bottom
 * first (the last drawn in front of the others); on screen the main track
 * is pinned at the top and the others follow below it in that stored
 * order, so the further down a row, the further in front its picture. The
 * main track is 56dp and filmstripped; the other picture lanes are
 * overlays at 32dp, sound lanes 40dp, and an empty lane a thin 20dp slot
 * to drop into. [scrollLimit] is how far the rows below the main one can
 * slide under it when there are more than fit.
 */
private class LaneLayout(val rows: List<LaneRow>, val gap: Float, val scrollLimit: Float = 0f) {
    val top get() = rows.firstOrNull()?.top ?: 0f
    val bottom get() = rows.lastOrNull()?.bottom ?: 0f
    val main get() = rows.firstOrNull { it.main }

    /** Top of the area the rows below the main one draw in: they scroll under it. */
    val restTop get() = (main?.bottom ?: top) + gap / 2f

    /** The row under [y]: -1 above them all, `rows.size` below. */
    fun rowAt(y: Float): Int {
        if (rows.isEmpty()) return 0
        if (y < top - gap) return -1
        rows.forEachIndexed { i, row -> if (y < row.bottom + gap / 2f) return i }
        return if (y > bottom + gap * 2 + 12f) rows.size else rows.size - 1
    }

    fun rowOfTrack(trackId: String) = rows.indexOfFirst { it.trackId == trackId }
}

/** The main track: the lowest lane with a picture on it, else the lowest lane. */
fun mainTrackIndex(view: ProjectView): Int {
    val pictures = view.clips.filter { it.kind == ClipKind.Video || it.kind == ClipKind.Image }.map { it.trackId }.toSet()
    return view.tracks.indexOfFirst { it.id in pictures }.takeIf { it >= 0 } ?: 0
}

/** The main lane's pictures in playing order: what "素材一, 素材二" counts. */
fun mainLane(view: ProjectView): List<Clip> {
    val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return emptyList()
    return view.clips
        .filter { it.trackId == mainId && (it.kind == ClipKind.Video || it.kind == ClipKind.Image) }
        .sortedBy { it.start }
}

/** The main lane's pictures in time order, leaving out the clip [except]. */
fun mainPictures(view: ProjectView, except: String? = null): List<Clip> {
    val mainId = view.tracks.getOrNull(mainTrackIndex(view))?.id ?: return emptyList()
    return view.clips
        .filter {
            it.trackId == mainId && it.id != except && (it.kind == ClipKind.Video || it.kind == ClipKind.Image)
        }
        .sortedBy { it.start }
}

/**
 * Where a main-lane picture has to sit when it is dragged along its lane:
 * the free span its neighbours leave for it. The main lane stays packed,
 * so a clip with no gap around it keeps its slot; an older project's gap
 * under the clip is the only room it has.
 */
fun mainFreeStart(view: ProjectView, clip: Clip, want: Double): Double {
    val others = mainPictures(view, except = clip.id)
    val low = others.filter { it.end <= clip.start + 1e-6 }.maxOfOrNull { it.end } ?: 0.0
    val high = others.filter { it.start >= clip.end - 1e-6 }.minOfOrNull { it.start - clip.duration } ?: low
    return want.coerceIn(low, max(low, high))
}

/**
 * Where a picture dropped on the main lane is inserted: the nearest cut
 * between what is already there, or the start or the end. What starts
 * there moves right to make room, as when a new clip is added at that
 * time.
 */
fun mainInsertStart(view: ProjectView, want: Double, except: String? = null): Double {
    val boundaries = ArrayList<Double>()
    boundaries += 0.0
    for (clip in mainPictures(view, except)) {
        boundaries += clip.start
        boundaries += clip.end
    }
    return boundaries.minByOrNull { abs(it - want) } ?: 0.0
}

/**
 * What the app calls a clip: the name the user gave it, else its place on
 * the main lane ("素材三"). The place is read from the lane as it is now,
 * so reordering renumbers and inserted clips push the rest along.
 */
fun clipLabel(view: ProjectView, clip: Clip): String {
    val own = clip.name
    // The view fills an unnamed clip with its file's name; a name that
    // merely repeats the file is still "unnamed".
    if (own.isNotBlank() && own != view.mediaOf(clip)?.name) return own
    val at = mainLane(view).indexOfFirst { it.id == clip.id }
    return if (at >= 0) "素材${positionWord(at + 1)}" else own
}

/** 1 → 一, 12 → 十二, 20 → 二十; past 99 the digits read fine. */
fun positionWord(n: Int): String {
    if (n <= 0 || n > 99) return n.toString()
    val digits = "零一二三四五六七八九"
    val tens = n / 10
    val ones = n % 10
    return when {
        tens == 0 -> digits[ones].toString()
        tens == 1 && ones == 0 -> "十"
        tens == 1 -> "十${digits[ones]}"
        ones == 0 -> "${digits[tens]}十"
        else -> "${digits[tens]}十${digits[ones]}"
    }
}

/** The glyphs the timeline paints, as painters it can draw in a DrawScope. */
private class TimelineGlyphs(
    val text: VectorPainter,
    val music: VectorPainter,
    val image: VectorPainter,
    val film: VectorPainter,
    val transition: VectorPainter,
    val sparkle: VectorPainter,
    val plus: VectorPainter,
    val volume: VectorPainter,
    val volumeOff: VectorPainter,
    val filter: VectorPainter,
    val shapes: VectorPainter,
)

/**
 * The timeline: the playhead fixed at the centre and the edit sliding under
 * it. A drag scrubs and flings, a pinch zooms, a tap selects the clip under
 * the finger (or nothing). A long press on a clip picks it up to move it,
 * onto another lane or past the top or bottom one for a new lane; the
 * selected clip's handles trim its ends. Moves and trims snap to the
 * playhead and to the other clips' edges, with a tick of haptics.
 *
 * The main track is tiled with filmstrips (`media.filmstrip`), sound with
 * its waveform (`media.peaks`); a cover square and the track's sound switch
 * sit before it, a "+" after it, and a transition button on every cut.
 */
@Composable
fun Timeline(
    view: ProjectView,
    projectPath: String,
    media: MediaCache,
    playhead: State<Double>,
    selected: String?,
    /** The preview is playing: a fling still running must not move the playhead. */
    playing: Boolean,
    /** [live] is a finger on the timeline; the tail of a fling passes `false`. */
    onScrub: (seconds: Double, live: Boolean) -> Unit,
    onSelect: (String?) -> Unit,
    onMove: (clipId: String, start: Double, target: LaneTarget) -> Unit,
    onReorderMain: (clipId: String, targetIndex: Int) -> Unit = { _, _ -> },
    onTrim: (clipId: String, edge: String, delta: Double) -> Unit,
    onTrimPreview: (Double?) -> Unit = {},
    onAddMedia: () -> Unit,
    onTransition: (nextClipId: String) -> Unit,
    onMuteTrack: (trackId: String, muted: Boolean) -> Unit,
    onCover: () -> Unit,
    modifier: Modifier = Modifier,
    cover: ImageBitmap? = null,
) {
    var pxPerSecond by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableStateOf<DragPreview?>(null) }
    var fling by remember { mutableStateOf<Job?>(null) }
    /** Vertical scroll when the lanes overflow; null follows the main track. */
    var scrollY by remember { mutableStateOf<Float?>(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val currentView by rememberUpdatedState(view)
    val currentSelected by rememberUpdatedState(selected)
    val scrub by rememberUpdatedState(onScrub)
    /** While a drag or its fling moves the playhead: draw the lanes plain,
     *  and paint the strips and labels again once it rests. */
    var quick by remember { mutableStateOf(false) }
    var quickJob by remember { mutableStateOf<Job?>(null) }
    var dragAt by remember { mutableStateOf(0.0) }
    var lastScrubAt = 0L
    // A phone drawing the video preview beside the editor has no room for
    // a 60Hz redraw of both: while a drag runs the playhead follows at
    // 30Hz, steadier than frames that each miss their deadline. The last
    // position still lands, and the detail comes back when it rests.
    fun dragScrub(to: Double, live: Boolean = true) {
        quick = true
        dragAt = to
        val now = SystemClock.uptimeMillis()
        if (now - lastScrubAt >= 33) {
            lastScrubAt = now
            scrub(to, live)
        }
        quickJob?.cancel()
        quickJob = scope.launch {
            var last = dragAt
            while (true) {
                delay(33)
                if (dragAt == last) {
                    delay(250)
                    if (dragAt == last) break
                    continue
                }
                last = dragAt
                lastScrubAt = SystemClock.uptimeMillis()
                scrub(last, live)
            }
            quick = false
        }
    }
    // Playback starting outranks whatever the timeline was still doing: a
    // fling keeps scrubbing for a second or more after the finger lifts,
    // and in 0.2.84 one of those scrubs landing just after a tap on play
    // stopped it at once (log: play true, then "scrub pauses playback"
    // 4ms later). The scrub callback ignores a fling while the preview
    // plays, so nothing moves the playhead in the frame before this runs;
    // this ends the fling and the plain drawing with it. A finger drag
    // during playback still seeks: the playhead moves and the sound goes
    // on from the new place (0.2.87).
    LaunchedEffect(playing) {
        if (playing) {
            fling?.cancel()
            fling = null
            quickJob?.cancel()
            quick = false
        }
    }
    val choose by rememberUpdatedState(onSelect)
    val move by rememberUpdatedState(onMove)
    val reorderMain by rememberUpdatedState(onReorderMain)
    val trim by rememberUpdatedState(onTrim)
    val trimPreviewAt by rememberUpdatedState(onTrimPreview)
    val addMedia by rememberUpdatedState(onAddMedia)
    val transition by rememberUpdatedState(onTransition)
    val muteTrack by rememberUpdatedState(onMuteTrack)
    val openCover by rememberUpdatedState(onCover)

    // The selection fades in; the playhead's knob springs while a finger is down.
    val selection = remember { Animatable(1f) }
    LaunchedEffect(selected) {
        if (selected != null) {
            selection.snapTo(0f)
            selection.animateTo(1f, Motion.tweenShort())
        }
    }
    val knob = remember { Animatable(0f) }

    val glyphs = TimelineGlyphs(
        text = rememberVectorPainter(ConcatIcons.TextMark),
        music = rememberVectorPainter(ConcatIcons.Music),
        image = rememberVectorPainter(ConcatIcons.Image),
        film = rememberVectorPainter(ConcatIcons.Film),
        transition = rememberVectorPainter(ConcatIcons.Transition),
        sparkle = rememberVectorPainter(ConcatIcons.Sparkle),
        plus = rememberVectorPainter(ConcatIcons.Plus),
        volume = rememberVectorPainter(ConcatIcons.Volume),
        volumeOff = rememberVectorPainter(ConcatIcons.VolumeOff),
        filter = rememberVectorPainter(ConcatIcons.Filter),
        shapes = rememberVectorPainter(ConcatIcons.Shapes),
    )

    Canvas(
        modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                fun scaleNow() = if (pxPerSecond <= 0f) 64.dp.toPx() else pxPerSecond
                val snapPx = 10.dp.toPx()
                val handlePx = 16.dp.toPx()
                val handleWidth = HANDLE.toPx()

                /** The nearest snap point to any of [times] within reach, as (point, which time). */
                fun snap(times: List<Double>, exclude: String, scale: Float, playhead: Double): Pair<Double, Int>? {
                    val points = ArrayList<Double>()
                    points += playhead
                    points += 0.0
                    for (clip in currentView.clips) {
                        if (clip.id == exclude) continue
                        points += clip.start
                        points += clip.end
                    }
                    var best: Pair<Double, Int>? = null
                    var bestDistance = snapPx / scale.toDouble()
                    times.forEachIndexed { which, time ->
                        for (point in points) {
                            val distance = abs(point - time)
                            if (distance < bestDistance) {
                                bestDistance = distance
                                best = point to which
                            }
                        }
                    }
                    return best
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fling?.cancel()
                    scope.launch { knob.animateTo(1f, Motion.knob()) }
                    try {
                        val view = currentView
                        val scale = scaleNow()
                        val from = playhead.value
                        val layout = layoutLanes(view, size.height.toFloat(), scrollY, this)
                        val centre = size.width / 2f
                        fun timeAt(x: Float) = from + (x - centre) / scale
                        fun xOf(t: Double) = centre + ((t - from) * scale).toFloat()
                        val downRowIndex = layout.rowAt(down.position.y)
                        val downRow = layout.rows.getOrNull(downRowIndex)
                        val downTime = timeAt(down.position.x)
                        val hit = view.clips.firstOrNull {
                            it.trackId == downRow?.trackId && downTime >= it.start && downTime < it.end &&
                                down.position.y >= downRow.top && down.position.y <= downRow.bottom
                        }

                        // A handle of the selected clip: trim that end.
                        val chosen = view.clip(currentSelected)
                        val edge = chosen?.let { clip ->
                            val row = layout.rows.getOrNull(layout.rowOfTrack(clip.trackId)) ?: return@let null
                            val inLane = down.position.y >= row.top - 6f && down.position.y <= row.bottom + 6f
                            val left = xOf(clip.start)
                            val right = xOf(clip.end)
                            when {
                                !inLane -> null
                                down.position.x in (left - handleWidth - handlePx / 2)..(left + handlePx / 2) &&
                                    down.position.x < (left + right) / 2 -> "start"
                                down.position.x in (right - handlePx / 2)..(right + handleWidth + handlePx / 2) -> "end"
                                else -> null
                            }
                        }
                        if (chosen != null && edge != null) {
                            down.consume()
                            val row = layout.rowOfTrack(chosen.trackId)
                            val plan = MainTrim.plan(view, chosen, edge)
                            val low = plan.low
                            val high = plan.high
                            var delta = 0.0
                            var lastSnap: Double? = null
                            var atLimit = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                val wanted = ((change.position.x - down.position.x) / scale).toDouble()
                                val raw = wanted.coerceIn(low, high)
                                val limited = wanted != raw
                                if (limited && !atLimit) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                atLimit = limited
                                // Both start and end handles follow the finger directly on screen.
                                val moving = if (edge == "start") chosen.start + raw else chosen.end + raw
                                val snapped = snap(listOf(moving), chosen.id, scale, from)
                                if (snapped != null && snapped.first != lastSnap) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastSnap = snapped?.first
                                delta = snapped?.let { (point, _) ->
                                    val d = point - if (edge == "start") chosen.start else chosen.end
                                    d.coerceIn(low, high)
                                } ?: raw
                                drag = trimPreview(chosen, edge, delta, wanted, plan, row, snapped?.first)
                                val previewAt = if (edge == "start") {
                                    (chosen.start + delta).coerceIn(chosen.start, (chosen.end - 0.02).coerceAtLeast(chosen.start))
                                } else {
                                    (chosen.end + delta).coerceIn(chosen.start, (chosen.end - 0.02).coerceAtLeast(chosen.start))
                                }
                                trimPreviewAt(previewAt)
                            }
                            drag = null
                            if (abs(delta) > 1e-4) {
                                trim(chosen.id, edge, delta)
                            } else {
                                trimPreviewAt(null)
                            }
                            return@awaitEachGesture
                        }

                        // Wait to see what this touch is: a tap, a drag, or a press held still.
                        val slop = viewConfiguration.touchSlop
                        var outcome = Outcome.LongPress
                        var vertical = false
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } > 1) {
                                    outcome = Outcome.Pan
                                    break
                                }
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    outcome = Outcome.Tap
                                    break
                                }
                                val moved = change.position - down.position
                                if (moved.getDistance() > slop) {
                                    outcome = Outcome.Pan
                                    vertical = abs(moved.y) > abs(moved.x) * 1.4f
                                    break
                                }
                            }
                        }

                        if (outcome == Outcome.Tap) {
                            val tapped = buttonAt(view, layout, down.position, currentSelected, ::xOf, this)
                            when (tapped) {
                                is TimelineButton.Add -> addMedia()
                                is TimelineButton.Cut -> transition(tapped.nextClipId)
                                is TimelineButton.Mute -> muteTrack(tapped.trackId, tapped.mute)
                                TimelineButton.Cover -> openCover()
                                null -> choose(if (hit?.id == currentSelected) null else hit?.id)
                            }
                            return@awaitEachGesture
                        }

                        if (outcome == Outcome.LongPress && hit != null) {
                            // Picked up: follow the finger, then drop.
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            choose(hit.id)
                            val grab = downTime - hit.start
                            var start = hit.start
                            var row = layout.rowOfTrack(hit.trackId)
                            var lastSnap: Double? = null
                            drag = DragPreview(hit.id, start, hit.duration, row, null)
                            val mainTrack = layout.main?.trackId
                            val picture = hit.kind == ClipKind.Video || hit.kind == ClipKind.Image
                            val onMain = picture && hit.trackId == mainTrack
                            val mainPics = if (onMain) {
                                view.clips.filter { it.trackId == mainTrack && (it.kind == ClipKind.Video || it.kind == ClipKind.Image) }.sortedBy { it.start }
                            } else {
                                emptyList()
                            }
                            val origMainIdx = mainPics.indexOfFirst { it.id == hit.id }
                            val otherMainPics = mainPics.filter { it.id != hit.id }
                            var reorderTargetIdx = origMainIdx
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                val wanted = max(0.0, timeAt(change.position.x) - grab)
                                val rowNow = layout.rowAt(change.position.y).coerceIn(0, layout.rows.size)
                                val ontoMain = rowNow < layout.rows.size && layout.rows[rowNow].main
                                if (onMain && ontoMain && mainPics.size > 1) {
                                    val fingerTime = timeAt(change.position.x)
                                    val idx = otherMainPics.count { (it.start + it.end) / 2.0 < fingerTime }
                                    if (idx != reorderTargetIdx) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        reorderTargetIdx = idx
                                    }
                                    val insertBar = when {
                                        idx <= 0 -> mainPics.first().start
                                        idx >= otherMainPics.size -> mainPics.last().end
                                        else -> otherMainPics[idx].start
                                    }
                                    start = wanted
                                    row = rowNow
                                    drag = DragPreview(hit.id, start, hit.duration, row, insertBar)
                                } else {
                                    val snapped = snap(listOf(wanted, wanted + hit.duration), hit.id, scale, from)
                                    val packed = (onMain && ontoMain) || (picture && ontoMain && !onMain)
                                    var at = when {
                                        snapped == null -> wanted
                                        snapped.second == 0 -> snapped.first
                                        else -> snapped.first - hit.duration
                                    }.coerceAtLeast(0.0)
                                    if (onMain && ontoMain) at = mainFreeStart(view, hit, at)
                                    else if (picture && ontoMain) at = mainInsertStart(view, at, hit.id)
                                    if (snapped != null && !packed && snapped.first != lastSnap) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    lastSnap = snapped?.first
                                    start = at
                                    row = rowNow
                                    drag = DragPreview(hit.id, start, hit.duration, row, snapped?.first?.takeIf { !packed })
                                }
                            }
                            drag = null
                            val ontoMainEnd = row < layout.rows.size && layout.rows[row].main
                            if (onMain && ontoMainEnd && mainPics.size > 1) {
                                if (reorderTargetIdx != origMainIdx) reorderMain(hit.id, reorderTargetIdx)
                            } else {
                                val target = when {
                                    row >= layout.rows.size -> LaneTarget.NewTop
                                    else -> LaneTarget.Existing(layout.rows[row].trackId)
                                }
                                val sameLane = target is LaneTarget.Existing && target.trackId == hit.trackId
                                if (!sameLane || abs(start - hit.start) > 1e-4) move(hit.id, start, target)
                            }
                            return@awaitEachGesture
                        }

                        if (vertical) {
                            // Lanes taller than the space: scroll them, under the pinned main lane.
                            var offset = scrollY ?: 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                offset = (offset - (change.position.y - change.previousPosition.y)).coerceIn(0f, layout.scrollLimit)
                                scrollY = offset
                                change.consume()
                            }
                            return@awaitEachGesture
                        }

                        // Scrub and zoom, then fling what is left of a one-finger drag.
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var at = playhead.value
                        var pinched = false
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            if (event.changes.count { it.pressed } > 1) pinched = true
                            val zoom = event.calculateZoom()
                            if (zoom != 1f) pxPerSecond = (scaleNow() * zoom).coerceIn(8.dp.toPx(), 600.dp.toPx())
                            if (!pinched) {
                                val pan = event.calculatePan()
                                if (pan.x != 0f) {
                                    at = (at - pan.x / scaleNow()).coerceIn(0.0, currentView.duration)
                                    dragScrub(at)
                                }
                                event.changes.firstOrNull { it.id == down.id }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                            }
                            event.changes.forEach { it.consume() }
                        }
                        if (!pinched) {
                            val velocity = tracker.calculateVelocity().x
                            if (abs(velocity) > 200f) {
                                val from = at
                                val flingScale = scaleNow()
                                val end = currentView.duration
                                fling = scope.launch {
                                    animateDecay(0f, -velocity, FloatExponentialDecaySpec()) { value, _ ->
                                        dragScrub((from + value / flingScale).coerceIn(0.0, end), live = false)
                                    }
                                }
                            }
                        }
                    } finally {
                        scope.launch { knob.animateTo(0f, Motion.knob()) }
                    }
                }
            },
    ) {
        val scale = if (pxPerSecond <= 0f) 64.dp.toPx() else pxPerSecond
        val centre = size.width / 2f
        // Read here, in the draw: a playhead tick redraws the timeline
        // without recomposing it.
        val position = playhead.value
        val quickNow = quick
        val layout = layoutLanes(view, size.height, scrollY, this)
        fun x(seconds: Double) = centre + ((seconds - position) * scale).toFloat()
        // Read so a strip or an outline landing draws the timeline again.
        media.version

        drawRect(ConcatColors.page)
        val main = layout.main
        val moving = drag

        clipRect(top = RULER.toPx()) {
            // Lanes, then their clips. The main lane is pinned at the top;
            // the lanes below it scroll under it, clipped so they never draw
            // over it.
            fun drawLane(row: LaneRow) {
                drawRoundRect(
                    if (row.main) ConcatColors.well else ConcatColors.launchPanel.copy(alpha = 0.6f),
                    Offset(0f, row.top),
                    Size(size.width, row.height),
                    CornerRadius(0f),
                )
                for (clip in view.clips) {
                    if (clip.trackId != row.trackId) continue
                    val moving = moving
                    val shiftAfter = moving?.shiftFrom?.takeIf { clip.id != moving.clipId && abs(moving.shiftBy) > 1e-4 && clip.start >= it - 1e-4 }
                    val shiftBefore = moving?.shiftBefore?.takeIf { clip.id != moving.clipId && abs(moving.shiftBeforeBy) > 1e-4 && clip.end <= it + 1e-4 }
                    val start = clip.start + when {
                        shiftAfter != null -> moving.shiftBy
                        shiftBefore != null -> moving.shiftBeforeBy
                        else -> 0.0
                    }
                    val beingMoved = moving?.clipId == clip.id
                    drawClip(
                        measurer, glyphs, media, projectPath, view, clip, x(start), x(start + clip.duration), row,
                        alpha = if (beingMoved) 0.3f else 1f,
                        quick = quickNow,
                    )
                }
            }
            for (row in layout.rows) if (row.main) drawLane(row)
            if (main != null) drawMainExtras(measurer, glyphs, media, view, main, selected, cover, ::x)
            clipRect(top = layout.restTop, bottom = size.height) {
                for (row in layout.rows) if (!row.main) drawLane(row)
            }

            // The selection: a thick lime frame and chunky white handles.
            val chosen = view.clip(selected)
            if (chosen != null && moving?.clipId != chosen.id) {
                layout.rows.getOrNull(layout.rowOfTrack(chosen.trackId))?.let { row ->
                    drawSelection(measurer, chosen, x(chosen.start), x(chosen.end), row, selection.value, quickNow)
                }
            }

            if (moving != null) {
                val clip = view.clip(moving.clipId)
                if (clip != null) {
                    val gap = layout.gap
                    val row = when {
                        moving.row < 0 -> LaneRow(-1, "", layout.top - gap - Dimens.overlayLane.toPx(), Dimens.overlayLane.toPx(), false)
                        moving.row >= layout.rows.size -> LaneRow(-1, "", layout.bottom + gap, Dimens.overlayLane.toPx(), false)
                        else -> layout.rows[moving.row]
                    }
                    if (moving.row < 0 || moving.row >= layout.rows.size) {
                        // A new lane is made where it drops.
                        val y = if (moving.row < 0) layout.top - gap / 2f else layout.bottom + gap / 2f
                        drawLine(
                            ConcatColors.accent, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
                        )
                    }
                    val left = x(moving.start)
                    val right = x(moving.start + moving.duration)
                    val shown = clip.copy(
                        start = moving.start,
                        duration = moving.duration,
                        sourceStart = moving.sourceStart ?: clip.sourceStart,
                    )
                    drawClip(measurer, glyphs, media, projectPath, view, shown, left, right, row, alpha = 0.92f, quick = quickNow)
                    drawSelection(measurer, shown, left, right, row, 1f, quickNow)
                    moving.trimBadge?.let { hint ->
                        val laid = measurer.measure(
                            hint,
                            TextStyle(color = ConcatColors.fgHot, fontSize = 11.sp, fontFamily = Inter, fontFeatureSettings = "tnum"),
                        )
                        val padH = 8.dp.toPx()
                        val padV = 4.dp.toPx()
                        val w = laid.size.width + padH * 2
                        val h = laid.size.height + padV * 2
                        if (size.width > w + 16.dp.toPx()) {
                            val bx = (left - w / 2f).coerceIn(8.dp.toPx(), size.width - w - 8.dp.toPx())
                            val by = (row.bottom + 8.dp.toPx()).coerceAtMost(size.height - h - 6.dp.toPx())
                            drawRoundRect(ConcatColors.dialogSurface, Offset(bx, by), Size(w, h), CornerRadius(6.dp.toPx()))
                            drawRoundRect(ConcatColors.accent, Offset(bx, by), Size(w, h), CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
                            drawText(laid, topLeft = Offset(bx + padH, by + padV))
                        }
                    }
                }
                moving.snappedAt?.let { at ->
                    drawLine(ConcatColors.accent, Offset(x(at), RULER.toPx()), Offset(x(at), size.height), strokeWidth = 1.dp.toPx())
                }
            }
        }

        drawRuler(measurer, position, scale, centre, quickNow)

        // The playhead: a 2dp lime line with a knob that springs under a finger.
        val head = ConcatColors.accent
        val knobY = RULER.toPx() - 7.dp.toPx()
        drawLine(head, Offset(centre, knobY), Offset(centre, size.height), strokeWidth = 2.dp.toPx())
        val radius = (5 + 2.5f * knob.value).dp.toPx()
        drawCircle(head, radius, Offset(centre, knobY))
        drawCircle(ConcatColors.page, radius * 0.35f, Offset(centre, knobY))
    }
}

private val RULER = Dimens.ruler
private val SOUND_LANE = 40.dp
private val HANDLE = 14.dp
private val LANE_GAP = 6.dp
/** Space kept under the last lane to drop a clip into a new lane (the front-most one). */
private val DROP_STRIP = 44.dp

private enum class Outcome { Tap, Pan, LongPress }

/**
 * The lanes laid out in [height]. The main track is pinned at the top;
 * the others follow it in stored order (bottom first, so the further down
 * a row, the further in front its picture) and scroll under it by
 * [scrollY] when they do not all fit.
 */
private fun layoutLanes(view: ProjectView, height: Float, scrollY: Float?, density: androidx.compose.ui.unit.Density): LaneLayout =
    with(density) {
        val mainIndex = mainTrackIndex(view)
        val gap = LANE_GAP.toPx()
        fun heightOf(index: Int): Float {
            val track = view.tracks[index]
            val used = view.clips.any { it.trackId == track.id }
            val sound = view.clips.any { it.trackId == track.id && it.kind == ClipKind.Audio }
            return when {
                index == mainIndex -> Dimens.mainTrack.toPx()
                sound -> SOUND_LANE.toPx()
                used -> Dimens.overlayLane.toPx()
                else -> Dimens.emptyLane.toPx()
            }
        }
        val head = RULER.toPx() + 10.dp.toPx()
        val mainHeight = heightOf(mainIndex)
        val below = view.tracks.indices.filter { it != mainIndex }.map { it to heightOf(it) }
        val restTotal = below.sumOf { it.second.toDouble() }.toFloat() + gap * max(0, below.size - 1)
        val total = mainHeight + if (below.isEmpty()) 0f else gap + restTotal
        // A strip under the rows is kept free to drop a new lane into.
        val room = height - head - DROP_STRIP.toPx()
        val limit = max(0f, total - room)
        val offset = (scrollY ?: 0f).coerceIn(0f, limit)
        var restY = head + mainHeight + if (below.isEmpty()) 0f else gap - offset
        val rows = ArrayList<LaneRow>(1 + below.size)
        rows += LaneRow(mainIndex, view.tracks[mainIndex].id, head, mainHeight, true)
        for ((index, h) in below) {
            rows += LaneRow(index, view.tracks[index].id, restY, h, false)
            restY += h + gap
        }
        LaneLayout(rows, gap, limit)
    }

/** A tappable mark on the timeline that is not a clip. */
private sealed interface TimelineButton {
    data object Add : TimelineButton
    data object Cover : TimelineButton
    data class Cut(val nextClipId: String) : TimelineButton
    data class Mute(val trackId: String, val mute: Boolean) : TimelineButton
}

private fun buttonAt(
    view: ProjectView,
    layout: LaneLayout,
    at: Offset,
    selected: String?,
    x: (Double) -> Float,
    density: androidx.compose.ui.unit.Density,
): TimelineButton? = with(density) {
    val main = layout.main ?: return null
    val reach = 10.dp.toPx()
    val clips = view.clips.filter { it.trackId == main.trackId }.sortedBy { it.start }
    // Cuts and the add tile belong to the pictures; an older project's
    // sound on this lane is not part of the picture run.
    val pictures = clips.filter { it.kind == ClipKind.Video || it.kind == ClipKind.Image }
    // The transition buttons sit on the cuts, half over each clip. Only the
    // cuts that draw a button take the tap.
    if (abs(at.y - main.centre) < CUT_BUTTON.toPx() / 2 + reach) {
        val minWidth = CUT_ROOM.toPx()
        for (i in 0 until pictures.size - 1) {
            val cx = cutButtonX(pictures, i, selected, x, minWidth) ?: continue
            if (abs(at.x - cx) < CUT_BUTTON.toPx() / 2 + reach / 2) return TimelineButton.Cut(pictures[i + 1].id)
        }
    }
    if (at.y < main.top - reach || at.y > main.bottom + reach) return null
    val end = pictures.maxOfOrNull { it.end } ?: 0.0
    val plusLeft = x(end) + 12.dp.toPx()
    if (at.x in (plusLeft - reach)..(plusLeft + PLUS.toPx() + reach)) return TimelineButton.Add
    val coverRight = x(0.0) - 12.dp.toPx()
    val coverLeft = coverRight - main.height
    if (at.x in coverLeft..coverRight) return TimelineButton.Cover
    val muteRight = coverLeft - 10.dp.toPx()
    if (at.x in (muteRight - 40.dp.toPx())..muteRight) {
        val videos = clips.filter { it.kind == ClipKind.Video }
        if (videos.isNotEmpty()) return TimelineButton.Mute(main.trackId, mute = videos.any { !it.muted })
    }
    null
}

private val CUT_BUTTON = 22.dp
private val PLUS = 40.dp

/** Each clip beside a cut needs at least this much room on screen for the cut's transition button to show and take taps. */
private val CUT_ROOM = 44.dp

/**
 * The x of the transition button on the cut before `pictures[i + 1]`, or
 * null when that cut gets none: the clips do not touch, either is
 * selected, or either is narrower than [minWidth] on screen. Drawing and
 * hit testing both ask here, so a button that is not drawn is not hit.
 */
private fun cutButtonX(
    pictures: List<Clip>,
    i: Int,
    selected: String?,
    x: (Double) -> Float,
    minWidth: Float,
): Float? {
    val a = pictures[i]
    val b = pictures[i + 1]
    if (abs(a.end - b.start) > 1e-3) return null
    if (a.id == selected || b.id == selected) return null
    val cx = x(b.start)
    if (cx - x(a.start) < minWidth || x(b.end) - cx < minWidth) return null
    return cx
}

/**
 * The preview of a trim drag: the clip's end moved by [delta]. On the main
 * lane the clip keeps its start, a head trim moves the source window
 * instead, and everything starting at or after the clip's old end shifts
 * by the same amount as the end (the lane ripples behind the trim).
 */
private fun trimPreview(
    chosen: Clip,
    edge: String,
    delta: Double,
    wanted: Double,
    plan: TrimPlan,
    row: Int,
    snappedAt: Double?,
): DragPreview {
    if (plan.ripple) {
        val speed = chosen.speed.coerceAtLeast(1e-6)
        val badge = if (edge == "start") {
            when {
                wanted < plan.low - 0.02 && plan.low >= -1e-4 -> "已到素材开头，无法再往前取"
                delta < -1e-3 -> "片头取回 +%.1fs".format(-delta)
                delta > 1e-3 -> "片头裁短 −%.1fs".format(delta)
                else -> null
            }
        } else {
            when {
                wanted > plan.high + 0.02 -> "已到素材结尾"
                delta > 1e-3 -> "片尾延长 +%.1fs".format(delta)
                delta < -1e-3 -> "片尾裁短 −%.1fs".format(-delta)
                else -> null
            }
        }
        return if (edge == "start") {
            // Left handle tracks the finger directly; when recovering earlier frames (delta < 0),
            // preceding clips slide left to make room, then ripple settles on release.
            DragPreview(
                clipId = chosen.id,
                start = chosen.start + delta,
                duration = chosen.duration - delta,
                row = row,
                snappedAt = snappedAt,
                sourceStart = chosen.sourceStart + delta * speed,
                shiftBefore = if (delta < -1e-4) chosen.start else null,
                shiftBeforeBy = if (delta < -1e-4) delta else 0.0,
                trimBadge = badge,
            )
        } else {
            DragPreview(
                clipId = chosen.id,
                start = chosen.start,
                duration = chosen.duration + delta,
                row = row,
                snappedAt = snappedAt,
                shiftFrom = chosen.end,
                shiftBy = delta,
                trimBadge = badge,
            )
        }
    }
    return if (edge == "start") {
        DragPreview(chosen.id, chosen.start + delta, chosen.duration - delta, row, snappedAt)
    } else {
        DragPreview(chosen.id, chosen.start, chosen.duration + delta, row, snappedAt)
    }
}

private fun ruleStyle() = TextStyle(color = ConcatColors.fgDim, fontSize = 9.sp, fontFamily = Inter, fontFeatureSettings = "tnum")

/** Time along the top: a labelled tick every so often and dots between. */
private fun DrawScope.drawRuler(measurer: TextMeasurer, position: Double, scale: Float, centre: Float, quick: Boolean = false) {
    drawRect(ConcatColors.page, Offset.Zero, Size(size.width, RULER.toPx()))
    val step = when {
        scale > 90.dp.toPx() -> 1.0
        scale > 40.dp.toPx() -> 2.0
        scale > 15.dp.toPx() -> 5.0
        else -> 10.0
    }
    val first = floor((position - centre / scale) / step) * step
    val last = ceil((position + centre / scale) / step) * step
    var tick = max(0.0, first)
    val label = ruleStyle()
    val mid = 8.dp.toPx()
    while (tick <= last) {
        val at = centre + ((tick - position) * scale).toFloat()
        val seconds = tick.toLong()
        if (!quick) {
            // Measured first and drawn only where it fits: drawText given a place
            // past the right edge asks for a negative width and throws.
            val text = measurer.measure("%02d:%02d".format(seconds / 60, seconds % 60), label)
            val x = at - text.size.width / 2f
            if (x >= 0f && x + text.size.width <= size.width && abs(at - centre) > text.size.width / 2f + 2.dp.toPx()) {
                drawText(text, topLeft = Offset(x, mid - text.size.height / 2f))
            }
        } else if (at in 0f..size.width) {
            drawLine(ConcatColors.fgDim, Offset(at, mid - 4.dp.toPx()), Offset(at, mid + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
        }
        val half = centre + ((tick + step / 2 - position) * scale).toFloat()
        if (half in 0f..size.width) drawCircle(ConcatColors.fgDim, 1.2.dp.toPx(), Offset(half, mid))
        tick += step
    }
}

private fun DrawScope.glyph(painter: VectorPainter, topLeft: Offset, size: Float, tint: Color) {
    translate(topLeft.x, topLeft.y) {
        with(painter) { draw(Size(size, size), colorFilter = ColorFilter.tint(tint)) }
    }
}

private fun kindGlyph(glyphs: TimelineGlyphs, clip: Clip): VectorPainter = when (clip.kind) {
    ClipKind.Text -> glyphs.text
    ClipKind.Shape -> glyphs.shapes
    ClipKind.Audio, ClipKind.SoundLayer -> glyphs.music
    ClipKind.Image -> glyphs.image
    ClipKind.Video -> glyphs.film
    ClipKind.Transition -> glyphs.transition
    ClipKind.Layer -> glyphs.filter
    ClipKind.Other -> glyphs.shapes
}

/** One clip on its lane: filmstrip, waveform or kind colour, with its badges. */
private fun DrawScope.drawClip(
    measurer: TextMeasurer,
    glyphs: TimelineGlyphs,
    media: MediaCache,
    projectPath: String,
    view: ProjectView,
    clip: Clip,
    left: Float,
    right: Float,
    row: LaneRow,
    alpha: Float,
    quick: Boolean = false,
) {
    if (right < 0 || left > size.width) return
    val kind = KindColors.of(clip.kind)
    val inset = if (row.main) 0f else 1.dp.toPx()
    val box = Rect(left + 1f, row.top + inset, max(left + 3f, right - 1f), row.bottom - inset)
    val corner = CornerRadius((if (row.main) 6 else 5).dp.toPx())
    val shape = Path().apply { addRoundRect(RoundRect(box, corner)) }
    val file = view.mediaOf(clip)?.path
    if (quick) {
        // A drag in flight: no text to lay out and no new decode asked
        // for. Pictures already decoded stay on the lane, edge repeated,
        // so a drag never empties a strip that was there a moment ago.
        val fill = if ((clip.kind == ClipKind.Video || clip.kind == ClipKind.Image || clip.kind == ClipKind.Audio) && file != null) {
            kind.well
        } else {
            kind.color.copy(alpha = 0.92f)
        }
        clipPath(shape) {
            drawRect(fill.copy(alpha = alpha), box.topLeft, box.size)
            if ((clip.kind == ClipKind.Video || clip.kind == ClipKind.Image) && file != null) {
                drawFilmstrip(media, file, clip, box, alpha, peekOnly = true)
            }
        }
        return
    }
    clipPath(shape) {
        when {
            (clip.kind == ClipKind.Video || clip.kind == ClipKind.Image) && file != null -> {
                drawRect(kind.well.copy(alpha = alpha), box.topLeft, box.size)
                drawFilmstrip(media, file, clip, box, alpha)
                if (!row.main) {
                    // An overlay's strip is darkened under its label.
                    drawRect(Color.Black.copy(alpha = 0.25f * alpha), box.topLeft, box.size)
                }
            }
            clip.kind == ClipKind.Audio && file != null -> {
                drawRect(kind.well.copy(alpha = alpha), box.topLeft, box.size)
                val wave = Rect(box.left, box.top + 13.dp.toPx(), box.right, box.bottom - 1.dp.toPx())
                drawWaveform(media, projectPath, file, clip, wave, kind.color.copy(alpha = alpha))
            }
            else -> {
                drawRect(kind.color.copy(alpha = 0.92f * alpha), box.topLeft, box.size)
            }
        }
    }

    val width = box.width
    val glyphSize = 14.dp.toPx()
    var labelLeft = box.left + 6.dp.toPx()
    val clipLeftOnScreen = max(box.left, 0f)
    if (!row.main && width > 22.dp.toPx()) {
        // A sound's name sits small above its waveform; the rest are centred.
        val sound = clip.kind == ClipKind.Audio
        val size = if (sound) 10.dp.toPx() else glyphSize
        val lineY = if (sound) box.top + 7.dp.toPx() else row.centre
        labelLeft = clipLeftOnScreen + 6.dp.toPx()
        glyph(kindGlyph(glyphs, clip), Offset(labelLeft, lineY - size / 2f), size, Color.White.copy(alpha = alpha))
        labelLeft += size + 4.dp.toPx()
        val room = (box.right - labelLeft - 6.dp.toPx()).toInt()
        if (room > 12.dp.toPx()) {
            val laid = measurer.measure(
                clip.name.ifBlank { clip.kind.name },
                TextStyle(color = Color.White.copy(alpha = if (sound) 0.85f * alpha else alpha), fontSize = if (sound) 9.sp else 11.sp, fontFamily = Inter),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = room),
            )
            drawText(laid, topLeft = Offset(labelLeft, lineY - laid.size.height / 2f))
        }
    }

    // Badges along the top: speed when it is not 1x, muted, and the effects dot.
    var badgeX = box.left + 4.dp.toPx()
    val badgeY = box.top + 3.dp.toPx()
    if (row.main && abs(clip.speed - 1.0) > 1e-3 && width > 36.dp.toPx()) {
        badgeX += drawBadge(measurer, "%.1fx".format(clip.speed), Offset(max(badgeX, 4.dp.toPx()), badgeY)) + 4.dp.toPx()
    }
    if (row.main && clip.muted && width > 28.dp.toPx()) {
        val s = 12.dp.toPx()
        drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(max(badgeX, 4.dp.toPx()), badgeY), Size(s + 6.dp.toPx(), s + 4.dp.toPx()), CornerRadius(4.dp.toPx()))
        glyph(glyphs.volumeOff, Offset(max(badgeX, 4.dp.toPx()) + 3.dp.toPx(), badgeY + 2.dp.toPx()), s, Color.White)
    }
    if (clip.videoEffects.isNotEmpty() && clip.kind != ClipKind.Transition && width > 18.dp.toPx()) {
        drawCircle(ConcatColors.accent, 3.dp.toPx(), Offset(box.right - 7.dp.toPx(), box.top + 7.dp.toPx()))
    }
}

/** A small dark pill with white text; its width. */
private fun DrawScope.drawBadge(measurer: TextMeasurer, text: String, at: Offset, background: Color = Color.Black.copy(alpha = 0.6f)): Float {
    val laid = measurer.measure(text, TextStyle(color = Color.White, fontSize = 9.sp, fontFamily = Inter, fontFeatureSettings = "tnum"))
    val pad = 4.dp.toPx()
    val w = laid.size.width + pad * 2
    drawRoundRect(background, at, Size(w, laid.size.height + 2.dp.toPx()), CornerRadius(4.dp.toPx()))
    drawText(laid, topLeft = Offset(at.x + pad, at.y + 1.dp.toPx()))
    return w
}

/**
 * Square tiles of the clip's own frames, left to right at the lane's height,
 * each sampled from the fixed window of the file it falls in. A window is
 * loaded once and serves every clip that shows it, so trimming, moving and
 * zooming never empty the strip.
 */
private fun DrawScope.drawFilmstrip(media: MediaCache, file: String, clip: Clip, box: Rect, alpha: Float, peekOnly: Boolean = false) {
    val tile = box.height
    val tilesWanted = ceil(box.width / tile).toInt().coerceAtLeast(1)
    val height = MediaCache.heightBucket(tile.roundToInt())
    val from = if (clip.kind == ClipKind.Image) 0.0 else clip.sourceStart
    val to = if (clip.kind == ClipKind.Image) 0.0 else clip.sourceStart + clip.duration * clip.speed
    val span = to - from
    val first = max(0, floor((0f - box.left) / tile).toInt())
    val last = min(tilesWanted - 1, ceil((size.width - box.left) / tile).toInt())
    for (i in first..last) {
        val centreAt = ((i * tile + tile / 2f) / box.width).coerceIn(0f, 0.9999f)
        val t = from + centreAt * span
        val key = if (span > 0.0) {
            val start = MediaCache.windowStart(t)
            StripKey(file, start, start + MediaCache.WINDOW_SECONDS, height)
        } else {
            StripKey(file, 0.0, 0.0, height)
        }
        val strip = (if (peekOnly) media.peek(key) else media.strip(key)) ?: continue
        val stripSpan = strip.to - strip.from
        val j = if (stripSpan > 0.0) {
            (((t - strip.from) / stripSpan) * strip.count).toInt().coerceIn(0, strip.count - 1)
        } else {
            0
        }
        val srcTileWidth = strip.image.width / strip.count
        val srcSide = min(srcTileWidth, strip.image.height)
        val srcX = j * srcTileWidth + (srcTileWidth - srcSide) / 2
        val srcY = (strip.image.height - srcSide) / 2
        drawImage(
            strip.image,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcSide, srcSide),
            dstOffset = IntOffset((box.left + i * tile).roundToInt(), box.top.roundToInt()),
            dstSize = IntSize(ceil(tile).toInt() + 1, box.height.roundToInt()),
            alpha = alpha,
        )
    }
}

/** The clip's stretch of its file's loudness outline, mirrored about the lane's middle. */
private fun DrawScope.drawWaveform(media: MediaCache, projectPath: String, file: String, clip: Clip, box: Rect, colour: Color) {
    val peaks = media.peaks(projectPath, file) ?: return
    if (peaks.max.isEmpty()) return
    val mid = box.center.y
    val half = box.height * 0.42f
    val step = 2.dp.toPx()
    val scale = box.width / clip.duration.coerceAtLeast(1e-6)
    var x = max(box.left, 0f)
    val end = min(box.right, size.width)
    while (x < end) {
        val t = clip.sourceStart + (x - box.left) / scale * clip.speed
        val i = (t * peaks.perSecond).toInt()
        if (i in peaks.max.indices) {
            val top = mid - peaks.max[i].coerceIn(0f, 1f) * half
            val bottom = mid - peaks.min.getOrElse(i) { -peaks.max[i] }.coerceIn(-1f, 0f) * half
            drawLine(colour, Offset(x, top), Offset(x, max(bottom, top + 1f)), strokeWidth = step * 0.6f)
        }
        x += step
    }
}

/** The selected clip's frame: 3dp lime, white handles outside each end, and its length. */
private fun DrawScope.drawSelection(measurer: TextMeasurer, clip: Clip, left: Float, right: Float, row: LaneRow, alpha: Float, quick: Boolean = false) {
    if (right < -HANDLE.toPx() || left > size.width + HANDLE.toPx()) return
    val stroke = 3.dp.toPx()
    val top = row.top - stroke / 2f
    val bottom = row.bottom + stroke / 2f
    val lime = ConcatColors.accent.copy(alpha = alpha)
    drawRoundRect(
        lime,
        Offset(left, top),
        Size(max(2f, right - left), bottom - top),
        CornerRadius(2.dp.toPx()),
        style = Stroke(width = stroke),
    )
    val handle = HANDLE.toPx()
    val radius = CornerRadius(6.dp.toPx())
    val white = Color.White.copy(alpha = alpha)
    val noHeadRoom = row.main && (clip.kind == ClipKind.Video || clip.kind == ClipKind.Audio) && clip.sourceStart <= 1e-4
    val leftColor = if (noHeadRoom) Color(0xFFB0B0B8).copy(alpha = alpha) else white
    val grip = ConcatColors.page.copy(alpha = alpha)
    val height = bottom - top + stroke
    val y = top - stroke / 2f
    // Left handle: rounded on the outside; subtle muted tint when sourceStart == 0 (no left headroom).
    val leftHandle = Path().apply {
        addRoundRect(RoundRect(Rect(left - handle, y, left, y + height), topLeft = radius, bottomLeft = radius))
    }
    drawPath(leftHandle, leftColor)
    val rightHandle = Path().apply {
        addRoundRect(RoundRect(Rect(right, y, right + handle, y + height), topRight = radius, bottomRight = radius))
    }
    drawPath(rightHandle, white)
    val gripHalf = min(8.dp.toPx(), height * 0.22f)
    val mid = row.centre
    drawLine(grip, Offset(left - handle / 2f, mid - gripHalf), Offset(left - handle / 2f, mid + gripHalf), 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(grip, Offset(right + handle / 2f, mid - gripHalf), Offset(right + handle / 2f, mid + gripHalf), 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)

    // The duration badge, at the bottom left inside the clip (on screen).
    if (!quick && right - left > 34.dp.toPx()) {
        val laid = measurer.measure(secondsLabel(clip.duration), TextStyle(color = Color.White, fontSize = 9.sp, fontFamily = Inter, fontFeatureSettings = "tnum"))
        val pad = 4.dp.toPx()
        val bx = max(left + 4.dp.toPx(), 4.dp.toPx()).coerceAtMost(right - laid.size.width - pad * 2 - 4.dp.toPx())
        val by = row.bottom - laid.size.height - 5.dp.toPx()
        if (row.height >= 40.dp.toPx()) {
            drawRoundRect(Color.Black.copy(alpha = 0.65f * alpha), Offset(bx, by), Size(laid.size.width + pad * 2, laid.size.height + 2.dp.toPx()), CornerRadius(4.dp.toPx()))
            drawText(laid, topLeft = Offset(bx + pad, by + 1.dp.toPx()), alpha = alpha)
        }
    }

    // The keys already set, as diamonds along the top inside edge.
    if (!quick && right - left > 28.dp.toPx() && clip.keys.isNotEmpty()) {
        val marks = clip.keys.values.flatten()
            .filter { it in -0.001..1.001 }
            .map { it.coerceIn(0.0, 1.0) }
            .distinctBy { (it * 1000).roundToInt() }
        val half = 3.dp.toPx()
        val y = row.top + 8.dp.toPx()
        for (at in marks) {
            val x = left + (at * (right - left)).toFloat()
            val diamond = Path().apply {
                moveTo(x, y - half)
                lineTo(x + half, y)
                lineTo(x, y + half)
                lineTo(x - half, y)
                close()
            }
            drawPath(diamond, Color.White.copy(alpha = 0.95f * alpha))
            drawPath(diamond, ConcatColors.accent.copy(alpha = alpha), style = Stroke(width = 1.dp.toPx()))
        }
    }

    // The markers set, as short ticks along the bottom inside edge.
    if (!quick && right - left > 28.dp.toPx() && clip.markers.isNotEmpty() && clip.duration > 0.0) {
        val marks = clip.markers.map { (it.at / clip.duration).coerceIn(0.0, 1.0) }
            .distinctBy { (it * 1000).roundToInt() }
        val tickTop = row.bottom - 11.dp.toPx()
        val tickBottom = row.bottom - 3.dp.toPx()
        for (at in marks) {
            val x = left + (at * (right - left)).toFloat()
            drawLine(
                Color.White.copy(alpha = 0.95f * alpha),
                Offset(x, tickTop),
                Offset(x, tickBottom),
                1.5.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}

/** Before the main track, its cover and its sound switch; after it, "+"; on each cut, a transition button. */
private fun DrawScope.drawMainExtras(
    measurer: TextMeasurer,
    glyphs: TimelineGlyphs,
    media: MediaCache,
    view: ProjectView,
    main: LaneRow,
    selected: String?,
    cover: ImageBitmap?,
    x: (Double) -> Float,
) {
    val clips = view.clips.filter { it.trackId == main.trackId }.sortedBy { it.start }
    // Only the pictures take cuts and the add tile; older sound does not.
    val pictures = clips.filter { it.kind == ClipKind.Video || it.kind == ClipKind.Image }

    // The cover: the one the project names, or a square of the first frame; labelled.
    val coverRight = x(0.0) - 12.dp.toPx()
    val side = main.height
    val coverLeft = coverRight - side
    if (coverRight > 0) {
        val rect = Rect(coverLeft, main.top, coverRight, main.bottom)
        val shape = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(6.dp.toPx()))) }
        clipPath(shape) {
            drawRect(ConcatColors.raised, rect.topLeft, rect.size)
            val first = clips.firstOrNull { it.kind == ClipKind.Video || it.kind == ClipKind.Image }
            val file = first?.let { view.mediaOf(it)?.path }
            if (cover != null) {
                drawImage(
                    cover,
                    dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                    dstSize = IntSize(rect.width.roundToInt(), rect.height.roundToInt()),
                )
            } else if (first != null && file != null) {
                drawFilmstrip(media, file, first.copy(duration = first.duration.coerceAtMost(0.5)), rect, 1f)
            }
            drawRect(Color.Black.copy(alpha = 0.72f), Offset(rect.left, rect.bottom - 16.dp.toPx()), Size(rect.width, 16.dp.toPx()))
        }
        drawRoundRect(ConcatColors.lineStrong, rect.topLeft, rect.size, CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
        val laid = measurer.measure("封面", TextStyle(color = Color.White, fontSize = 9.sp, fontFamily = Inter))
        drawText(laid, topLeft = Offset(rect.center.x - laid.size.width / 2f, rect.bottom - 8.dp.toPx() - laid.size.height / 2f))

        // The main track's own sound: on or off.
        val videos = clips.filter { it.kind == ClipKind.Video }
        if (videos.isNotEmpty()) {
            val muted = videos.all { it.muted }
            val r = 15.dp.toPx()
            val cx = coverLeft - 10.dp.toPx() - r
            if (cx + r > 0) {
                drawCircle(ConcatColors.raised, r, Offset(cx, main.centre - 6.dp.toPx()))
                val g = 16.dp.toPx()
                glyph(if (muted) glyphs.volumeOff else glyphs.volume, Offset(cx - g / 2, main.centre - 6.dp.toPx() - g / 2), g, if (muted) ConcatColors.fgMuted else ConcatColors.fg)
                val label = measurer.measure(if (muted) "已静音" else "有声", TextStyle(color = ConcatColors.fgMuted, fontSize = 8.sp, fontFamily = Inter))
                drawText(label, topLeft = Offset(cx - label.size.width / 2f, main.centre + r - 4.dp.toPx()))
            }
        }
    }

    // A transition button on every cut between two clips that touch, when both are wide enough to hold it.
    val transitions = view.clips.filter { it.kind == ClipKind.Transition }
    val minWidth = CUT_ROOM.toPx()
    for (i in 0 until pictures.size - 1) {
        val cx = cutButtonX(pictures, i, selected, x, minWidth) ?: continue
        if (cx < -20 || cx > size.width + 20) continue
        val b = pictures[i + 1]
        val s = CUT_BUTTON.toPx()
        val has = transitions.any { it.start <= b.start + 1e-3 && it.end >= b.start - 1e-3 }
        drawRoundRect(
            if (has) ConcatColors.accent else Color.White,
            Offset(cx - s / 2, main.centre - s / 2),
            Size(s, s),
            CornerRadius(5.dp.toPx()),
        )
        drawRoundRect(ConcatColors.page.copy(alpha = 0.5f), Offset(cx - s / 2, main.centre - s / 2), Size(s, s), CornerRadius(5.dp.toPx()), style = Stroke(1.dp.toPx()))
        val g = 14.dp.toPx()
        glyph(glyphs.transition, Offset(cx - g / 2, main.centre - g / 2), g, ConcatColors.onAccent)
    }

    // "+" after the last picture: more media.
    val end = pictures.maxOfOrNull { it.end } ?: 0.0
    val plusLeft = x(end) + 12.dp.toPx()
    if (plusLeft < size.width) {
        val s = PLUS.toPx()
        drawRoundRect(Color.White, Offset(plusLeft, main.centre - s / 2), Size(s, s), CornerRadius(8.dp.toPx()))
        val g = 22.dp.toPx()
        glyph(glyphs.plus, Offset(plusLeft + (s - g) / 2, main.centre - g / 2), g, ConcatColors.page)
        if (clips.isEmpty()) {
            val hint = measurer.measure("添加媒体", TextStyle(color = ConcatColors.fgMuted, fontSize = 13.sp, fontFamily = Inter))
            val hx = plusLeft + s + 10.dp.toPx()
            if (hx + hint.size.width <= size.width) drawText(hint, topLeft = Offset(hx, main.centre - hint.size.height / 2f))
        }
    }
}
