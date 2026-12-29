package com.subtitlemaker.app.gif

import com.subtitlemaker.app.model.Segment
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** GIF로 만들 구간·장 수·크기를 정한다. */
object GifPlan {
    /** 한 번에 만들 수 있는 가장 긴 길이. */
    const val MAX_MS = 15_000L
    const val MIN_MS = 300L

    /** 지금 위치에 대사가 없을 때 잡아 주는 길이. */
    const val DEFAULT_MS = 3_000L
    val WIDTHS = listOf(320, 480, 640)
    val FPS_CHOICES = listOf(8, 10, 15)

    /** [startMs]부터 [endMs] 앞까지 1초에 [fps]장. 구간이 비어도 한 장은 만든다. */
    fun frameCount(startMs: Long, endMs: Long, fps: Int): Int =
        (((endMs - startMs).coerceAtLeast(0) * fps + 999) / 1000).toInt().coerceAtLeast(1)

    /** 장면을 읽을 시각들. */
    fun frameTimesMs(startMs: Long, endMs: Long, fps: Int): List<Long> =
        List(frameCount(startMs, endMs, fps)) { i -> startMs + (i * 1000.0 / fps).roundToLong() }

    /**
     * 장마다 보여 줄 시간(1/100초, GIF의 단위). 15fps처럼 딱 나눠지지 않으면 7·6·7로 나눠 전체 길이가 맞게 한다.
     * 2 미만은 많은 프로그램이 느리게 재생해서 2로 올린다.
     */
    fun delaysCs(count: Int, fps: Int): List<Int> {
        var before = 0
        return List(count) { i ->
            val end = ((i + 1) * 100.0 / fps).roundToInt()
            (end - before).coerceAtLeast(2).also { before = end }
        }
    }

    /** 영상 비율 그대로 폭 [targetWidth]로 줄인 크기. 원본보다 키우지 않는다. 영상 크기를 모르면 16:9로 본다. */
    fun size(videoWidth: Int, videoHeight: Int, targetWidth: Int): Pair<Int, Int> {
        if (videoWidth <= 0 || videoHeight <= 0) return targetWidth to (targetWidth * 9f / 16f).roundToInt()
        val w = min(videoWidth, targetWidth)
        return w to (videoHeight.toFloat() * w / videoWidth).roundToInt().coerceAtLeast(1)
    }

    /** 구간을 영상 안, [MIN_MS]~[MAX_MS] 길이로 맞춘다. [durationMs]가 0 이하면 영상 길이를 모르는 것으로 본다. */
    fun clamp(startMs: Long, endMs: Long, durationMs: Long): Pair<Long, Long> {
        var start = max(0, startMs)
        if (durationMs > 0) start = min(start, max(0, durationMs - MIN_MS))
        var end = min(max(endMs, start + MIN_MS), start + MAX_MS)
        if (durationMs > 0) end = min(end, durationMs)
        return start to end
    }

    /**
     * 시작을 [newStartMs]로 옮긴다. 끝까지의 길이가 [MIN_MS]~[MAX_MS] 안이면 끝은 그대로 두고,
     * 아니면(끝을 지나쳤거나 너무 멀면) 지금 길이를 그대로 들고 옮긴다.
     */
    fun moveStart(startMs: Long, endMs: Long, newStartMs: Long, durationMs: Long): Pair<Long, Long> {
        val keepEnd = endMs - newStartMs in MIN_MS..MAX_MS
        return clamp(newStartMs, if (keepEnd) endMs else newStartMs + (endMs - startMs), durationMs)
    }

    /** 끝을 [newEndMs]로 옮긴다. 시작부터의 길이가 [MIN_MS]~[MAX_MS] 안이면 시작은 그대로 두고, 아니면 지금 길이를 들고 옮긴다. */
    fun moveEnd(startMs: Long, endMs: Long, newEndMs: Long, durationMs: Long): Pair<Long, Long> {
        val end = if (durationMs > 0) min(newEndMs, durationMs) else newEndMs
        val keepStart = end - startMs in MIN_MS..MAX_MS
        return clamp(if (keepStart) startMs else max(0, end - (endMs - startMs)), end, durationMs)
    }

    /** [startMs]부터 [lengthMs] 동안. 영상 끝에 걸리면 끝에서 거꾸로 잡는다. */
    fun withLength(startMs: Long, lengthMs: Long, durationMs: Long): Pair<Long, Long> {
        val length = lengthMs.coerceIn(MIN_MS, MAX_MS)
        var start = max(0, startMs)
        if (durationMs in 1 until start + length) start = max(0, durationMs - length)
        return clamp(start, start + length, durationMs)
    }

    /** 처음 잡아 주는 구간: 지금 나오는 대사 한 줄, 없으면 지금 위치부터 [DEFAULT_MS](영상 끝에 걸리면 끝에서 거꾸로). */
    fun defaultRange(line: Segment?, positionMs: Long, durationMs: Long): Pair<Long, Long> {
        if (line != null) return clamp(line.startMs, line.endMs, durationMs)
        var start = max(0, positionMs)
        var end = start + DEFAULT_MS
        if (durationMs in 1 until end) {
            end = durationMs
            start = max(0, end - DEFAULT_MS)
        }
        return start to end
    }
}
