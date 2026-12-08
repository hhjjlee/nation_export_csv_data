package com.subtitlemaker.app.model

/** 자막 한 줄. 시간은 영상 시작 기준 밀리초. [korean]이 null이면 아직 번역되지 않은 줄이다. */
data class Segment(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val source: String,
    val korean: String? = null,
)

enum class SubtitleMode { KOREAN, DUAL, SOURCE }

fun Segment.displayText(mode: SubtitleMode): String = when (mode) {
    SubtitleMode.KOREAN -> korean ?: source
    SubtitleMode.DUAL -> if (korean == null) source else "$source\n$korean"
    SubtitleMode.SOURCE -> source
}
