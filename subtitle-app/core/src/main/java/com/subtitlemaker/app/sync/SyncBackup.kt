package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment

/** 싱크를 맞추기 전의 줄별 시간. "되돌리기"는 시간만 되돌리고, 그 뒤에 고친 글은 그대로 둔다. */
object SyncBackup {
    data class TimeStamp(val index: Int, val startMs: Long, val endMs: Long)

    fun of(segments: List<Segment>): List<TimeStamp> = segments.map { TimeStamp(it.index, it.startMs, it.endMs) }

    fun restore(segments: List<Segment>, backup: List<TimeStamp>): List<Segment> {
        val byIndex = backup.associateBy { it.index }
        return segments.map { seg -> byIndex[seg.index]?.let { seg.copy(startMs = it.startMs, endMs = it.endMs) } ?: seg }
    }

    /**
     * [before]에서 [index] 줄을 지우면 남은 줄의 번호가 다시 매겨진다([com.subtitlemaker.app.model.SegmentEdits.delete]).
     * 백업도 같은 번호를 따라가게 고친다.
     */
    fun afterDelete(backup: List<TimeStamp>, before: List<Segment>, index: Int): List<TimeStamp> {
        if (before.none { it.index == index }) return backup
        val renumbered = before.filter { it.index != index }.mapIndexed { i, seg -> seg.index to i }.toMap()
        return backup.mapNotNull { stamp -> renumbered[stamp.index]?.let { stamp.copy(index = it) } }
    }

    fun encode(backup: List<TimeStamp>): String = backup.joinToString("") { "${it.index}\t${it.startMs}\t${it.endMs}\n" }

    /** 읽을 수 없는 줄은 건너뛴다. */
    fun decode(text: String): List<TimeStamp> = text.lineSequence().mapNotNull { line ->
        val cells = line.split('\t')
        if (cells.size != 3) return@mapNotNull null
        TimeStamp(cells[0].toIntOrNull() ?: return@mapNotNull null, cells[1].toLongOrNull() ?: return@mapNotNull null, cells[2].toLongOrNull() ?: return@mapNotNull null)
    }.toList()
}
