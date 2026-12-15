package com.photorenamer.app.rename

import com.photorenamer.app.history.RenameRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutcomeTextTest {
    private val renamed1 = RenameOutcome.Renamed("u1", "IMG_1.JPG", "영수증.JPG")
    private val renamed2 = RenameOutcome.Renamed("u2", "IMG_2.JPG", "풍경.JPG")
    private val skipped = RenameOutcome.Skipped("u3", "b.png", "그 사이 다른 곳에서 이름이 바뀌어 그대로 뒀어요.")
    private val missing = RenameOutcome.Failed("u4", "c.jpg", RenameExecutor.MISSING)

    // ── 이름 바꾸기 결과 ──────────────────────────────────────

    @Test fun renameTitle_countsRenamedPhotos() {
        assertEquals("2장의 이름을 바꿨어요.", OutcomeText.renameTitle(listOf(renamed1, skipped, renamed2, missing)))
    }

    @Test fun renameTitle_whenNothingWasRenamed() {
        assertEquals("이름을 바꾼 사진이 없어요.", OutcomeText.renameTitle(listOf(skipped, missing)))
    }

    @Test fun problems_listSkippedAndFailedPhotosWithTheReason() {
        assertEquals(
            listOf("b.png — 그 사이 다른 곳에서 이름이 바뀌어 그대로 뒀어요.", "c.jpg — 파일을 찾을 수 없어요."),
            OutcomeText.problems(listOf(renamed1, skipped, missing)),
        )
    }

    @Test fun problems_emptyWhenEverythingWorked() {
        assertTrue(OutcomeText.problems(listOf(renamed1, renamed2)).isEmpty())
    }

    // ── 되돌리기 결과 ─────────────────────────────────────────

    private val rec1 = RenameRecord(id = 1, batchId = 10, uri = "u1", oldName = "IMG_1.JPG", newName = "영수증.JPG", renamedAt = 10)
    private val rec2 = RenameRecord(id = 2, batchId = 10, uri = "u2", oldName = "IMG_2.JPG", newName = "풍경.JPG", renamedAt = 10)

    @Test fun undo_allRestored() {
        val outcomes = listOf(
            RenameOutcome.Renamed("u2", "풍경.JPG", "IMG_2.JPG"),
            RenameOutcome.Renamed("u1", "영수증.JPG", "IMG_1.JPG"),
        )
        assertEquals("2장을 원래 이름으로 되돌렸어요.", OutcomeText.undo(outcomes, listOf(rec1, rec2)))
    }

    /** 원래 이름을 다른 파일이 쓰고 있어 번호가 붙은 경우는 따로 알린다. */
    @Test fun undo_saysWhenANumberHadToBeAdded() {
        val outcomes = listOf(
            RenameOutcome.Renamed("u2", "풍경.JPG", "IMG_2.JPG"),
            RenameOutcome.Renamed("u1", "영수증.JPG", "IMG_1 (2).JPG"),
        )
        assertEquals(
            "2장을 원래 이름으로 되돌렸어요. 그중 1장은 원래 이름을 다른 파일이 쓰고 있어 번호를 붙였어요.",
            OutcomeText.undo(outcomes, listOf(rec1, rec2)),
        )
    }

    @Test fun undo_reportsMissingAndUntouchedFiles() {
        val outcomes = listOf(
            RenameOutcome.Renamed("u1", "영수증.JPG", "IMG_1.JPG"),
            RenameOutcome.Failed("u2", "풍경.JPG", RenameExecutor.MISSING),
            RenameOutcome.Skipped("u5", "다른이름.jpg", "그 사이 다른 곳에서 이름이 바뀌어 그대로 뒀어요."),
            RenameOutcome.Failed("u6", "x.jpg", "이 사진을 수정할 권한이 없어요."),
        )
        assertEquals(
            "1장을 원래 이름으로 되돌렸어요. 1장은 파일을 찾을 수 없어요. " +
                "1장은 그 뒤에 이름이 또 바뀌어서 그대로 뒀어요. 1장은 되돌리지 못했어요(이 사진을 수정할 권한이 없어요.).",
            OutcomeText.undo(outcomes, listOf(rec1, rec2)),
        )
    }

    @Test fun undo_nothingToDo() {
        assertEquals("되돌릴 것이 없어요.", OutcomeText.undo(emptyList(), emptyList()))
    }


    // ── 사본 저장이 섞인 결과 ─────────────────────────────────

    private val copied = RenameOutcome.Copied("s1", "KakaoTalk_1.jpg", "모임 안내.jpg", "g1")

    @Test fun renameTitle_whenOnlyCopiesWereSaved() {
        assertEquals("2장을 사본으로 저장했어요.", OutcomeText.renameTitle(listOf(copied, copied.copy(uri = "s2"), skipped)))
    }

    @Test fun renameTitle_whenBothHappened_saysEachCount() {
        assertEquals("2장 이름 바꿈, 1장 사본 저장", OutcomeText.renameTitle(listOf(renamed1, copied, renamed2, missing)))
    }

    @Test fun problems_doNotListSavedCopies() {
        assertTrue(OutcomeText.problems(listOf(copied, renamed1)).isEmpty())
    }

    @Test fun renameNote_saysWhereCopiesWent_andThatRenamesCanBeUndone() {
        assertEquals("기록 화면에서 언제든 원래 이름으로 되돌릴 수 있어요.", OutcomeText.renameNote(listOf(renamed1)))
        assertEquals(
            "사본은 갤러리의 '사진 이름 정리' 앨범에 있어요. 넘겨받은 원래 사진은 그대로예요.",
            OutcomeText.renameNote(listOf(copied)),
        )
        assertEquals(
            "이름을 바꾼 사진은 기록 화면에서 되돌릴 수 있어요. 사본은 갤러리의 '사진 이름 정리' 앨범에 있어요.",
            OutcomeText.renameNote(listOf(renamed1, copied)),
        )
        assertEquals("", OutcomeText.renameNote(listOf(skipped)))
    }
}
