package com.subtitlemaker.app.ui

import com.subtitlemaker.app.gif.GifPlan
import kotlin.math.roundToLong

/** 캡처·GIF·편집 화면에 쓰는 글. */
object ToolText {
    /** 0.1초까지 보이는 시각: 0:54.3, 1:02:54.0. 내림한다(실제보다 뒤의 시각을 보이지 않게). */
    fun clock(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val tenths = t / 100 % 10
        val total = t / 1000
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d.%d".format(h, m, s, tenths) else "%d:%02d.%d".format(m, s, tenths)
    }

    /** 길이: 3초, 2.4초, 1분 15초, 1시간 2분 5초. */
    fun length(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val tenths = (t + 50) / 100
        if (tenths < 600) return if (tenths % 10 == 0L) "${tenths / 10}초" else "${tenths / 10}.${tenths % 10}초"
        val total = (t + 500) / 1000
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return listOfNotNull(
            if (h > 0) "${h}시간" else null,
            if (m > 0) "${m}분" else null,
            if (s > 0) "${s}초" else null,
        ).joinToString(" ")
    }

    /** 파일 크기: 900B, 340KB, 2.1MB, 15MB, 1.5GB. */
    fun bytes(n: Long): String {
        val v = n.coerceAtLeast(0)
        return when {
            v < KB -> "${v}B"
            v < KB * KB -> unit(v / KB.toDouble(), "KB")
            v < KB * KB * KB -> unit(v / (KB * KB).toDouble(), "MB")
            else -> unit(v / (KB * KB * KB).toDouble(), "GB")
        }
    }

    /** 10 미만은 소수 한 자리까지(2.1), 그 이상은 정수로(15). */
    private fun unit(value: Double, name: String): String {
        val tenths = (value * 10).roundToLong()
        return when {
            tenths >= 100 -> "${value.roundToLong()}$name"
            tenths % 10 == 0L -> "${tenths / 10}$name"
            else -> "${tenths / 10}.${tenths % 10}$name"
        }
    }

    /** 캡처 결과. [asked]: 자막을 넣어 달라고 했는지. [drawn]: 실제로 그렸는지(그 순간에 대사가 없으면 못 그린다). */
    fun captureSaved(width: Int, height: Int, asked: Boolean, drawn: Boolean): String =
        "캡처를 저장했어요 · ${width}×$height" + when {
            !asked -> ""
            drawn -> " · 자막 포함"
            else -> " · 이 장면에는 자막이 없어요"
        }

    fun gifSaved(width: Int, height: Int, frames: Int, bytes: Long): String =
        "GIF를 저장했어요 · ${width}×$height · ${frames}장 · ${bytes(bytes)}"

    /** 만들 GIF: 길이 · 장 수 · 크기. */
    fun gifPlan(startMs: Long, endMs: Long, fps: Int, width: Int, height: Int): String =
        "${length(endMs - startMs)} · ${GifPlan.frameCount(startMs, endMs, fps)}장 · ${width}×$height"

    /** 편집 결과: 크기(알 때만) · 길이. */
    fun editResult(size: Pair<Int, Int>?, lengthMs: Long): String =
        listOfNotNull(size?.let { "${it.first}×${it.second}" }, length(lengthMs)).joinToString(" · ")

    private const val KB = 1024L
}
