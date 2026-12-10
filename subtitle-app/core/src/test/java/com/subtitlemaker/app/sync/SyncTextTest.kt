package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTextTest {
    @Test fun seconds_showsOneDecimal() {
        assertEquals("1.5초", SyncText.seconds(1500))
        assertEquals("0.3초", SyncText.seconds(340))
        assertEquals("12.0초", SyncText.seconds(12_000))
        assertEquals("0.1초", SyncText.seconds(20))
    }

    @Test fun delta_saysWhichWay() {
        assertEquals("1.5초 늦게", SyncText.delta(1500))
        assertEquals("0.3초 빠르게", SyncText.delta(-300))
        assertEquals("그대로", SyncText.delta(0))
    }

    @Test fun summary_ofAChange_saysHowManyLinesAndHowFar() {
        val s = SyncText.summary(SyncResult(listOf(Segment(0, 0, 1, "a")), changed = 37, averageMs = 420, maxMs = 1300))
        assertEquals("자막 37줄의 시간을 말소리에 맞췄어요 (평균 0.4초, 가장 많이 1.3초). 마음에 안 들면 ‘되돌리기’를 누르세요.", s)
    }

    @Test fun summary_ofNoChange_pointsToTheManualWay() {
        val s = SyncText.summary(SyncResult(emptyList(), changed = 0, averageMs = 0, maxMs = 0))
        assertTrue(s, s.startsWith("자동으로 고칠 곳을 찾지 못했어요."))
        assertTrue(s, s.contains("직접"))
    }
}
