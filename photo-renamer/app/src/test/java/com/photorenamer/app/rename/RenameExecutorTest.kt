package com.photorenamer.app.rename

import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.rename.RenameOutcome.Failed
import com.photorenamer.app.rename.RenameOutcome.Renamed
import com.photorenamer.app.rename.RenameOutcome.Skipped
import com.photorenamer.app.testing.FakeHistoryStore
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.photo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenameExecutorTest {
    private val p1 = photo("u1", "IMG_1.jpg")
    private val p2 = photo("u2", "IMG_2.jpg")
    private val history = FakeHistoryStore()

    private fun executor(media: FakeMediaGateway, now: Long = 1_000L) = RenameExecutor(media, history) { now }

    // ── 이름 바꾸기 ────────────────────────────────────────────

    @Test fun rename_changesNamesAndRecordsEachOne() = runTest {
        val media = FakeMediaGateway(listOf(p1, p2))

        val out = executor(media, now = 7_000L).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증_2026-12-10.jpg"), PlannedRename("u2", "IMG_2.jpg", "일출_2026-12-11.jpg")),
        )

        assertEquals(
            listOf(Renamed("u1", "IMG_1.jpg", "영수증_2026-12-10.jpg"), Renamed("u2", "IMG_2.jpg", "일출_2026-12-11.jpg")),
            out,
        )
        assertEquals("영수증_2026-12-10.jpg", media.photos["u1"]!!.name)
        assertEquals("일출_2026-12-11.jpg", media.photos["u2"]!!.name)
        assertEquals(
            listOf(
                RenameRecord(1, 7_000L, "u1", "IMG_1.jpg", "영수증_2026-12-10.jpg", 7_000L, RecordState.RENAMED),
                RenameRecord(2, 7_000L, "u2", "IMG_2.jpg", "일출_2026-12-11.jpg", 7_000L, RecordState.RENAMED),
            ),
            history.records,
        )
    }

    @Test fun rename_leavesFileAloneWhenItWasRenamedElsewhereAfterPreview() = runTest {
        val media = FakeMediaGateway(listOf(p1.copy(name = "누가 바꾼 이름.jpg")))

        val out = executor(media).rename(listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg")))

        assertTrue(out.single() is Skipped)
        assertTrue(media.renameCalls.isEmpty())
        assertTrue(history.records.isEmpty())
    }

    /** 조회가 예외로 끝나도 그 항목만 실패하고 나머지는 계속한다(앱이 죽으면 안 된다). */
    @Test fun rename_whenLookingUpAFileThrows_failsThatItemAndContinues() = runTest {
        val media = FakeMediaGateway(listOf(p1, p2)).apply { failFind = setOf("u1") }

        val out = executor(media).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg"), PlannedRename("u2", "IMG_2.jpg", "일출.jpg")),
        )

        assertTrue(out[0] is Failed)
        assertEquals(Renamed("u2", "IMG_2.jpg", "일출.jpg"), out[1])
        assertEquals(listOf("u2"), history.records.map { it.uri })
    }

    @Test fun rename_missingFileFails_andTheRestContinue() = runTest {
        val media = FakeMediaGateway(listOf(p2))

        val out = executor(media).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg"), PlannedRename("u2", "IMG_2.jpg", "일출.jpg")),
        )

        assertTrue(out[0] is Failed)
        assertEquals(Renamed("u2", "IMG_2.jpg", "일출.jpg"), out[1])
        assertEquals(listOf("u2"), history.records.map { it.uri })
    }

    @Test fun rename_numbersNameThatSomeoneElseTookAfterPreview() = runTest {
        val media = FakeMediaGateway(listOf(p1, photo("u9", "영수증.JPG")))

        val out = executor(media).rename(listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg")))

        assertEquals(listOf(Renamed("u1", "IMG_1.jpg", "영수증 (2).jpg")), out)
        assertEquals("영수증.JPG", media.photos["u9"]!!.name)
    }

    @Test fun rename_keepsPlannedNumberingInsideBatch() = runTest {
        val media = FakeMediaGateway(listOf(p1, p2))

        val out = executor(media).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg"), PlannedRename("u2", "IMG_2.jpg", "영수증 (2).jpg")),
        )

        assertEquals(listOf("영수증.jpg", "영수증 (2).jpg"), out.map { (it as Renamed).newName })
    }

    @Test fun rename_twoPlansAskingForTheSameNameNeverOverwrite() = runTest {
        val media = FakeMediaGateway(listOf(p1, p2))

        val out = executor(media).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg"), PlannedRename("u2", "IMG_2.jpg", "영수증.jpg")),
        )

        assertEquals(listOf("영수증.jpg", "영수증 (2).jpg"), out.map { (it as Renamed).newName })
    }

    @Test fun rename_sameNameInAnotherFolderIsNotACollision() = runTest {
        val media = FakeMediaGateway(listOf(p1, photo("u9", "영수증.jpg", folder = "external_primary:Download/")))

        val out = executor(media).rename(listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg")))

        assertEquals(listOf(Renamed("u1", "IMG_1.jpg", "영수증.jpg")), out)
    }

    @Test fun rename_systemFailureIsReported_andTheRestContinue() = runTest {
        val media = FakeMediaGateway(listOf(p1, p2)).apply { failRename = setOf("u1") }

        val out = executor(media).rename(
            listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg"), PlannedRename("u2", "IMG_2.jpg", "일출.jpg")),
        )

        assertTrue(out[0] is Failed)
        assertEquals("IMG_1.jpg", media.photos["u1"]!!.name)
        assertEquals(Renamed("u2", "IMG_2.jpg", "일출.jpg"), out[1])
        assertEquals(listOf("u2"), history.records.map { it.uri })
    }

    @Test fun rename_recordsTheNameTheSystemActuallyGave() = runTest {
        val media = FakeMediaGateway(listOf(p1)).apply { renameTransform = { it.replace(".jpg", " (1).jpg") } }

        val out = executor(media).rename(listOf(PlannedRename("u1", "IMG_1.jpg", "영수증.jpg")))

        assertEquals(listOf(Renamed("u1", "IMG_1.jpg", "영수증 (1).jpg")), out)
        assertEquals("영수증 (1).jpg", history.records.single().newName)
    }

    @Test fun rename_planEqualToCurrentNameIsSkipped() = runTest {
        val media = FakeMediaGateway(listOf(p1))

        val out = executor(media).rename(listOf(PlannedRename("u1", "IMG_1.jpg", "IMG_1.jpg")))

        assertTrue(out.single() is Skipped)
        assertTrue(media.renameCalls.isEmpty())
        assertTrue(history.records.isEmpty())
    }

    // ── 되돌리기 ───────────────────────────────────────────────

    private fun record(id: Long, uri: String, old: String, new: String, state: RecordState = RecordState.RENAMED) =
        RenameRecord(id, 7_000L, uri, old, new, 7_000L, state)

    private suspend fun seed(vararg records: RenameRecord) = records.forEach { history.add(it) }

    @Test fun undo_restoresOriginalName_andMarksReverted() = runTest {
        val media = FakeMediaGateway(listOf(p1.copy(name = "영수증.jpg")))
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertEquals(listOf(Renamed("u1", "영수증.jpg", "IMG_1.jpg")), out)
        assertEquals("IMG_1.jpg", media.photos["u1"]!!.name)
        assertEquals(RecordState.REVERTED, history.records.single().state)
    }

    @Test fun undo_numbersWhenOriginalNameIsTakenNow() = runTest {
        val media = FakeMediaGateway(listOf(p1.copy(name = "영수증.jpg"), photo("u9", "IMG_1.jpg")))
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertEquals(listOf(Renamed("u1", "영수증.jpg", "IMG_1 (2).jpg")), out)
        assertEquals(RecordState.REVERTED, history.records.single().state)
    }

    @Test fun undo_missingFile_isMarkedMissing() = runTest {
        val media = FakeMediaGateway(emptyList())
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertTrue(out.single() is Failed)
        assertEquals(RecordState.MISSING, history.records.single().state)
    }

    @Test fun undo_leavesFileAloneWhenItWasRenamedElsewhere() = runTest {
        val media = FakeMediaGateway(listOf(p1.copy(name = "또 다른 이름.jpg")))
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertTrue(out.single() is Skipped)
        assertTrue(media.renameCalls.isEmpty())
        assertEquals(RecordState.RENAMED, history.records.single().state)
    }

    @Test fun undo_ignoresRecordsThatAreNotInRenamedState() = runTest {
        val media = FakeMediaGateway(listOf(p1))
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg", RecordState.REVERTED))

        assertTrue(executor(media).undo(history.records.toList()).isEmpty())
        assertTrue(media.renameCalls.isEmpty())
    }

    @Test fun undo_systemFailureIsReported_andStateStaysRenamed() = runTest {
        val media = FakeMediaGateway(listOf(p1.copy(name = "영수증.jpg"))).apply { failRename = setOf("u1") }
        seed(record(0, "u1", "IMG_1.jpg", "영수증.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertTrue(out.single() is Failed)
        assertEquals(RecordState.RENAMED, history.records.single().state)
    }

    @Test fun undo_goesNewestFirst_soChainedRenamesComeBackExactly() = runTest {
        // 먼저 u2가 B→C로, 그다음 u1이 A→B로 바뀐 묶음. 나중 것부터 되돌려야 둘 다 제 이름을 찾는다.
        val media = FakeMediaGateway(listOf(p1.copy(name = "B.jpg"), p2.copy(name = "C.jpg")))
        seed(record(0, "u2", "B.jpg", "C.jpg"), record(0, "u1", "A.jpg", "B.jpg"))

        val out = executor(media).undo(history.records.toList())

        assertEquals(2, out.count { it is Renamed })
        assertEquals("A.jpg", media.photos["u1"]!!.name)
        assertEquals("B.jpg", media.photos["u2"]!!.name)
    }
}
