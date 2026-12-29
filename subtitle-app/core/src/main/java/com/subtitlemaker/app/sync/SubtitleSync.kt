package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment
import kotlin.math.abs

/** 자동 싱크 맞추기 결과. [changed]는 시작 시각이 바뀐 줄 수, [averageMs]·[maxMs]는 그 줄들이 옮겨진 거리. */
data class SyncResult(val segments: List<Segment>, val changed: Int, val averageMs: Long, val maxMs: Long)

/**
 * 자막 시간을 영상의 말소리에 다시 맞춘다. 받아쓰기 엔진(특히 Gemini)은 글은 잘 받아 적어도 시간은 대충 찍을 때가 있다:
 * 전체가 일정하게 밀리거나, 뒤로 갈수록 조금씩 밀리거나, 초 단위로만 찍히는 식이다. 그래서 세 단계로 고친다.
 *
 * 1. 전체: 모든 줄을 똑같이 옮겼을 때 말소리와 가장 잘 겹치는 거리를 찾는다(±5초).
 * 2. 구간: 줄마다 앞뒤 네 줄과 함께 다시 본다(±3초). 일부 구간만 밀린 경우를 잡는다.
 * 3. 줄: 가까이(0.5초 안)에 말이 시작하는 곳이 있으면 거기에 붙인다.
 *
 * 무엇이 말인지는 소리 크기로만 짐작하므로(음악·효과음도 "소리"다), 근거가 약하면 옮기지 않는 쪽을 택한다. 기준값은
 * 가상의 영상 수천 편으로 "잘못 옮기는 일이 거의 없는" 쪽에 맞춘 것이다. 글과 줄 번호, 줄이 떠 있는 길이는 바꾸지 않는다.
 */
object SubtitleSync {
    private const val STEP = 20L

    /** 줄의 시작이 말의 시작과 이만큼 안에 있으면 "맞았다"고 쳐 준다(가까울수록 높게). */
    private const val ONSET_NEAR = 400L

    /** 시작이 딱 맞은 줄 하나를, 말소리와 겹친 시간 몇 ms로 칠지. */
    private const val ONSET_BONUS = 600L

    private const val GLOBAL_RANGE = 5000L
    private const val GLOBAL_MIN_LINES = 8
    private const val GLOBAL_GAIN = 0.10
    private const val GLOBAL_COVER = 0.6
    private const val GLOBAL_ONSET = 0.25

    private const val LOCAL_RANGE = 3000L
    private const val LOCAL_NEIGHBOURS = 4
    private const val LOCAL_SPAN = 60_000L
    private const val LOCAL_MIN_LINES = 5
    private const val LOCAL_GAIN = 0.12
    private const val LOCAL_COVER = 0.6
    private const val LOCAL_ONSET = 0.4
    private const val MEDIAN_RADIUS = 2

    private const val SNAP = 500L

    /** 자막은 말이 시작하기 조금 전에 뜨는 편이 읽기 좋다. */
    private const val LEAD = 40L

    /** 이보다 조금 옮기는 것은 눈에 띄지 않으니 건드리지 않는다. */
    private const val MIN_CHANGE = 60L

    fun align(segments: List<Segment>, speech: SpeechActivity): SyncResult {
        val untouched = SyncResult(segments, 0, 0, 0)
        val n = segments.size
        if (n == 0 || speech.speechMs == 0L) return untouched
        // 시간순으로 놓고 계산한 뒤, 받은 순서 그대로 돌려준다.
        val order = segments.indices.sortedBy { segments[it].startMs }
        val starts = LongArray(n) { segments[order[it]].startMs }
        val ends = LongArray(n) { segments[order[it]].endMs }
        val lengths = LongArray(n) { (ends[it] - starts[it]).coerceAtLeast(0) }

        val global = globalOffset(starts, ends, lengths, speech)
        val local = localOffsets(starts, ends, lengths, speech, global)
        val delta = LongArray(n)
        var lastOnset = Long.MIN_VALUE
        for (i in 0 until n) {
            val offset = global + local[i]
            val t = starts[i] + offset
            val onset = if (speech.isSpeechAt(t)) {
                speech.onsetAtOrBefore(t)?.takeIf { t - it <= SNAP }
            } else {
                speech.onsetAfter(t)?.takeIf { it - t <= SNAP }
            }
            // 한 번 말이 시작하는 곳에는 한 줄만 붙인다.
            if (onset != null && onset != lastOnset) {
                delta[i] = onset - LEAD - starts[i]
                lastOnset = onset
            } else {
                delta[i] = offset
            }
            if (abs(delta[i]) < MIN_CHANGE) delta[i] = 0
        }

        val newStarts = LongArray(n) { (starts[it] + delta[it]).coerceAtLeast(0) }
        for (i in 1 until n) {
            // 순서는 그대로 둔다(원래 같은 시각에 시작하던 줄들은 같아도 된다).
            val gap = if (starts[i] > starts[i - 1]) 1 else 0
            if (newStarts[i] < newStarts[i - 1] + gap) newStarts[i] = newStarts[i - 1] + gap
        }
        val newEnds = LongArray(n) { newStarts[it] + lengths[it] }
        for (i in 0 until n - 1) {
            // 원래 겹치지 않던 줄은 옮긴 뒤에도 겹치지 않게 앞줄의 끝을 줄인다.
            if (newEnds[i] > newStarts[i + 1] && ends[i] <= starts[i + 1] + 1) newEnds[i] = maxOf(newStarts[i] + 1, newStarts[i + 1])
        }

        var changed = 0
        var total = 0L
        var max = 0L
        val out = segments.toMutableList()
        for (i in 0 until n) {
            val moved = abs(newStarts[i] - starts[i])
            if (moved > 0) {
                changed++
                total += moved
                max = maxOf(max, moved)
            }
            if (newStarts[i] != starts[i] || newEnds[i] != ends[i]) out[order[i]] = segments[order[i]].copy(startMs = newStarts[i], endMs = newEnds[i])
        }
        return if (changed == 0) untouched else SyncResult(out, changed, total / changed, max)
    }

