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

    /**
     * [index] 줄과 그 뒤(시작 시각 기준)의 줄을 모두 [deltaMs]만큼 옮긴다. 앞의 줄은 그대로 두되, 옮긴 줄과 겹치게 되면
     * 끝만 줄인다. 자막이 어느 지점부터 밀려 있을 때 그 지점의 한 줄을 기준으로 뒤쪽을 한꺼번에 맞추는 데 쓴다.
     */
    fun shiftFrom(s: List<Segment>, index: Int, deltaMs: Long): List<Segment> {
        val anchor = s.firstOrNull { it.index == index } ?: return s
        val movedStart = (anchor.startMs + deltaMs).coerceAtLeast(0)
        return s.map { seg ->
            if (seg.startMs >= anchor.startMs) {
                val start = (seg.startMs + deltaMs).coerceAtLeast(0)
                seg.copy(startMs = start, endMs = (seg.endMs + deltaMs).coerceAtLeast(start))
            } else if (seg.endMs > movedStart) {
                seg.copy(endMs = maxOf(seg.startMs + 1, movedStart))
            } else {
                seg
            }
        }
    }

    /** [index] 줄 하나만 [startMs]에 시작하도록 옮긴다. 화면에 떠 있는 길이는 그대로다. */
    fun moveTo(s: List<Segment>, index: Int, startMs: Long): List<Segment> = s.map { seg ->
        if (seg.index != index) return@map seg
        val start = startMs.coerceAtLeast(0)
        seg.copy(startMs = start, endMs = start + (seg.endMs - seg.startMs))
    }
}
