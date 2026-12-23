package com.subtitlemaker.app.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegStallTest {
    @Test fun stallsWhenNothingAdvances() {
        val w = FfmpegStall(limitMs = 40_000, startMs = 0)
        assertFalse(w.stalled(39_000))
        // 인코더가 멈추면 ffmpeg는 같은 값만 되풀이해 적는다.
        w.onLine("frame=0", 10_000)
        w.onLine("out_time_us=0", 10_000)
        w.onLine("frame=0", 30_000)
        assertTrue(w.stalled(40_001))
    }

    @Test fun advancingFramesOrTimeResetTheClock() {
        val w = FfmpegStall(limitMs = 40_000, startMs = 0)
        w.onLine("frame=0", 1_000)
        w.onLine("frame=3", 30_000)
        assertFalse(w.stalled(60_000))
        assertTrue(w.stalled(70_001))
        // 소리만 바꿀 때는 frame이 없고 시간만 간다.
        w.onLine("out_time_us=5000000", 70_500)
        assertFalse(w.stalled(100_000))
        w.onLine("speed=1.0x", 105_000)
        w.onLine("out_time_us=5000000", 110_000)
        assertTrue(w.stalled(110_501))
    }

    @Test fun statusText() {
        val s = FfmpegStatus(durationUs = 600_000_000)
        assertNull(s.text())
        s.onLine("fps=3.25")
        s.onLine("out_time_us=60000000")
        s.onLine("speed=0.108x")
        // 남은 540초 ÷ 0.108배 = 5000초 = 1시간 23분
        assertEquals("1초에 3.3장 · 약 1시간 23분 남음", s.text())
        s.onLine("speed=2.0x")
        s.onLine("out_time_us=590000000")
        assertEquals("1초에 3.3장 · 1분 안에 끝나요", s.text())
        s.onLine("speed=N/A")
        assertEquals("1초에 3.3장", s.text())
        val audio = FfmpegStatus(600_000_000)
        audio.onLine("fps=0.00")
        audio.onLine("out_time_us=300000000")
        audio.onLine("speed=30x")
        assertEquals("1분 안에 끝나요", audio.text())
        audio.onLine("speed=1.5x")
        assertEquals("약 3분 남음", audio.text())
    }
}
