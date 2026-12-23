package com.subtitlemaker.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmTeeAudioProcessorTest {
    private fun start(rate: Int, channels: Int, encoding: Int, sink: (ShortArray) -> Unit) =
        PcmTeeAudioProcessor(sink).apply {
            configure(AudioProcessor.AudioFormat(rate, channels, encoding))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    // Media3가 디코드한 48kHz 스테레오를 16kHz 모노로 바꿔 받아 적고, 바꾼 소리를 다음 단계(인코더)로 넘긴다.
    // 인코더가 늘 16kHz 모노만 받게 해 5.1채널 등에서 실패하지 않게 하고 일도 줄인다.
    @Test fun stereo48k_isCapturedAsMono16k_andPassedOnConverted() {
        val got = ArrayList<Short>()
        val p = start(48000, 2, C.ENCODING_PCM_16BIT) { s -> s.forEach { got += it } }
        val frames = 4800
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { input.putShort(1000); input.putShort(3000) }
        input.flip()
        val outFormat = p.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertEquals(TARGET_RATE, outFormat.sampleRate)
        assertEquals(1, outFormat.channelCount)
        assertEquals(C.ENCODING_PCM_16BIT, outFormat.encoding)
        p.queueInput(input)
        assertEquals(0, input.remaining())
        val output = p.output.order(ByteOrder.nativeOrder())
        assertEquals(got.size * 2, output.remaining())
        assertTrue(got.isNotEmpty())
        assertEquals(2000.toShort(), output.getShort(0))
        p.finish()
        assertEquals(1600.0, got.size.toDouble(), 2.0)
        assertTrue(got.all { it.toInt() == 2000 })
    }

    @Test fun floatPcm_isConverted() {
        val got = ArrayList<Short>()
        val p = start(TARGET_RATE, 1, C.ENCODING_PCM_FLOAT) { s -> s.forEach { got += it } }
        val input = ByteBuffer.allocateDirect(1600 * 4).order(ByteOrder.nativeOrder())
        repeat(1600) { input.putFloat(0.5f) }
        input.flip()
        p.queueInput(input)
        p.finish()
        assertEquals(1600.0, got.size.toDouble(), 2.0)
        assertTrue(got.toString(), got.all { it in 16380..16386 })
    }
}
