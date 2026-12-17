package com.subtitlemaker.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3가 디코드한 소리를 16kHz mono 16비트로 바꿔 [sink]에 넘기고, 바꾼 소리를 다음 단계로도 넘긴다.
 * Transformer의 오디오 효과로 끼워 넣어 PCM을 받아 적는 데 쓴다. 인코더는 늘 16kHz 모노만 받는다
 * (5.1채널 등을 못 받는 인코더에서도 실패하지 않고, 인코딩 일도 준다).
 */
@UnstableApi
class PcmTeeAudioProcessor(private val sink: (ShortArray) -> Unit) : BaseAudioProcessor() {
    @Volatile private var resampler: StreamingResampler? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val e = inputAudioFormat.encoding
        if (e != C.ENCODING_PCM_16BIT && e != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return AudioProcessor.AudioFormat(TARGET_RATE, 1, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining()
        if (n == 0) return
        val format = inputAudioFormat
        val data = inputBuffer.slice().order(ByteOrder.nativeOrder())
        val interleaved = if (format.encoding == C.ENCODING_PCM_FLOAT) {
            Pcm.floatToShort(FloatArray(n / 4).also { data.asFloatBuffer().get(it) })
        } else {
            ShortArray(n / 2).also { data.asShortBuffer().get(it) }
        }
        val r = resampler ?: StreamingResampler(format.sampleRate, TARGET_RATE).also { resampler = it }
        val mono = r.process(Pcm.downmixToMono(interleaved, format.channelCount))
        inputBuffer.position(inputBuffer.limit())
        sink(mono)
        val out = replaceOutputBuffer(mono.size * 2)
        out.asShortBuffer().put(mono)
        out.position(mono.size * 2).flip()
    }

    override fun onQueueEndOfStream() = finish()

    // 형식이 바뀔 수 있는 시점: 남은 샘플을 넘기고 다음 입력 때 새 리샘플러를 만든다.
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) = finish()

    override fun onReset() = finish()

    /** 리샘플러에 남은 샘플을 마저 넘긴다. 여러 번 불러도 된다. */
    fun finish() {
        resampler?.let { sink(it.flush()) }
        resampler = null
    }
}
