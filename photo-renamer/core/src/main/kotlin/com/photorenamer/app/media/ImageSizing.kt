package com.photorenamer.app.media

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * AI에 보낼 이미지의 크기 계획. 먼저 전체를 [width]×[height]로 줄이고, 그 안에서 crop 영역만 남긴다.
 */
data class SizePlan(
    val width: Int,
    val height: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val cropWidth: Int,
    val cropHeight: Int,
) {
    val cropped: Boolean get() = cropWidth != width || cropHeight != height
}

object ImageSizing {
    /** 이보다 길쭉한 이미지는 잘라서 보낸다. */
    const val MAX_ASPECT = 3

    /**
     * 긴 변이 [maxSide]를 넘지 않게 줄인다(작은 이미지는 키우지 않는다).
     * 스크롤 캡처처럼 3:1보다 길쭉한 이미지는 통째로 줄이면 글자를 읽을 수 없으므로,
     * 세로로 긴 것은 위쪽, 가로로 긴 것은 가운데의 3:1 구간만 남긴다.
     */
    fun plan(width: Int, height: Int, maxSide: Int): SizePlan {
        val w = max(1, width)
        val h = max(1, height)
        val shortSide = min(w, h).toLong()
        val longSide = max(w, h).toLong()
        val keptLong = min(longSide, shortSide * MAX_ASPECT)
        val scale = min(1.0, maxSide.toDouble() / keptLong)
        val scaledW = max(1, (w * scale).roundToInt())
        val scaledH = max(1, (h * scale).roundToInt())
        val kept = max(1, (keptLong * scale).roundToInt())
        return if (h >= w) {
            SizePlan(scaledW, scaledH, 0, 0, scaledW, min(scaledH, kept))
        } else {
            val cropW = min(scaledW, kept)
            SizePlan(scaledW, scaledH, (scaledW - cropW) / 2, 0, cropW, scaledH)
        }
    }
}
