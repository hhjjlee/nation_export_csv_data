package com.subtitlemaker.app.cut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CutTimelineTest {
    private val a = CutSource("content://a", "a.mp4", 10_000, 1920, 1080)
    private val b = CutSource("content://b", "b.mp4", 4_000, 1080, 1920)

    @Test fun initial_oneClipPerSource_inPickOrder() =
        assertEquals(listOf(CutClip(0, 0, 10_000), CutClip(1, 0, 4_000)), CutTimeline.initial(listOf(a, b)))

    @Test fun initial_skipsSourcesWithoutLength() =
        assertEquals(listOf(CutClip(1, 0, 4_000)), CutTimeline.initial(listOf(a.copy(durationMs = 0), b)))

    @Test fun totalAndStarts() {
        val clips = CutTimeline.initial(listOf(a, b))
        assertEquals(14_000, CutTimeline.total(clips))
        assertEquals(0, CutTimeline.startOf(clips, 0))
        assertEquals(10_000, CutTimeline.startOf(clips, 1))
    }

    @Test fun locate_findsClipAndOffset() {
        val clips = CutTimeline.initial(listOf(a, b))
        assertEquals(CutTimeline.Spot(0, 2_500), CutTimeline.locate(clips, 2_500))
        assertEquals(CutTimeline.Spot(1, 1_000), CutTimeline.locate(clips, 11_000))
        assertEquals(CutTimeline.Spot(1, 4_000), CutTimeline.locate(clips, 99_000))
        assertEquals(CutTimeline.Spot(0, 0), CutTimeline.locate(clips, -5))
        assertNull(CutTimeline.locate(emptyList(), 0))
    }

    @Test fun split_atGlobalTime() = assertEquals(
        listOf(CutClip(0, 0, 3_000), CutClip(0, 3_000, 10_000), CutClip(1, 0, 4_000)),
        CutTimeline.split(CutTimeline.initial(listOf(a, b)), 3_000),
    )

    @Test fun split_insideSecondClip_usesSourceTime() = assertEquals(
        listOf(CutClip(0, 0, 10_000), CutClip(1, 0, 1_500), CutClip(1, 1_500, 4_000)),
        CutTimeline.split(CutTimeline.initial(listOf(a, b)), 11_500),
    )

    @Test fun split_tooCloseToAnEdge_doesNothing() {
        val clips = CutTimeline.initial(listOf(a, b))
        assertEquals(clips, CutTimeline.split(clips, 50))
        assertEquals(clips, CutTimeline.split(clips, 9_950))
        assertEquals(clips, CutTimeline.split(clips, 10_000))
    }

    @Test fun removeRange_acrossTwoClips() = assertEquals(
        listOf(CutClip(0, 0, 8_000), CutClip(1, 1_000, 4_000)),
        CutTimeline.removeRange(CutTimeline.initial(listOf(a, b)), 8_000, 11_000),
    )

    @Test fun removeRange_orderOfEndsDoesNotMatter() =
        assertEquals(listOf(CutClip(0, 0, 2_000), CutClip(0, 5_000, 10_000)), CutTimeline.removeRange(listOf(CutClip(0, 0, 10_000)), 5_000, 2_000))

    @Test fun removeRange_middleOfOneClip_leavesTwoPieces() =
        assertEquals(listOf(CutClip(0, 0, 2_000), CutClip(0, 5_000, 10_000)), CutTimeline.removeRange(listOf(CutClip(0, 0, 10_000)), 2_000, 5_000))

    @Test fun removeRange_tinyLeftoversAreDropped() =
        assertEquals(listOf(CutClip(0, 5_000, 10_000)), CutTimeline.removeRange(listOf(CutClip(0, 0, 10_000)), 50, 5_000))

    @Test fun removeRange_tooShort_doesNothing() {
        val clips = listOf(CutClip(0, 0, 10_000))
        assertEquals(clips, CutTimeline.removeRange(clips, 5_000, 5_040))
    }

    @Test fun removeAndMove() {
        val clips = listOf(CutClip(0, 0, 1_000), CutClip(0, 1_000, 2_000), CutClip(1, 0, 4_000))
        assertEquals(listOf(CutClip(0, 0, 1_000), CutClip(1, 0, 4_000)), CutTimeline.remove(clips, 1))
        assertEquals(listOf(CutClip(1, 0, 4_000), CutClip(0, 0, 1_000), CutClip(0, 1_000, 2_000)), CutTimeline.move(clips, 2, 0))
        assertEquals(clips, CutTimeline.move(clips, 0, 9))
        assertEquals(clips, CutTimeline.remove(clips, 7))
    }

    @Test fun outputSize_followsFirstClipsSource_evenDims() {
        assertEquals(1920 to 1080, CutOutput.size(listOf(a, b), listOf(CutClip(0, 0, 1_000), CutClip(1, 0, 1_000))))
        assertEquals(1080 to 1920, CutOutput.size(listOf(a, b), listOf(CutClip(1, 0, 1_000), CutClip(0, 0, 1_000))))
        assertEquals(1280 to 720, CutOutput.size(listOf(a.copy(width = 1281, height = 721)), listOf(CutClip(0, 0, 1_000))))
    }

    @Test fun outputSize_capsVeryLargeVideos() =
        assertEquals(3840 to 2160, CutOutput.size(listOf(a.copy(width = 7680, height = 4320)), listOf(CutClip(0, 0, 1_000))))

    @Test fun outputSize_safeModeShortSide720() =
        assertEquals(1280 to 720, CutOutput.size(listOf(a), listOf(CutClip(0, 0, 1_000)), safe = true))

    @Test fun outputSize_unknownSize_usesFallback() =
        assertEquals(1280 to 720, CutOutput.size(listOf(a.copy(width = 0, height = 0)), listOf(CutClip(0, 0, 1_000))))

    @Test fun jobRoundTripsAsJson() {
        val job = CutJob(listOf(a, b), listOf(CutClip(0, 0, 1_000)), CutSave.EACH, "a.mp4")
        assertEquals(job, CutJob.decode(job.encode()))
    }
}
