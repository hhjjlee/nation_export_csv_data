package com.subtitlemaker.app.srt

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.displayText

object Srt {
    fun timestamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val h = t / 3_600_000
        val m = t / 60_000 % 60
        val s = t / 1000 % 60
        val milli = t % 1000
        return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
    }

    fun format(segments: List<Segment>, mode: SubtitleMode): String = buildString {
        segments.forEachIndexed { i, seg ->
            append(i + 1).append('\n')
            append(timestamp(seg.startMs)).append(" --> ").append(timestamp(seg.endMs)).append('\n')
            append(seg.displayText(mode)).append("\n\n")
        }
    }
}
