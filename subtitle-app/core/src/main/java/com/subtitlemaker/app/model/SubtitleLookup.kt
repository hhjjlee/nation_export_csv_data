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

    /** 다음 대사: 지금보다 0.2초 넘게 뒤에서 시작하는 첫 줄. */
    fun next(sorted: List<Segment>, positionMs: Long): Segment? = sorted.firstOrNull { it.startMs > positionMs + 200 }

    /** 이전 대사: 지금보다 1.5초 넘게 앞에서 시작한 마지막 줄(막 시작한 줄에서 누르면 그 앞 줄로). */
    fun previous(sorted: List<Segment>, positionMs: Long): Segment? = sorted.lastOrNull { it.startMs < positionMs - 1500 }
}
