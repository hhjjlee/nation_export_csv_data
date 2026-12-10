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

    private val three = listOf(Segment(0, 1000, 2000, "a"), Segment(1, 3000, 4000, "b"), Segment(2, 5000, 6000, "c"))

    @Test fun shiftFrom_movesThatLineAndTheOnesAfterIt() {
        val r = SegmentEdits.shiftFrom(three, 1, 700)
        assertEquals(listOf(1000L to 2000L, 3700L to 4700L, 5700L to 6700L), r.map { it.startMs to it.endMs })
    }

    @Test fun shiftFrom_trimsTheLineBeforeWhenItWouldOverlap() {
        val r = SegmentEdits.shiftFrom(three, 1, -1500)
        assertEquals(listOf(1000L to 1500L, 1500L to 2500L, 3500L to 4500L), r.map { it.startMs to it.endMs })
    }

    @Test fun shiftFrom_neverLeavesAnEarlierLineEmpty() {
        val r = SegmentEdits.shiftFrom(three, 1, -2500)
        assertEquals(1000L to 1001L, r[0].startMs to r[0].endMs)
        assertEquals(500L to 1500L, r[1].startMs to r[1].endMs)
    }

    @Test fun shiftFrom_clampsAtZero() {
        val r = SegmentEdits.shiftFrom(three, 0, -1600)
        assertEquals(listOf(0L to 400L, 1400L to 2400L, 3400L to 4400L), r.map { it.startMs to it.endMs })
    }

    @Test fun shiftFrom_goesByTimeNotByListOrder() {
        val shuffled = listOf(three[2], three[0], three[1])
        val r = SegmentEdits.shiftFrom(shuffled, 1, 700)
        assertEquals(listOf(2, 0, 1), r.map { it.index })
        assertEquals(listOf(5700L, 1000L, 3700L), r.map { it.startMs })
    }

    @Test fun shiftFrom_anUnknownLine_changesNothing() {
        assertEquals(three, SegmentEdits.shiftFrom(three, 9, 700))
    }

    @Test fun moveTo_movesOneLineKeepingItsLength() {
        val r = SegmentEdits.moveTo(three, 1, 3300)
        assertEquals(listOf(1000L to 2000L, 3300L to 4300L, 5000L to 6000L), r.map { it.startMs to it.endMs })
        assertEquals(0L to 1000L, SegmentEdits.moveTo(three, 1, -50)[1].let { it.startMs to it.endMs })
    }
}
