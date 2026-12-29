package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.displayText
import java.util.Locale

/** 영상 위에 [startMs]부터 [endMs]까지 얹을 자막 그림 하나. [text]가 null이면 빈(투명) 그림. */
data class OverlayEntry(val text: String?, val startMs: Long, val endMs: Long)

/**
 * 자막 줄들을 "언제부터 언제까지 어떤 그림을 보일지"의 빈틈 없는 시간표로 바꾼다. 0초부터 시작하고, 자막이 없는 구간은
 * 빈 그림이다. 어느 시각에 보일 자막은 휴대폰 앱과 같은 규칙([SubtitleLookup])으로 고른다.
 */
object OverlayPlan {
    fun of(segments: List<Segment>, mode: SubtitleMode): List<OverlayEntry> {
        val valid = segments.filter { it.endMs > it.startMs && it.displayText(mode).isNotBlank() }.sortedBy { it.startMs }
        if (valid.isEmpty()) return emptyList()
        val points = (listOf(0L) + valid.flatMap { listOf(it.startMs.coerceAtLeast(0), it.endMs) }).filter { it >= 0 }.distinct().sorted()
        val out = mutableListOf<OverlayEntry>()
        for ((a, b) in points.zipWithNext()) {
            val text = SubtitleLookup.at(valid, a)?.displayText(mode)?.trim()?.takeIf { it.isNotEmpty() }
            val prev = out.lastOrNull()
            if (prev != null && prev.text == text) out[out.lastIndex] = prev.copy(endMs = b) else out += OverlayEntry(text, a, b)
        }
        return out
    }

    /**
     * ffmpeg concat 목록. 그림 파일은 목록과 같은 폴더에 두고 이름만 적는다: 사용자 이름이 한글인 Windows 경로도
     * 따옴표·역슬래시 문제 없이 넘어간다. concat은 마지막 항목의 길이를 쓰지 않으므로 마지막에 빈 그림을 한 번 더 적는다.
     */
    fun concatScript(items: List<Pair<String, Long>>): String = buildString {
        append("ffconcat version 1.0\n")
        for ((name, ms) in items) {
            append("file '").append(name).append("'\n")
            append("duration ").append(String.format(Locale.ROOT, "%.3f", ms / 1000.0)).append('\n')
        }
        append("file '").append(BLANK).append("'\n")
    }

    const val BLANK = "blank.png"
}