    /** 모든 줄을 똑같이 옮길 거리. 뚜렷하게 나아지지 않으면 0. */
    private fun globalOffset(starts: LongArray, ends: LongArray, lengths: LongArray, speech: SpeechActivity): Long {
        val n = starts.size
        if (n < GLOBAL_MIN_LINES) return 0
        val steps = (2 * GLOBAL_RANGE / STEP).toInt() + 1
        val cover = LongArray(steps)
        val close = LongArray(steps)
        for (k in 0 until steps) {
            val d = -GLOBAL_RANGE + k * STEP
            for (i in 0 until n) {
                cover[k] += speech.coveredMs(starts[i] + d, ends[i] + d)
                close[k] += speech.onsetCloseness(starts[i] + d, ONSET_NEAR)
            }
        }
        val best = pick(cover, close, steps / 2, n, lengths.sum(), GLOBAL_GAIN, GLOBAL_COVER, GLOBAL_ONSET) ?: return 0
        return -GLOBAL_RANGE + best * STEP
    }

    /** 줄마다 [global]에 더 얹을 거리. 앞뒤 줄과 함께 봐서 뚜렷할 때만 0이 아니다. */
    private fun localOffsets(starts: LongArray, ends: LongArray, lengths: LongArray, speech: SpeechActivity, global: Long): LongArray {
        val n = starts.size
        val steps = (2 * LOCAL_RANGE / STEP).toInt() + 1
        val first = global - LOCAL_RANGE
        val cover = Array(n) { i -> IntArray(steps) { k -> speech.coveredMs(starts[i] + first + k * STEP, ends[i] + first + k * STEP).toInt() } }
        val close = Array(n) { i -> ShortArray(steps) { k -> speech.onsetCloseness(starts[i] + first + k * STEP, ONSET_NEAR).toShort() } }
        val raw = LongArray(n)
        val groupCover = LongArray(steps)
        val groupClose = LongArray(steps)
        for (i in 0 until n) {
            var lo = maxOf(0, i - LOCAL_NEIGHBOURS)
            var hi = minOf(n, i + LOCAL_NEIGHBOURS + 1)
            while (lo < i && starts[i] - starts[lo] > LOCAL_SPAN) lo++
            while (hi - 1 > i && starts[hi - 1] - starts[i] > LOCAL_SPAN) hi--
            if (hi - lo < LOCAL_MIN_LINES) continue
            groupCover.fill(0)
            groupClose.fill(0)
            var spoken = 0L
            for (j in lo until hi) {
                spoken += lengths[j]
                for (k in 0 until steps) {
                    groupCover[k] += cover[j][k]
                    groupClose[k] += close[j][k]
                }
            }
            val best = pick(groupCover, groupClose, steps / 2, hi - lo, spoken, LOCAL_GAIN, LOCAL_COVER, LOCAL_ONSET) ?: continue
            raw[i] = -LOCAL_RANGE + best * STEP
        }
        // 한 줄만 튀는 값은 이웃의 가운데 값으로 누른다.
        return LongArray(n) { i ->
            val window = raw.copyOfRange(maxOf(0, i - MEDIAN_RADIUS), minOf(n, i + MEDIAN_RADIUS + 1)).apply { sort() }
            val mid = window.size / 2
            if (window.size % 2 == 1) window[mid] else (window[mid - 1] + window[mid]) / 2
        }
    }

    /**
     * 옮길 거리의 후보(칸)마다 [cover](말소리와 겹친 시간의 합)와 [close](줄의 시작이 말의 시작에 가까운 정도의 합)가 있을 때,
     * 점수가 가장 높은 칸을 고른다. 같은 점수가 여럿이면 지금 위치([zero])에 가장 가까운 칸이다. 지금보다 뚜렷하게 낫고
     * ([gain]), 줄의 대부분이 말소리 위에 놓이고([coverShare]), 말의 시작과 맞는 줄이 충분해야([onsetShare]) 믿는다.
     * 그렇지 않으면 null. [lines]는 줄 수, [spokenMs]는 그 줄들이 떠 있는 시간의 합.
     */
    private fun pick(cover: LongArray, close: LongArray, zero: Int, lines: Int, spokenMs: Long, gain: Double, coverShare: Double, onsetShare: Double): Int? {
        // 정수로만 셈한다(시작이 딱 맞은 줄 하나 = 겹친 시간 ONSET_BONUS ms): 같은 점수인지가 반올림에 흔들리지 않는다.
        fun score(k: Int) = cover[k] * ONSET_NEAR + ONSET_BONUS * close[k]
        var top = Long.MIN_VALUE
        for (k in cover.indices) top = maxOf(top, score(k))
        var best = zero
        var distance = Int.MAX_VALUE
        for (k in cover.indices) {
            if (score(k) == top && abs(k - zero) < distance) {
                best = k
                distance = abs(k - zero)
            }
        }
        val better = (score(best) - score(zero)).toDouble() / ONSET_NEAR
        val convincing = better >= gain * spokenMs && cover[best] >= coverShare * spokenMs && close[best] >= onsetShare * lines * ONSET_NEAR
        return best.takeIf { convincing && it != zero }
    }
}
