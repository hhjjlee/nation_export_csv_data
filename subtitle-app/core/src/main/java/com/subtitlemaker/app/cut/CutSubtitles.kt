package com.subtitlemaker.app.cut

import com.subtitlemaker.app.model.Segment
import kotlinx.serialization.Serializable

/** 자막 한 줄. 시간은 [source]번 동영상(원본) 위의 시각이라 조각을 자르고 옮겨도 대사와 함께 다닌다. */
@Serializable
data class CutSubtitle(val source: Int, val startMs: Long, val endMs: Long, val text: String)

object CutSubtitles {
    /** 이보다 짧게 남은 자막 자투리는 버린다. */
    const val MIN_LINE_MS = 200L

    /** 결과 동영상 위의 자막 한 줄. [index]: 결과에서의 순번. */
    data class Line(val index: Int, val startMs: Long, val endMs: Long, val text: String)

    /** 결과 위의 한 줄과 그 줄을 만든 저장된 자막(고치거나 지울 때 쓴다). */
    data class Placed(val line: Line, val sub: CutSubtitle)

    /** 조각을 이어 놓은 결과 위에 자막을 놓는다. 잘려 나간 대사는 빠지고, 조각 경계에 걸치면 잘린다. */
    fun onTimeline(clips: List<CutClip>, subs: List<CutSubtitle>): List<Line> = placed(clips, subs).map { it.line }

    fun placed(clips: List<CutClip>, subs: List<CutSubtitle>): List<Placed> {
        val out = mutableListOf<Placed>()
        val bySource = subs.filter { it.text.isNotBlank() }.groupBy { it.source }.mapValues { (_, l) -> l.sortedBy { it.startMs } }
        var offset = 0L
        for (c in clips) {
            bySource[c.source].orEmpty().forEach { s ->
                if (s.endMs <= c.startMs || s.startMs >= c.endMs) return@forEach
                val from = maxOf(s.startMs, c.startMs)
                val to = minOf(s.endMs, c.endMs)
                if (to - from >= MIN_LINE_MS) out += Placed(Line(0, offset + from - c.startMs, offset + to - c.startMs, s.text), s)
            }
            offset += c.lengthMs
        }
        return out.sortedBy { it.line.startMs }.mapIndexed { i, p -> p.copy(line = p.line.copy(index = i)) }
    }

    /** 결과 위의 [globalStart]~[globalEnd]를 원본 동영상 시각으로. 시작이 든 조각 안으로 자른다. 너무 짧으면 null. */
    fun toSource(clips: List<CutClip>, globalStart: Long, globalEnd: Long, text: String): CutSubtitle? {
        val spot = CutTimeline.locate(clips, globalStart) ?: return null
        val c = clips[spot.index]
        val clipStart = CutTimeline.startOf(clips, spot.index)
        val from = c.startMs + spot.offsetMs
        val to = (c.startMs + (globalEnd - clipStart)).coerceAtMost(c.endMs)
        if (to - from < MIN_LINE_MS) return null
        return CutSubtitle(c.source, from, to, text)
    }

    /** 자막 입히기·SRT 저장용(결과 동영상 시각). 글은 [Segment.source]에 둔다. */
    fun segments(clips: List<CutClip>, subs: List<CutSubtitle>): List<Segment> =
        onTimeline(clips, subs).map { Segment(it.index, it.startMs, it.endMs, it.text) }

    /** [source]번 동영상의 자막을 받아쓰기 결과 [fresh]로 바꾼다(번역이 있으면 번역, 없으면 원문). */
    fun replaceSource(
        subs: List<CutSubtitle>,
        source: Int,
        fresh: List<Segment>,
        textOf: (Segment) -> String = { s -> s.korean?.takeIf { it.isNotBlank() } ?: s.source },
    ): List<CutSubtitle> =
        subs.filter { it.source != source } +
            fresh.mapNotNull { s ->
                val text = textOf(s).trim()
                if (text.isEmpty() || s.endMs <= s.startMs) null else CutSubtitle(source, s.startMs, s.endMs, text)
            }
}
