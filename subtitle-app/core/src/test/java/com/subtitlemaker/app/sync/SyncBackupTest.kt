package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncBackupTest {
    private val original = listOf(Segment(0, 1000, 2000, "a", "가"), Segment(1, 3000, 4000, "b", "나"), Segment(2, 5000, 6000, "c", "다"))

    @Test fun restore_putsTheTimesBack() {
        val backup = SyncBackup.of(original)
        val moved = SegmentEdits.shiftAll(original, 700)
        assertEquals(original, SyncBackup.restore(moved, backup))
    }

    @Test fun restore_keepsTextEditedAfterwards() {
        val backup = SyncBackup.of(original)
        val edited = SegmentEdits.update(SegmentEdits.shiftAll(original, 700), 1, source = "B", korean = "고친 글")
        val r = SyncBackup.restore(edited, backup)
        assertEquals(listOf(3000L, 4000L), listOf(r[1].startMs, r[1].endMs))
        assertEquals("B", r[1].source)
        assertEquals("고친 글", r[1].korean)
    }

    @Test fun restore_leavesLinesItDoesNotKnowAlone() {
        val backup = SyncBackup.of(original.take(2))
        val moved = SegmentEdits.shiftAll(original, 700)
        assertEquals(moved[2], SyncBackup.restore(moved, backup)[2])
    }

    @Test fun afterDelete_followsTheRenumbering() {
        val backup = SyncBackup.of(original)
        val moved = SegmentEdits.shiftAll(original, 700)
        val afterDelete = SegmentEdits.delete(moved, 1)
        val r = SyncBackup.restore(afterDelete, SyncBackup.afterDelete(backup, moved, 1))
        assertEquals(listOf(Segment(0, 1000, 2000, "a", "가"), Segment(1, 5000, 6000, "c", "다")), r)
    }

    @Test fun afterDelete_ofAnUnknownLine_changesNothing() {
        val backup = SyncBackup.of(original)
        assertEquals(backup, SyncBackup.afterDelete(backup, original, 9))
    }

    @Test fun text_roundTrip() {
        val backup = SyncBackup.of(original)
        assertEquals(backup, SyncBackup.decode(SyncBackup.encode(backup)))
    }

    @Test fun decode_skipsBrokenLines() {
        val r = SyncBackup.decode("0\t1000\t2000\nnonsense\n2\t5000\n3\t7000\t8000\n")
        assertEquals(listOf(SyncBackup.TimeStamp(0, 1000, 2000), SyncBackup.TimeStamp(3, 7000, 8000)), r)
        assertTrue(SyncBackup.decode("").isEmpty())
    }
}
