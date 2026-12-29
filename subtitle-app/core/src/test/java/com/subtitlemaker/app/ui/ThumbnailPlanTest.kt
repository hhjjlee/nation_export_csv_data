package com.subtitlemaker.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbnailPlanTest {
    @Test fun sources_preferCopy_thenOriginal_thenBurned() {
        assertEquals(
            listOf("/data/v/1.mp4", "content://media/1", "content://media/9"),
            ThumbnailPlan.sources("/data/v/1.mp4", true, "content://media/1", false, "content://media/9"),
        )
        // 사본 파일이 지워졌으면 건너뛴다.
        assertEquals(
            listOf("content://media/1"),
            ThumbnailPlan.sources("/data/v/1.mp4", false, "content://media/1", false, null),
        )
    }

    @Test fun sources_fallBackToBurned_whenNoCopyAndOriginalDeleted() {
        assertEquals(listOf("content://media/9"), ThumbnailPlan.sources(null, false, "content://media/1", true, "content://media/9"))
    }

    @Test fun sources_nothing_isEmpty() {
        assertEquals(emptyList<String>(), ThumbnailPlan.sources(null, false, "content://media/1", true, null))
        assertEquals(emptyList<String>(), ThumbnailPlan.sources(null, false, "", false, ""))
    }

    @Test fun coverTime() {
        assertEquals(10_000L, ThumbnailPlan.coverTimeMs(100_000))
        assertEquals(1_000L, ThumbnailPlan.coverTimeMs(0))
    }

    @Test fun strip() {
        assertEquals(listOf(5_000L, 15_000L, 25_000L, 35_000L, 45_000L, 55_000L, 65_000L, 75_000L), ThumbnailPlan.stripTimesMs(80_000, 8))
        assertEquals(emptyList<Long>(), ThumbnailPlan.stripTimesMs(0, 8))
    }
}
