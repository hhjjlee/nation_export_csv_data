package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SegmentEditsTest {
    @Test fun shiftAll_clampsAtZero() {
        val r = SegmentEdits.shiftAll(listOf(Segment(0, 300, 900, "a")), -500)
        assertEquals(0, r[0].startMs)
        assertEquals(400, r[0].endMs)
    }

    @Test fun delete_reindexes() {
        val r = SegmentEdits.delete(listOf(Segment(0, 0, 1, "a"), Segment(1, 2, 3, "b"), Segment(2, 4, 5, "c")), 1)
        assertEquals(listOf(0, 1), r.map { it.index })
        assertEquals("c", r[1].source)
    }

    @Test fun update_rejectsEndBeforeStart() {
        val r = SegmentEdits.update(listOf(Segment(0, 1000, 2000, "a")), 0, endMs = 500)
        assertEquals(2000, r[0].endMs)
    }

    @Test fun update_changesText() {
        val r = SegmentEdits.update(listOf(Segment(0, 1000, 2000, "a", "가")), 0, korean = "나")
        assertEquals("나", r[0].korean)
    }
}
