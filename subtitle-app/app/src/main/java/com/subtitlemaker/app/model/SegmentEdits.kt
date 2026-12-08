package com.subtitlemaker.app.model

/** 편집기에서 쓰는 순수 편집 연산. 항상 새 리스트를 돌려준다. */
object SegmentEdits {
    fun shiftAll(s: List<Segment>, deltaMs: Long): List<Segment> = s.map {
        val start = (it.startMs + deltaMs).coerceAtLeast(0)
        val end = (it.endMs + deltaMs).coerceAtLeast(start)
        it.copy(startMs = start, endMs = end)
    }

    fun update(
        s: List<Segment>,
        index: Int,
        startMs: Long? = null,
        endMs: Long? = null,
        source: String? = null,
        korean: String? = null,
    ): List<Segment> = s.map { seg ->
        if (seg.index != index) return@map seg
        val newStart = startMs ?: seg.startMs
        val newEnd = endMs ?: seg.endMs
        val timesValid = newStart >= 0 && newEnd > newStart
        seg.copy(
            startMs = if (timesValid) newStart else seg.startMs,
            endMs = if (timesValid) newEnd else seg.endMs,
            source = source ?: seg.source,
            korean = korean ?: seg.korean,
        )
    }

    fun delete(s: List<Segment>, index: Int): List<Segment> =
        s.filter { it.index != index }.mapIndexed { i, seg -> seg.copy(index = i) }
}
