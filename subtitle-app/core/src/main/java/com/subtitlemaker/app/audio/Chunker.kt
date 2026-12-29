package com.subtitlemaker.app.audio

data class ChunkRange(val startSample: Long, val endSample: Long) {
    val startMs: Long get() = startSample * 1000 / TARGET_RATE
    val durationMs: Long get() = (endSample - startSample) * 1000 / TARGET_RATE
    val sampleCount: Int get() = (endSample - startSample).toInt()
}

/**
 * 긴 오디오를 목표 길이 근처의 가장 조용한 20ms 지점에서 나눈다.
 * 같은 입력이면 항상 같은 결과를 낸다(작업을 이어서 처리할 때 다시 계산하기 때문).
 */
object Chunker {
    private const val FRAME_MS = 20

    fun plan(src: PcmSource, targetSec: Int, windowSec: Int, rate: Int = TARGET_RATE): List<ChunkRange> {
        val total = src.sampleCount
        val target = targetSec.toLong() * rate
        val window = windowSec.toLong() * rate
        val frame = rate * FRAME_MS / 1000
        val chunks = mutableListOf<ChunkRange>()
        var cursor = 0L
        while (total - cursor > target + window) {
            val searchStart = cursor + target - window
            val searchLen = (2 * window).toInt()
            val buf = src.read(searchStart, searchLen)
            var bestOffset = 0
            var bestEnergy = Long.MAX_VALUE
            var off = 0
            while (off + frame <= buf.size) {
                var e = 0L
                for (i in off until off + frame) {
                    val v = buf[i].toLong()
                    e += v * v
                }
                if (e < bestEnergy) {
                    bestEnergy = e
                    bestOffset = off
                }
                off += frame
            }
            val cut = searchStart + bestOffset
            chunks += ChunkRange(cursor, cut)
            cursor = cut
        }
        if (total > cursor || chunks.isEmpty()) chunks += ChunkRange(cursor, total)
        return chunks
    }
}
