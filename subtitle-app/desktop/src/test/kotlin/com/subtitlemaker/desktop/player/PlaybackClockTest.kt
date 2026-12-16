package com.subtitlemaker.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackClockTest {
    private var nanos = 0L
    private val clock = PlaybackClock { nanos }

    @Test
    fun whileAudioPlays_usesTheAudioPosition() {
        assertEquals(0L, clock.now(0))
        assertEquals(500L, clock.now(500))
        assertEquals(1000L, clock.now(1000))
    }

    @Test
    fun afterAudioEnds_keepsMovingByWallClock_soVideoReachesTheEnd() {
        // 소리는 1초에서 끝났는데 영상은 더 길다. 소리 위치는 1000에 멈춰 있어도 시계는 계속 흘러야 한다.
        clock.now(1000)
        clock.audioEnded(1000)
        nanos += 2_000_000_000 // 2초 경과
        assertEquals(3000L, clock.now(1000))
        nanos += 1_000_000_000 // 1초 더
        assertEquals(4000L, clock.now(1000))
    }

    @Test
    fun audioEnded_isLatchedOnce_laterCallsDoNotResetTheBase() {
        clock.now(1000)
        clock.audioEnded(1000)
        nanos += 1_000_000_000
        assertEquals(2000L, clock.now(1000))
        // 다시 끝났다고 알려도(스레드가 늦게 한 번 더 불러도) 기준점이 바뀌지 않는다.
        clock.audioEnded(1000)
        nanos += 1_000_000_000
        assertEquals(3000L, clock.now(1000))
    }
}
