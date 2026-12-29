package com.subtitlemaker.app.audio

/** 받아쓰기 엔진이 모두 쓰는 표준 형식: 16kHz, mono, 16비트. */
const val TARGET_RATE = 16_000

object Pcm {
    fun downmixToMono(interleaved: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return interleaved.copyOf()
        val frames = interleaved.size / channels
        return ShortArray(frames) { f ->
            var sum = 0
            for (c in 0 until channels) sum += interleaved[f * channels + c]
            (sum / channels).toShort()
        }
    }

    fun floatToShort(f: FloatArray): ShortArray =
        ShortArray(f.size) { (f[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }

    fun shortToFloat(s: ShortArray): FloatArray = FloatArray(s.size) { s[it] / 32768f }
}
