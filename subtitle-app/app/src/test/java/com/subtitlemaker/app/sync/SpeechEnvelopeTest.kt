package com.subtitlemaker.app.sync

import com.subtitlemaker.app.audio.ArrayPcmSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechEnvelopeTest {
    private fun tone(hz: Double, amplitude: Double, samples: Int) =
        ShortArray(samples) { (amplitude * sin(2 * PI * hz * it / 16_000.0)).toInt().toShort() }

    private fun envelope(samples: ShortArray, blockFrames: Int = 500) = SpeechEnvelope.of(ArrayPcmSource(samples), blockFrames)

    @Test fun oneLevelPerTwentyMilliseconds() {
        val e = envelope(ShortArray(16_000))
        assertEquals(50, e.frameCount)
        assertEquals(1000, e.durationMs)
    }

    @Test fun silence_isLevelZero() {
        val e = envelope(ShortArray(3200))
        assertTrue((0 until e.frameCount).all { e.level(it) == 0 })
    }

    @Test fun hundredTimesLouder_isFortyDecibelsHigher() {
        val quiet = envelope(tone(1000.0, 100.0, 16_000))
        val loud = envelope(tone(1000.0, 10_000.0, 16_000))
        // 한 단계가 0.5dB: 40dB 차이는 80단계.
        assertTrue(abs((loud.level(25) - quiet.level(25)) - 80) <= 2)
    }

    @Test fun lowHum_isMuchQuieterThanTheSpeechBand() {
        val hum = envelope(tone(50.0, 10_000.0, 16_000))
        val voice = envelope(tone(1000.0, 10_000.0, 16_000))
        assertTrue("hum ${hum.level(25)} voice ${voice.level(25)}", voice.level(25) - hum.level(25) >= 20)
    }

    @Test fun trailingPartialFrame_isDropped() {
        assertEquals(2, envelope(ShortArray(800)).frameCount)
        assertEquals(0, envelope(ShortArray(319)).frameCount)
    }

    @Test fun readingInSmallBlocks_givesTheSameLevels() {
        val samples = tone(700.0, 4000.0, 16_000) + tone(180.0, 9000.0, 8_000) + ShortArray(4_000)
        assertArrayEquals(envelope(samples).toBytes(), envelope(samples, blockFrames = 7).toBytes())
    }

    @Test fun bytes_roundTrip() {
        val e = envelope(tone(1000.0, 5000.0, 6400))
        val back = SpeechEnvelope.fromBytes(e.toBytes())
        assertEquals(e.frameCount, back.frameCount)
        assertEquals((0 until e.frameCount).map(e::level), (0 until back.frameCount).map(back::level))
    }

    @Test fun progress_risesToOne() {
        val seen = ArrayList<Float>()
        SpeechEnvelope.of(ArrayPcmSource(ShortArray(16_000)), blockFrames = 10) { seen += it }
        assertEquals(5, seen.size)
        assertEquals(seen.sorted(), seen)
        assertEquals(1f, seen.last(), 0.0001f)
    }
}
