package com.subtitlemaker.app.sync

import kotlin.math.ceil
import kotlin.math.roundToInt

/** 20ms 칸마다 "말소리(또는 다른 큰 소리)가 있다/없다". 시각은 모두 영상 시작 기준 밀리초. */
class SpeechActivity(speech: BooleanArray) {
    private val speech = speech.copyOf()

    /** covered[i] = 앞의 i칸 가운데 소리가 있는 칸 수. */
    private val covered = IntArray(speech.size + 1).also { c -> for (i in speech.indices) c[i + 1] = c[i] + if (speech[i]) 1 else 0 }

    /** 소리가 시작하는 시각들(오름차순). */
    val onsetsMs: LongArray = speech.indices.filter { speech[it] && (it == 0 || !speech[it - 1]) }.map { it.toLong() * FRAME }.toLongArray()

    val frameCount: Int get() = speech.size
    val speechMs: Long get() = covered[speech.size].toLong() * FRAME

    fun isSpeechAt(ms: Long): Boolean {
        val f = Math.floorDiv(ms, FRAME)
        return f >= 0 && f < speech.size && speech[f.toInt()]
    }

    /** [fromMs, toMs) 가운데 소리가 있는 시간. 녹음 밖은 0으로 친다. */
    fun coveredMs(fromMs: Long, toMs: Long): Long {
        val a = frameOf(fromMs)
        val b = frameOf(toMs)
        return if (b <= a) 0 else (covered[b] - covered[a]).toLong() * FRAME
    }

    /** [ms] 이전(같은 시각 포함)의 마지막 시작점. */
    fun onsetAtOrBefore(ms: Long): Long? = onsetsMs.getOrNull(firstAfter(ms) - 1)

    /** [ms]보다 뒤의 첫 시작점. */
    fun onsetAfter(ms: Long): Long? = onsetsMs.getOrNull(firstAfter(ms))

    /** [ms]가 가장 가까운 시작점과 얼마나 가까운지: 딱 맞으면 [widthMs], 1ms 멀어질 때마다 1씩 줄어 [widthMs] 밖은 0. */
    fun onsetCloseness(ms: Long, widthMs: Long): Long {
        val i = firstAfter(ms)
        val before = onsetsMs.getOrNull(i - 1)?.let { ms - it } ?: Long.MAX_VALUE
        val after = onsetsMs.getOrNull(i)?.let { it - ms } ?: Long.MAX_VALUE
        return (widthMs - minOf(before, after)).coerceAtLeast(0)
    }

    /** [onsetCloseness]를 0~1로 본 것. */
    fun onsetScore(ms: Long, widthMs: Long): Double = onsetCloseness(ms, widthMs).toDouble() / widthMs

    private fun frameOf(ms: Long): Int = Math.floorDiv(ms, FRAME).coerceIn(0L, speech.size.toLong()).toInt()

    /** [ms]보다 큰 첫 시작점의 위치(없으면 개수). */
    private fun firstAfter(ms: Long): Int {
        var lo = 0
        var hi = onsetsMs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (onsetsMs[mid] <= ms) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        private const val FRAME = SpeechEnvelope.FRAME_MS.toLong()

        /** 주변 소리의 바닥과 꼭대기를 다시 재는 간격(1초)과, 그때 돌아보는 범위(앞뒤 15초). */
        private const val BLOCK = 50
        private const val REACH = 750

        /** 한쪽만 볼 때 이보다 짧으면(5초) 그쪽은 믿지 않는다(영상의 맨 앞·맨 끝). */
        private const val MIN_SIDE = 250

        /** 바닥과 꼭대기가 8dB도 차이 나지 않으면 그 근처에는 말소리가 없다고 본다. */
        private const val MIN_RANGE = 16
        private const val MIN_RISE = 12
        private const val MAX_RISE = 30
        private const val RISE = 0.35

        /** 이보다 짧은 쉼(200ms)은 말하는 중으로, 이보다 짧은 소리(100ms)는 잡음으로 본다. */
        private const val BRIDGE = 10
        private const val MIN_RUN = 5

        /**
         * 소리 크기에서 말소리 구간을 찾는다. 기준은 영상 전체가 아니라 그 근처의 소리로 정한다(조용한 실내와 시끄러운
         * 거리가 한 영상에 섞여 있어도 되게). 바닥은 "앞 15초"와 "뒤 15초" 가운데 더 시끄러운 쪽을 따른다: 조용한 곳에서
         * 시끄러운 곳으로 넘어간 직후를 통째로 말소리로 잡지 않기 위해서다.
         */
        fun detect(envelope: SpeechEnvelope): SpeechActivity {
            val n = envelope.frameCount
            val raw = BooleanArray(n)
            val histogram = IntArray(256)
            var from = 0
            while (from < n) {
                val to = minOf(n, from + BLOCK)
                val start = maxOf(0, from - REACH)
                val end = minOf(n, to + REACH)
                val around = fill(histogram, envelope, start, end)
                val peak = percentile(histogram, around, 0.995)
                var floor = -1
                if (to - start >= MIN_SIDE) floor = maxOf(floor, percentile(histogram, fill(histogram, envelope, start, to), 0.10))
                if (end - from >= MIN_SIDE) floor = maxOf(floor, percentile(histogram, fill(histogram, envelope, from, end), 0.10))
                if (floor < 0) floor = percentile(histogram, fill(histogram, envelope, start, end), 0.10)
                val range = peak - floor
                if (range >= MIN_RANGE) {
                    val threshold = floor + (RISE * range).roundToInt().coerceIn(MIN_RISE, MAX_RISE)
                    for (i in from until to) raw[i] = envelope.level(i) > threshold
                }
                from = to
            }
            return SpeechActivity(smooth(raw))
        }

        private fun fill(histogram: IntArray, envelope: SpeechEnvelope, from: Int, to: Int): Int {
            histogram.fill(0)
            for (i in from until to) histogram[envelope.level(i)]++
            return to - from
        }

        /** 크기순으로 줄 세웠을 때 [q] 지점의 값. */
        private fun percentile(histogram: IntArray, count: Int, q: Double): Int {
            val rank = ceil(q * count).toInt().coerceIn(1, maxOf(1, count))
            var seen = 0
            for (level in histogram.indices) {
                seen += histogram[level]
                if (seen >= rank) return level
            }
            return histogram.size - 1
        }

        private fun smooth(raw: BooleanArray): BooleanArray {
            val s = raw.copyOf()
            val n = s.size
            var i = 0
            while (i < n) {
                if (s[i]) {
                    i++
                    continue
                }
                var j = i
                while (j < n && !s[j]) j++
                if (i > 0 && j < n && j - i <= BRIDGE) s.fill(true, i, j)
                i = j
            }
            i = 0
            while (i < n) {
                if (!s[i]) {
                    i++
                    continue
                }
                var j = i
                while (j < n && s[j]) j++
                if (j - i < MIN_RUN) s.fill(false, i, j)
                i = j
            }
            return s
        }
    }
}
