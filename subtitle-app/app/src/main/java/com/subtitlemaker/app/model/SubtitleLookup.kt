package com.subtitlemaker.app.model

object SubtitleLookup {
    /** [sorted]는 startMs 오름차순. timeMs가 [start, end) 안에 드는 자막을 찾는다. */
    fun at(sorted: List<Segment>, timeMs: Long): Segment? {
        var lo = 0
        var hi = sorted.size - 1
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].startMs <= timeMs) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate < 0) return null
        val seg = sorted[candidate]
        return if (timeMs < seg.endMs) seg else null
    }
}
