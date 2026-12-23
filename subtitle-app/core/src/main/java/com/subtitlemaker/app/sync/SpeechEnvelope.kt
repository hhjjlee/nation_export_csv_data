package com.subtitlemaker.app.sync

import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.audio.TARGET_RATE
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * 소리 크기의 흐름: 20ms마다 한 값(0.5dB 단위, 0~255). 말소리가 어디서 시작하고 끝나는지 찾는 데 쓴다.
 * 낮은 웅웅거림(바람·에어컨·차 소리)은 말소리와 상관없이 크기만 키우므로, 약 200Hz 아래는 줄인 뒤에 잰다.
 * 2시간짜리가 360KB라, 소리(PCM)를 지운 뒤에도 작업마다 남겨 둘 수 있다.
 */
class SpeechEnvelope private constructor(private val levels: ByteArray) {
    val frameCount: Int get() = levels.size
    val durationMs: Long get() = levels.size.toLong() * FRAME_MS

    fun level(frame: Int): Int = levels[frame].toInt() and 0xFF

    fun toBytes(): ByteArray = levels.copyOf()

    companion object {
        const val FRAME_MS = 20
        private const val FRAME_SAMPLES = TARGET_RATE * FRAME_MS / 1000

        /** 1차 고역 통과(약 200Hz) 계수: RC / (RC + 1/16000). */
        private const val HIGH_PASS = 0.9272

        fun fromBytes(bytes: ByteArray) = SpeechEnvelope(bytes.copyOf())

        /**
         * [pcm]을 [blockFrames]칸씩 읽어 가며 잰다(긴 소리도 메모리에 한꺼번에 올리지 않는다). 끝의 20ms가 안 되는
         * 조각은 버린다. [onProgress]는 0~1.
         */
        fun of(pcm: PcmSource, blockFrames: Int = 500, onProgress: (Float) -> Unit = {}): SpeechEnvelope {
            val frames = (pcm.sampleCount / FRAME_SAMPLES).toInt()
            val levels = ByteArray(frames)
            var previousIn = 0.0
            var previousOut = 0.0
            var done = 0
            while (done < frames) {
                val block = pcm.read(done.toLong() * FRAME_SAMPLES, minOf(blockFrames, frames - done) * FRAME_SAMPLES)
                val got = block.size / FRAME_SAMPLES
                if (got == 0) break
                for (f in 0 until got) {
                    var energy = 0.0
                    val base = f * FRAME_SAMPLES
                    for (k in 0 until FRAME_SAMPLES) {
                        val x = block[base + k].toDouble()
                        val y = HIGH_PASS * (previousOut + x - previousIn)
                        previousIn = x
                        previousOut = y
                        energy += y * y
                    }
                    val decibels = 10.0 * log10(energy / FRAME_SAMPLES + 1.0)
                    levels[done + f] = (2.0 * decibels).roundToInt().coerceIn(0, 255).toByte()
                }
                done += got
                onProgress(done.toFloat() / frames)
            }
            return SpeechEnvelope(if (done == frames) levels else levels.copyOf(done))
        }
    }
}
