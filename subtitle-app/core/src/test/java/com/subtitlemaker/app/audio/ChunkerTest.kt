package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkerTest {
    @Test fun chunker_cutsAtQuietPointNearTarget() {
        val s = ShortArray(16_000 * 25) { i -> if (i in 16_000 * 21 until 16_000 * 21 + 8_000) 0 else 8000 }
        val c = Chunker.plan(ArrayPcmSource(s), targetSec = 20, windowSec = 3)
        assertEquals(2, c.size)
        assertTrue(c[0].endSample in 16_000L * 21..16_000L * 21 + 8_000)
        assertEquals(c[0].endSample, c[1].startSample)
        assertEquals(s.size.toLong(), c[1].endSample)
    }

    @Test fun chunker_shortAudio_singleChunk() =
        assertEquals(listOf(ChunkRange(0, 16_000)), Chunker.plan(ArrayPcmSource(ShortArray(16_000)), 180, 20))

    @Test fun chunker_longAudio_coversEverythingContiguously_andIsDeterministic() {
        val s = ShortArray(16_000 * 100) { i -> ((i * 7919) % 2000 - 1000).toShort() }
        val a = Chunker.plan(ArrayPcmSource(s), targetSec = 20, windowSec = 3)
        assertEquals(a, Chunker.plan(ArrayPcmSource(s), targetSec = 20, windowSec = 3))
        assertEquals(0L, a.first().startSample)
        assertEquals(s.size.toLong(), a.last().endSample)
        a.zipWithNext().forEach { (x, y) -> assertEquals(x.endSample, y.startSample) }
        a.dropLast(1).forEach { assertTrue(it.durationMs in 17_000..23_000) }
    }

    @Test fun chunkRange_ms() {
        val r = ChunkRange(16_000, 48_000)
        assertEquals(1000L, r.startMs)
        assertEquals(2000L, r.durationMs)
    }
}
