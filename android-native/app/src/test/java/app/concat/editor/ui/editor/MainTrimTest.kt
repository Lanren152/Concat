package app.concat.editor.ui.editor

import app.concat.editor.api.Clip
import app.concat.editor.api.ClipKind
import app.concat.editor.api.MediaItem
import app.concat.editor.api.ProjectView
import app.concat.editor.api.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun pullingTheFirstHalfTailRightRollsTheCutAndKeepsTheTotal() {
        val v = split()
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertEquals("b", plan.partner?.id)
        assertEquals(0.0, plan.gap, 1e-9)
        assertEquals(39.9833, plan.high, 1e-3)
        assertEquals(
            listOf(TrimStep("b", "start", 2.0), TrimStep("a", "end", 2.0)),
            plan.steps(a, "end", 2.0),
        )
    }

    @Test fun pullingTheSecondHalfHeadLeftRollsTheCutTheOtherWay() {
        val v = split()
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertEquals("a", plan.partner?.id)
        assertEquals(-39.9833, plan.low, 1e-3)
        assertEquals(
            listOf(TrimStep("a", "end", -2.0), TrimStep("b", "start", -2.0)),
            plan.steps(b, "start", -2.0),
        )
    }

    @Test fun withBothHalvesTouchingShorteningNeverRolls() {
        val v = split()
        val a = v.clips[0]
        assertEquals(listOf(TrimStep("a", "end", -3.0)), MainTrim.plan(v, a, "end").steps(a, "end", -3.0))
        val b = v.clips[1]
        assertEquals(listOf(TrimStep("b", "start", 3.0)), MainTrim.plan(v, b, "start").steps(b, "start", 3.0))
    }

    @Test fun aGapFillsFirstAndOnlyTheRestRolls() {
        // The tail of a was shortened by 3 s: a [0, 37], gap 3 s, b [40, 80].
        val v = view(listOf(clip("a", 0.0, 37.0, 0.0), clip("b", 40.0, 40.0, 40.0)))
        val a = v.clips[0]
        val planA = MainTrim.plan(v, a, "end")
        assertEquals(3.0, planA.gap, 1e-9)
        assertEquals(listOf(TrimStep("a", "end", 2.0)), planA.steps(a, "end", 2.0))
        assertEquals(
            listOf(TrimStep("b", "start", 2.0), TrimStep("a", "end", 5.0)),
            planA.steps(a, "end", 5.0),
        )
        val b = v.clips[1]
        val planB = MainTrim.plan(v, b, "start")
        assertEquals(3.0, planB.gap, 1e-9)
        assertEquals(listOf(TrimStep("b", "start", -2.0)), planB.steps(b, "start", -2.0))
        assertEquals(
            listOf(TrimStep("a", "end", -2.0), TrimStep("b", "start", -5.0)),
            planB.steps(b, "start", -5.0),
        )
    }

    @Test fun aHeadWithNoSpareSourceStopsAfterTheGap() {
        // b starts 5 s into its file, so it can only reach 5 s back.
        val v = view(listOf(clip("a", 0.0, 37.0, 0.0), clip("b", 40.0, 40.0, 5.0)))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertEquals(-5.0, plan.low, 1e-9)
        assertEquals(
            listOf(TrimStep("a", "end", -2.0), TrimStep("b", "start", -5.0)),
            plan.steps(b, "start", -10.0),
        )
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
        assertEquals(
            listOf(TrimStep("b", "start", 2.0), TrimStep("a", "end", 2.0)),
            plan.steps(a, "end", 5.0),
        )
    }

    @Test fun aNeighbourThatWouldVanishStillYieldsOnlyToItsFloor() {
        val v = view(listOf(clip("a", 0.0, 39.5, 0.0), clip("b", 39.5, 0.5, 39.5)))
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertEquals(0.4833, plan.high, 1e-3)
        assertEquals(0.4833, plan.steps(a, "end", 5.0)[0].delta, 1e-3)
    }

    @Test fun aTailWithNoRoomBehindTheFileNeverRolls() {
        // a uses the whole 80 s file up to 40 s... and b starts at 40: a can roll.
        // Here a is already at the file's end: media 40 s, a [0, 40], b [40, 80] from another file.
        val media = listOf(
            MediaItem("m1", "/a.mp4", "a.mp4", "video", 40.0),
            MediaItem("m2", "/b.mp4", "b.mp4", "video", 80.0),
        )
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, mediaId = "m2")), media)
        val a = v.clips[0]
        val plan = MainTrim.plan(v, a, "end")
        assertNull(plan.partner)
        assertEquals(0.0, plan.high, 1e-9)
        assertEquals(emptyList<TrimStep>(), plan.steps(a, "end", 2.0))
    }

    @Test fun lanesOtherThanTheMainOneNeverRoll() {
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, trackId = "t2")))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertNull(plan.partner)
        assertEquals(listOf(TrimStep("b", "start", -2.0)), plan.steps(b, "start", -2.0))
    }

    @Test fun aCurvedSpeedNeverRolls() {
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 40.0, 40.0, curve = listOf(0.0 to 1.0, 1.0 to 2.0))))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertNull(plan.partner)
        assertEquals(0.0, plan.low, 1e-9)
        assertEquals(emptyList<TrimStep>(), plan.steps(b, "start", -2.0))
    }

    @Test fun aDoubleSpeedClipReachesHalfTheSecondsBack() {
        // b (40..80 source) plays at 2x: 20 s on the timeline (40..60), head spare = 40 / 2 = 20 s.
        val v = view(listOf(clip("a", 0.0, 40.0, 0.0), clip("b", 40.0, 20.0, 40.0, speed = 2.0)))
        val b = v.clips[1]
        val plan = MainTrim.plan(v, b, "start")
        assertEquals(-20.0, plan.low, 1e-9)
        val steps = plan.steps(b, "start", -4.0)
        assertEquals(listOf(TrimStep("a", "end", -4.0), TrimStep("b", "start", -4.0)), steps)
    }

    @Test fun aDragInsideTheThresholdChangesNothing() {
        val v = split()
        val a = v.clips[0]
        assertEquals(emptyList<TrimStep>(), MainTrim.plan(v, a, "end").steps(a, "end", 5e-5))
    }
}
