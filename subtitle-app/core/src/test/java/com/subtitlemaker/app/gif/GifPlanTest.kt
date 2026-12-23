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

    @Test fun moveStart_keepsEndWhenTheLengthStillFits() =
        assertEquals(6_000L to 9_000L, GifPlan.moveStart(5_000, 9_000, 6_000, 60_000))

    @Test fun moveStart_pastTheEnd_keepsTheLength() =
        assertEquals(12_000L to 16_000L, GifPlan.moveStart(5_000, 9_000, 12_000, 60_000))

    @Test fun moveStart_farBeforeTheEnd_keepsTheLength() =
        assertEquals(1_000L to 4_000L, GifPlan.moveStart(40_000, 43_000, 1_000, 60_000))

    @Test fun moveStart_atTheVideoEnd_staysInside() =
        assertEquals(60_000L - GifPlan.MIN_MS to 60_000L, GifPlan.moveStart(5_000, 9_000, 59_900, 60_000))

    @Test fun moveEnd_keepsStartWhenTheLengthStillFits() =
        assertEquals(5_000L to 8_000L, GifPlan.moveEnd(5_000, 9_000, 8_000, 60_000))

    @Test fun moveEnd_beforeTheStart_keepsTheLengthEndingThere() =
        assertEquals(16_000L to 20_000L, GifPlan.moveEnd(30_000, 34_000, 20_000, 60_000))

    @Test fun moveEnd_farAfterTheStart_keepsTheLengthEndingThere() =
        assertEquals(36_000L to 40_000L, GifPlan.moveEnd(5_000, 9_000, 40_000, 60_000))

    @Test fun moveEnd_nearTheBeginning_startsAtZero() =
        assertEquals(0L to 3_000L, GifPlan.moveEnd(5_000, 9_000, 3_000, 60_000))

    @Test fun moveEnd_atTheVeryBeginning_getsMinimumLength() =
        assertEquals(0L to GifPlan.MIN_MS, GifPlan.moveEnd(5_000, 9_000, 100, 60_000))

    @Test fun moveEnd_pastTheVideoEnd_stopsAtTheVideoEnd() =
        assertEquals(58_000L to 60_000L, GifPlan.moveEnd(58_000, 59_000, 70_000, 60_000))

    @Test fun withLength_setsTheEndFromTheStart() =
        assertEquals(5_000L to 10_000L, GifPlan.withLength(5_000, 5_000, 60_000))

    @Test fun withLength_nearTheVideoEnd_movesTheStartBack() =
        assertEquals(50_000L to 60_000L, GifPlan.withLength(57_000, 10_000, 60_000))

    @Test fun withLength_longerThanTheVideo_isTheWholeVideo() =
        assertEquals(0L to 4_000L, GifPlan.withLength(1_000, 10_000, 4_000))

    @Test fun withLength_isLimited() =
        assertEquals(5_000L to 5_000L + GifPlan.MAX_MS, GifPlan.withLength(5_000, 99_000, 600_000))
}
