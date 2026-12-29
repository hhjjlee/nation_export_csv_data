package com.subtitlemaker.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class WavTest {
    @Test fun wav_headerFields() {
        val b = Wav.wrap(ShortArray(16_000))
        assertEquals("RIFF", String(b, 0, 4))
        assertEquals("WAVE", String(b, 8, 4))
        assertEquals(44 + 32_000, b.size)
        assertEquals(16_000, ByteBuffer.wrap(b, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(32_000, ByteBuffer.wrap(b, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }
}
