package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TapSeekTest {
    @Test fun consecutiveTaps_accumulate() {
        val t = TapSeek()
        assertEquals(10_000L, t.onTap(true, 0))
        assertEquals(20_000L, t.onTap(true, 300))
        assertEquals(30_000L, t.onTap(true, 600))
    }

    @Test fun pauseLongerThanWindow_restarts() {
        val t = TapSeek()
        assertEquals(10_000L, t.onTap(true, 0))
        assertEquals(10_000L, t.onTap(true, 1000))
    }

    @Test fun directionChange_restarts() {
        val t = TapSeek()
        t.onTap(true, 0)
        assertEquals(-10_000L, t.onTap(false, 200))
    }

    @Test fun clamp_staysInsideVideo() {
        assertEquals(0L, TapSeek.clamp(5_000, -10_000, 100_000))
        assertEquals(100_000L, TapSeek.clamp(95_000, 10_000, 100_000))
        assertEquals(15_000L, TapSeek.clamp(5_000, 10_000, 0))
    }
}
