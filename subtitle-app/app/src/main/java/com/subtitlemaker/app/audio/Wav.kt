package com.subtitlemaker.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    /** 16비트 mono PCM을 44바이트 헤더가 붙은 WAV 바이트로 감싼다. */
    fun wrap(pcm: ShortArray, sampleRate: Int = TARGET_RATE): ByteArray {
        val dataBytes = pcm.size * 2
        val b = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        b.putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(dataBytes)
        pcm.forEach { b.putShort(it) }
        return b.array()
    }
}
