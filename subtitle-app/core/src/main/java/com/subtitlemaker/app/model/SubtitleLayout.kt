package com.subtitlemaker.app.model

import kotlin.math.min
import kotlin.math.roundToInt

/** [SubtitleStyle]을 화면·영상 크기에 맞춘 숫자로. 미리보기와 자막 입힌 동영상이 같은 계산을 쓴다. */
object SubtitleLayout {
    /** 글자 크기(px): 짧은 변의 5.5% × 크기 비율, 최소 12. */
    fun textSizePx(style: SubtitleStyle, width: Int, height: Int): Int =
        (min(width, height) * 0.055f * style.sizePercent / 100f).toInt().coerceAtLeast(12)

    /** 한 줄에 넣을 글자 수: 폭의 90%를 글자 크기로 나눈 값, 최소 8. */
    fun maxChars(style: SubtitleStyle, width: Int, height: Int): Int =
        ((width * 0.9f) / textSizePx(style, width, height)).toInt().coerceAtLeast(8)

    /** Compose 정렬용: -1 맨 위 ~ 1 맨 아래. */
    fun verticalBias(style: SubtitleStyle): Float = 2f * style.verticalPercent / 100f - 1f

    /** Media3 화면 좌표(1 위 ~ -1 아래)에서 자막을 둘 자리. */
    fun backgroundAnchorY(style: SubtitleStyle): Float = 1f - 2f * style.verticalPercent / 100f

    /** 그 자리에 자막 상자의 어느 쪽을 맞출지: 아래쪽이면 상자 아래 끝(-1), 위쪽이면 위 끝(1), 가운데면 가운데(0). */
    fun overlayAnchorY(style: SubtitleStyle): Float = when {
        style.verticalPercent > 55 -> -1f
        style.verticalPercent < 45 -> 1f
        else -> 0f
    }

    /**
     * 높이 [frameHeight]인 화면에 높이 [overlayHeight]인 자막 상자를 그릴 때 상자 위 끝의 y(px, 위가 0).
     * 자막 입힌 동영상과 같은 자리([backgroundAnchorY]에 상자의 [overlayAnchorY] 쪽을 맞춘다). 화면 밖으로 나가지 않게 한다.
     */
    fun overlayTopPx(style: SubtitleStyle, frameHeight: Int, overlayHeight: Int): Int {
        val anchorOnFrame = frameHeight / 2f * (1f - backgroundAnchorY(style))
        val anchorInBox = overlayHeight / 2f * (1f - overlayAnchorY(style))
        return (anchorOnFrame - anchorInBox).roundToInt().coerceIn(0, (frameHeight - overlayHeight).coerceAtLeast(0))
    }

    /** 배경의 불투명도(0~255). */
    fun backgroundAlpha(bg: SubtitleBackground): Int = when (bg) {
        SubtitleBackground.NONE -> 0
        SubtitleBackground.TRANSLUCENT -> 0xAA
        SubtitleBackground.SOLID -> 0xEE
    }
}
