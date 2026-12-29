package com.subtitlemaker.app.audio

/** 16kHz mono 16비트 PCM을 임의 위치에서 읽는다. */
interface PcmSource {
    val sampleCount: Long
    fun read(startSample: Long, count: Int): ShortArray
}

class ArrayPcmSource(val samples: ShortArray) : PcmSource {
    override val sampleCount: Long get() = samples.size.toLong()
    override fun read(startSample: Long, count: Int): ShortArray {
        val from = startSample.toInt().coerceIn(0, samples.size)
        val to = (from + count).coerceAtMost(samples.size)
        return samples.copyOfRange(from, to)
    }
}
