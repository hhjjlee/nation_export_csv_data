package com.subtitlemaker.app.sync

import com.subtitlemaker.app.data.InMemoryJobStore
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubtitleRetimerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store = InMemoryJobStore()
    private val files by lazy { SyncFiles(File(tmp.root, "sync")) }
    private val original = listOf(Segment(0, 1000, 2000, "a", "가"), Segment(1, 3000, 4000, "b", "나"), Segment(2, 5000, 6000, "c", "다"))

    private suspend fun retimer(): SubtitleRetimer {
        val id = store.create("v.mp4", "content://v")
        store.replaceSegments(id, original)
        return SubtitleRetimer(store, files, id)
    }

    private suspend fun times(r: SubtitleRetimer) = store.segments(r.jobId).map { it.startMs to it.endMs }

    @Test fun shiftAll_movesEveryLine() = runTest {
        val r = retimer()
        assertTrue(r.shiftAll(500))
        assertEquals(listOf(1500L to 2500L, 3500L to 4500L, 5500L to 6500L), times(r))
    }

    @Test fun undo_goesBackToBeforeTheFirstChange() = runTest {
        val r = retimer()
        assertFalse(r.canUndo())
        r.shiftAll(500)
        r.shiftAll(100)
        r.anchor(1, 9000, AnchorScope.FROM_HERE)
        assertTrue(r.canUndo())
        assertTrue(r.undo())
        assertEquals(original, store.segments(r.jobId))
        assertFalse(r.canUndo())
    }

    @Test fun undo_withNothingToUndo_changesNothing() = runTest {
        val r = retimer()
        assertFalse(r.undo())
        assertEquals(original, store.segments(r.jobId))
    }

    @Test fun aChangeThatMovesNothing_leavesNothingToUndo() = runTest {
        val r = retimer()
        assertFalse(r.shiftAll(0))
        assertFalse(r.anchor(1, 3000, AnchorScope.FROM_HERE))
        assertFalse(r.canUndo())
    }

    @Test fun undo_keepsTextEditedSince() = runTest {
        val r = retimer()
        r.shiftAll(500)
        r.edit { SegmentEdits.update(it, 1, source = "B", korean = "고친 글") }
        r.undo()
        assertEquals(Segment(1, 3000, 4000, "B", "고친 글"), store.segments(r.jobId)[1])
    }

    @Test fun edit_aloneLeavesNothingToUndo() = runTest {
        val r = retimer()
        r.edit { SegmentEdits.update(it, 1, korean = "고친 글") }
        assertFalse(r.canUndo())
        assertEquals("고친 글", store.segments(r.jobId)[1].korean)
    }

    @Test fun anchor_fromHere_movesThatLineAndTheLaterOnes() = runTest {
        val r = retimer()
        assertTrue(r.anchor(1, 3700, AnchorScope.FROM_HERE))
        assertEquals(listOf(1000L to 2000L, 3700L to 4700L, 5700L to 6700L), times(r))
    }

    @Test fun anchor_everything_movesAllLinesByTheSameAmount() = runTest {
        val r = retimer()
        assertTrue(r.anchor(1, 2800, AnchorScope.EVERYTHING))
        assertEquals(listOf(800L to 1800L, 2800L to 3800L, 4800L to 5800L), times(r))
    }

    @Test fun anchor_onlyThis_movesOneLine() = runTest {
        val r = retimer()
        assertTrue(r.anchor(1, 3300, AnchorScope.ONLY_THIS))
        assertEquals(listOf(1000L to 2000L, 3300L to 4300L, 5000L to 6000L), times(r))
    }

    @Test fun anchor_ofAnUnknownLine_changesNothing() = runTest {
        val r = retimer()
        assertFalse(r.anchor(9, 3300, AnchorScope.FROM_HERE))
        assertEquals(original, store.segments(r.jobId))
    }

    @Test fun delete_thenUndo_putsTheRemainingLinesBack() = runTest {
        val r = retimer()
        r.shiftAll(500)
        r.delete(1)
        r.undo()
        assertEquals(listOf(Segment(0, 1000, 2000, "a", "가"), Segment(1, 5000, 6000, "c", "다")), store.segments(r.jobId))
    }

    @Test fun delete_withNothingToUndo_justDeletes() = runTest {
        val r = retimer()
        r.delete(0)
        assertEquals(listOf("b", "c"), store.segments(r.jobId).map { it.source })
        assertFalse(r.canUndo())
    }

    @Test fun align_movesLinesOntoTheSpeech_andCanBeUndone() = runTest {
        // 2초 말하고 3초 쉬기를 열 번. 자막은 모두 1.3초 늦다.
        val speech = SpeechActivity(BooleanArray(2700) { f -> (f * 20L - 2000).let { it >= 0 && it % 5000 < 2000 } })
        val late = List(10) { Segment(it, 2000L + it * 5000 + 1300, 4000L + it * 5000 + 1300, "s$it") }
        val id = store.create("v.mp4", "content://v")
        store.replaceSegments(id, late)
        val r = SubtitleRetimer(store, files, id)
        val result = r.align(speech)
        assertEquals(10, result.changed)
        assertEquals(List(10) { 1960L + it * 5000 }, store.segments(id).map { it.startMs })
        r.undo()
        assertEquals(late, store.segments(id))
    }

    @Test fun align_thatFindsNothing_leavesNothingToUndo() = runTest {
        val r = retimer()
        assertEquals(0, r.align(SpeechActivity(BooleanArray(500))).changed)
        assertFalse(r.canUndo())
        assertEquals(original, store.segments(r.jobId))
    }

    @Test fun forget_dropsWhatWasKept() = runTest {
        val r = retimer()
        r.shiftAll(500)
        files.saveEnvelope(r.jobId, SpeechEnvelope.fromBytes(byteArrayOf(1, 2, 3)))
        r.forget()
        assertFalse(r.canUndo())
        assertEquals(null, files.envelope(r.jobId))
    }
}
