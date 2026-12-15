package app.concat.editor.ui.editor

import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.api.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTrimTest {
    private fun clip(
        id: String,
        start: Double,
        duration: Double,
        sourceStart: Double,
        mediaId: String = "m1",
        trackId: String = "t1",
        kind: ClipKind = ClipKind.Video,
        speed: Double = 1.0,
        curve: List<Pair<Double, Double>> = emptyList(),
    ) = Clip(
        id = id, trackId = trackId, mediaId = mediaId, name = id, kind = kind,
        start = start, duration = duration, sourceStart = sourceStart,
        volume = 1.0, speed = speed, text = null, speedCurve = curve,
    )

    private fun view(clips: List<Clip>, media: List<MediaItem> = listOf(MediaItem("m1", "/a.mp4", "a.mp4", "video", 80.0))) = ProjectView(
        name = "t", width = 1920, height = 1080, rateNum = 30, rateDen = 1,
        canUndo = false, canRedo = false,
        media = media,
        tracks = listOf(Track("t1", true, false), Track("t2", true, false)),
        clips = clips, createdId = null,
    )

    /** One long video split at 40 s: the first half [0, 40] and the second [40, 80], both from source 0..80. */
    private fun split() = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0)))

    @Test fun pullingTheFirstHalfTailRightRipplesTheLaneAndIsOneTrim() {
        val v = split()
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertTrue(plan.ripple)
        assertEquals(40.0, plan.high, 1e-9)
        assertEquals(
            listOf(TrimStep("a", "end", 2.0)),
            plan.steps(a, "end", 2.0),
        )
    }

    @Test fun pullingTheSecondHalfHeadLeftKeepsItsStartAndIsOneTrim() {
        val v = split()
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertTrue(plan.ripple)
        assertEquals(-40.0, plan.low, 1e-9)
        assertEquals(
            listOf(TrimStep("b", "start", -2.0)),
            plan.steps(b, "start", -2.0),
        )
    }

    @Test fun shorteningOnTheMainLaneRipplesBack() {
        val v = split()
        val a = v.clips[0]
        val planA = MainTrim.plan(v, a, "end")
        assertTrue(planA.ripple)
        assertEquals(listOf(TrimStep("a", "end", -3.0)), planA.steps(a, "end", -3.0))
        val b = v.clips[1]
        val planB = MainTrim.plan(v, b, "start")
        assertTrue(planB.ripple)
        assertEquals(listOf(TrimStep("b", "start", 3.0)), planB.steps(b, "start", 3.0))
    }

    @Test fun aHeadWithNoSpareSourceStopsAtTheFilesStart() {
        // b starts 5 s into its file, so it can only reach 5 s back.
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 5.0)))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertEquals(-5.0, plan.low, 1e-9)
        assertEquals(listOf(TrimStep("b", "start", -5.0)), plan.steps(b, "start", -10.0))
    }

    @Test fun aTailWithLittleSourceLeftStopsAtWhatTheFileHolds() {
        // Media is 42 s long: a [0, 40] has 2 s after it, b comes from another file.
        val media = listOf(
            MediaItem("m1", "/a.mp4", "a.mp4", "video", 42.0),
            MediaItem("m2", "/b.mp4", "b.mp4", "video", 80.0),
        )
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, mediaId = "m2")), media)
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertEquals(2.0, plan.high, 1e-9)
        assertEquals(listOf(TrimStep("a", "end", 2.0)), plan.steps(a, "end", 5.0))
    }

    @Test fun aClipAtTheSourceStartCannotExtendItsHeadEarlier() {
        val v = split()
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "start")
        assertTrue(plan.ripple)
        assertEquals(0.0, plan.low, 1e-9)
        assertEquals(emptyList<TrimStep>(), plan.steps(a, "start", -2.0))
    }

    @Test fun aClipAtTheFilesEndCannotExtendItsTailFurther() {
        val media = listOf(
            MediaItem("m1", "/a.mp4", "a.mp4", "video", 40.0),
            MediaItem("m2", "/b.mp4", "b.mp4", "video", 80.0),
        )
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, mediaId = "m2")), media)
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertTrue(plan.ripple)
        assertEquals(0.0, plan.high, 1e-9)
        assertEquals(emptyList<TrimStep>(), plan.steps(a, "end", 2.0))
    }

    @Test fun lanesOtherThanTheMainOneNeverRippleAndStopAtTheNeighbour() {
        val v = view(
            listOf(
                clip("main", 0.0, 40.0, 0.0),
                clip("c", 0.0, 40.0, 0.0, trackId = "t2"),
                clip("d", 40.0, 40.0, 40.0, trackId = "t2"),
            )
        )
        val c = v.clips[1]
        val planC = MainTrim.plan(v, c, "end")
        assertFalse(planC.ripple)
        assertEquals(emptyList<TrimStep>(), planC.steps(c, "end", 2.0))
        val d = v.clips[2]
        val planD = MainTrim.plan(v, d, "start")
        assertFalse(planD.ripple)
        assertEquals(emptyList<TrimStep>(), planD.steps(d, "start", -2.0))
        assertEquals(listOf(TrimStep("d", "start", 3.0)), planD.steps(d, "start", 3.0))
    }

    @Test fun aCurvedSpeedClipStillRipplesOnTheMainLane() {
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, curve = listOf(0.0 to 1.0, 1.0 to 2.0))))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertTrue(plan.ripple)
        assertEquals(listOf(TrimStep("b", "start", -2.0)), plan.steps(b, "start", -2.0))
    }

    @Test fun aDoubleSpeedClipReachesHalfTheSecondsBack() {
        // b (40..80 source) plays at 2x: 20 s on the timeline (40..60), head spare = 40 / 2 = 20 s.
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 20.0, 40.0, speed = 2.0)))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertEquals(-20.0, plan.low, 1e-9)
        assertEquals(listOf(TrimStep("b", "start", -4.0)), plan.steps(b, "start", -4.0))
    }

    @Test fun anImageOnTheMainLaneCanBeStretchedBothWays() {
        val media = listOf(MediaItem("m1", "/a.png", "a.png", "image", null))
        val v = view(listOf(clip("a", 0.0, 5.0, 0.0, kind = ClipKind.Image)), media)
        val a = v.clips[0]
        assertTrue(MainTrim.plan(v, a, "start").ripple)
        assertEquals(listOf(TrimStep("a", "start", -5.0)), MainTrim.plan(v, a, "start").steps(a, "start", -5.0))
        assertEquals(listOf(TrimStep("a", "end", 5.0)), MainTrim.plan(v, a, "end").steps(a, "end", 5.0))
    }

    @Test fun aDragInsideTheThresholdChangesNothing() {
        val v = split()
        val a = v.clips[0]
        assertEquals(emptyList<TrimStep>(), MainTrim.plan(v, a, "end").steps(a, "end", 5e-5))
    }
}
