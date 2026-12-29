package com.subtitlemaker.app.audio

/**
 * 선형 보간 리샘플러. 디코더 출력처럼 잘게 들어오는 블록을 이어서 처리한다.
 * 블록 경계에서는 이전 블록의 마지막 샘플을 기억해 보간을 이어 간다.
 */
class StreamingResampler(fromRate: Int, toRate: Int) {
    private val step = fromRate.toDouble() / toRate
    private var pos = 0.0          // 현재 블록 기준 입력 위치. -1 이상 0 미만이면 이전 블록의 마지막 샘플.
    private var prev: Short = 0
    private var hasPrev = false

    fun process(input: ShortArray): ShortArray {
        if (input.isEmpty()) return ShortArray(0)
        val n = input.size
        val out = ArrayList<Short>((n / step).toInt() + 2)
        fun sample(i: Int): Int = if (i < 0) prev.toInt() else input[i].toInt()
        while (true) {
            val idx = Math.floor(pos).toInt()
            if (idx < 0 && !hasPrev) { pos = 0.0; continue }
            if (idx + 1 > n - 1) break
            val frac = pos - idx
            val a = sample(idx)
            val b = sample(idx + 1)
            out.add((a + (b - a) * frac).toInt().toShort())
            pos += step
        }
        pos -= n
        prev = input[n - 1]
        hasPrev = true
        return out.toShortArray()
    }

    /** 마지막 블록 끝에 걸린 샘플 하나를 내보낸다. */
    fun flush(): ShortArray {
        if (hasPrev && pos >= -1.0 && pos < 0.0) {
            pos += step
            return shortArrayOf(prev)
        }
        return ShortArray(0)
    }
}
