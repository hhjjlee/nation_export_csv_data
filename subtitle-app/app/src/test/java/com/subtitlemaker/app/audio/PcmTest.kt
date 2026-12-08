package com.subtitlemaker.app.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PcmTest {
    @Test fun downmix_averagesChannels() =
        assertArrayEquals(shortArrayOf(150, -50), Pcm.downmixToMono(shortArrayOf(100, 200, -100, 0), 2))

    @Test fun downmix_monoUnchanged() =
        assertArrayEquals(shortArrayOf(1, 2, 3), Pcm.downmixToMono(shortArrayOf(1, 2, 3), 1))

    @Test fun floatToShort_clamps() =
        assertArrayEquals(shortArrayOf(32767, -32767, 0), Pcm.floatToShort(floatArrayOf(1.5f, -1.0f, 0f)))
}
