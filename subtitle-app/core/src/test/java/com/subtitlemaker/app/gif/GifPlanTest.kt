package com.subtitlemaker.app.gif

import com.subtitlemaker.app.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class GifPlanTest {
    @Test fun frameTimes_stepByFps() =
        assertEquals(listOf(1000L, 1100L, 1200L, 1300L, 1400L, 1500L, 1600L, 1700L, 1800L, 1900L), GifPlan.frameTimesMs(1000, 2000, 10))

    @Test fun frameTimes_roundToNearestMillisecond() =
        assertEquals(listOf(0L, 67L, 133L), GifPlan.frameTimesMs(0, 200, 15))

    @Test fun frameTimes_alwaysAtLeastOne() = assertEquals(listOf(500L), GifPlan.frameTimesMs(500, 500, 10))

    @Test fun delays_areEvenAtTenFps() = assertEquals(listOf(10, 10, 10, 10), GifPlan.delaysCs(4, 10))

    @Test fun delays_spreadRoundingSoTotalTimeIsRight() {
        // 15fps는 한 장에 6.67(1/100초): 7·6·7로 나눠 3장이 정확히 0.2초가 되게 한다.
        assertEquals(listOf(7, 6, 7), GifPlan.delaysCs(3, 15))
        assertEquals(200, GifPlan.delaysCs(30, 15).sum())
    }

    @Test fun delays_neverBelowTwo() {
        // 많은 브라우저·갤러리가 2 미만을 느리게(10으로) 재생한다.
        assertEquals(listOf(2, 2, 2), GifPlan.delaysCs(3, 100))
    }

    @Test fun size_keepsAspectRatio() = assertEquals(480 to 270, GifPlan.size(1920, 1080, 480))

    @Test fun size_neverEnlarges() = assertEquals(320 to 240, GifPlan.size(320, 240, 480))

    @Test fun size_portraitVideo() = assertEquals(480 to 853, GifPlan.size(1080, 1920, 480))

    @Test fun size_unknownVideoSize_assumesWide() = assertEquals(480 to 270, GifPlan.size(0, 0, 480))

    private fun line(start: Long, end: Long) = Segment(0, start, end, "a", "가")

    @Test fun defaultRange_isTheCurrentLine() =
        assertEquals(5_000L to 7_400L, GifPlan.defaultRange(line(5_000, 7_400), 6_000, 60_000))

    @Test fun defaultRange_withoutLine_isThreeSecondsFromHere() =
        assertEquals(6_000L to 9_000L, GifPlan.defaultRange(null, 6_000, 60_000))

    @Test fun defaultRange_nearTheEnd_staysInsideTheVideo() =
        assertEquals(7_000L to 10_000L, GifPlan.defaultRange(null, 9_500, 10_000))

    @Test fun defaultRange_veryShortVideo_isWholeVideo() =
        assertEquals(0L to 1_200L, GifPlan.defaultRange(null, 400, 1_200))

    @Test fun defaultRange_longLine_isCutToTheLimit() =
        assertEquals(5_000L to 5_000L + GifPlan.MAX_MS, GifPlan.defaultRange(line(5_000, 90_000), 6_000, 100_000))

    @Test fun defaultRange_unknownDuration_isNotLimitedByIt() =
        assertEquals(6_000L to 9_000L, GifPlan.defaultRange(null, 6_000, 0))

    @Test fun clamp_keepsRangeInsideVideoAndLimit() {
        assertEquals(0L to 5_000L, GifPlan.clamp(-300, 5_000, 60_000))
        assertEquals(58_000L to 60_000L, GifPlan.clamp(58_000, 70_000, 60_000))
        assertEquals(1_000L to 1_000L + GifPlan.MAX_MS, GifPlan.clamp(1_000, 50_000, 60_000))
    }

    @Test fun clamp_endBeforeStart_getsMinimumLength() =
        assertEquals(4_000L to 4_000L + GifPlan.MIN_MS, GifPlan.clamp(4_000, 3_000, 60_000))

    @Test fun clamp_startAtVeryEnd_movesBackToFitMinimumLength() =
        assertEquals(60_000L - GifPlan.MIN_MS to 60_000L, GifPlan.clamp(60_000, 60_000, 60_000))

    @Test fun frameCount_matchesFrameTimes() {
        assertEquals(30, GifPlan.frameCount(0, 3_000, 10))
        assertEquals(GifPlan.frameTimesMs(200, 3_333, 15).size, GifPlan.frameCount(200, 3_333, 15))
    }
}
