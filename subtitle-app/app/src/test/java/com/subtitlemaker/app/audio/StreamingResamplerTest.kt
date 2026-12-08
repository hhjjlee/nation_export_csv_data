package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingResamplerTest {
    @Test fun resampler_48k_to_16k_lengthAndContinuity() {
        val r = StreamingResampler(48_000, 16_000)
        val out = r.process(ShortArray(4800) { 1000 }) + r.process(ShortArray(4800) { 1000 }) + r.flush()
        assertTrue(out.size in 3199..3201)
        assertTrue(out.all { it == 1000.toShort() })
    }

    @Test fun resampler_44100_to_16k_ratio() {
        val r = StreamingResampler(44_100, 16_000)
        var total = 0
        repeat(10) { total += r.process(ShortArray(4410) { 0 }).size }
        total += r.flush().size
        assertTrue("got $total", total in 15_998..16_002)
    }

    @Test fun resampler_interpolatesRamp() {
        // 8k → 16k: 0, 100, 200 → 0, 50, 100, 150, 200 ...
        val r = StreamingResampler(8_000, 16_000)
        val out = r.process(shortArrayOf(0, 100, 200))
        assertEquals(listOf<Short>(0, 50, 100, 150), out.toList())
    }
}
