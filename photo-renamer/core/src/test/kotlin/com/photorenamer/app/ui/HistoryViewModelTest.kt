package com.photorenamer.app.ui

import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.testing.FakeHistoryStore
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.photo
import com.photorenamer.app.ui.history.HistoryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    /** 이미 새 이름으로 바뀌어 있는 갤러리. */
    private val media = FakeMediaGateway(listOf(photo("u1", "영수증.JPG"), photo("u2", "이체 확인.png"), photo("u3", "풍경.jpg")))
    private val history = FakeHistoryStore()

    private suspend fun seed() {
        history.add(RenameRecord(batchId = 100, uri = "u1", oldName = "IMG_1.JPG", newName = "영수증.JPG", renamedAt = 100))
        history.add(RenameRecord(batchId = 100, uri = "u2", oldName = "Screenshot_2.png", newName = "이체 확인.png", renamedAt = 100))
        history.add(RenameRecord(batchId = 200, uri = "u3", oldName = "IMG_3.jpg", newName = "풍경.jpg", renamedAt = 200))
    }

    private fun vm() = HistoryViewModel(media, history, workScope = CoroutineScope(main.dispatcher))

    private fun names() = media.photos.mapValues { it.value.name }
    private val renamedNames = mapOf("u1" to "영수증.JPG", "u2" to "이체 확인.png", "u3" to "풍경.jpg")
    private fun states() = history.records.associate { it.uri to it.state }
    private fun HistoryViewModel.batch(id: Long) = batches.value.first { it.id == id }

    @Test fun batches_areGroupedNewestFirst_withItemsInRenameOrder() = runTest {
        seed()
        val vm = vm()

        assertEquals(listOf(200L, 100L), vm.batches.value.map { it.id })
        assertEquals(listOf("u1", "u2"), vm.batch(100).records.map { it.uri })
        assertEquals(100L, vm.batch(100).time)
        assertTrue(vm.batch(100).undoable)
    }

    @Test fun undo_asksTheSystemForConsent_andChangesNothingYet() = runTest {
        seed()
        val vm = vm()

        vm.undo(vm.batch(100).records)

        assertEquals(listOf("u1", "u2"), vm.consent.value?.uris?.sorted())
        assertEquals(renamedNames, names())
        assertTrue(vm.busy.value)
    }

    @Test fun consentGranted_restoresTheOldNames() = runTest {
        seed()
        val vm = vm()
        vm.undo(vm.batch(100).records)
        vm.onConsentShown()

        vm.onConsentResult(granted = true)

        assertEquals(mapOf("u1" to "IMG_1.JPG", "u2" to "Screenshot_2.png", "u3" to "풍경.jpg"), names())
        assertEquals(mapOf("u1" to RecordState.REVERTED, "u2" to RecordState.REVERTED, "u3" to RecordState.RENAMED), states())
        assertEquals("2장을 원래 이름으로 되돌렸어요.", vm.message.value)
        assertFalse(vm.busy.value)
        assertFalse(vm.batch(100).undoable)
    }

    @Test fun consentDenied_keepsEverything() = runTest {
        seed()
        val vm = vm()
        vm.undo(vm.batch(100).records)
        vm.onConsentShown()

        vm.onConsentResult(granted = false)

        assertEquals(renamedNames, names())
        assertTrue(states().values.all { it == RecordState.RENAMED })
        assertNotNull(vm.message.value)
        assertFalse(vm.busy.value)
    }

    @Test fun undoOneItem_touchesOnlyThatFile() = runTest {
        seed()
        val vm = vm()
        vm.undo(listOf(vm.batch(100).records.first { it.uri == "u2" }))
        assertEquals(listOf("u2"), vm.consent.value?.uris)
        vm.onConsentShown()

        vm.onConsentResult(granted = true)

        assertEquals(mapOf("u1" to "영수증.JPG", "u2" to "Screenshot_2.png", "u3" to "풍경.jpg"), names())
    }

    /** 지워진 파일은 허용을 구할 필요 없이 '파일 없음'으로 표시한다. */
    @Test fun undo_marksDeletedFilesRightAway_andAsksOnlyForTheRest() = runTest {
        seed()
        media.photos.remove("u1")
        val vm = vm()

        vm.undo(vm.batch(100).records)

        assertEquals(listOf("u2"), vm.consent.value?.uris)
        assertEquals(RecordState.MISSING, states()["u1"])

        vm.onConsentShown()
        vm.onConsentResult(granted = true)
        assertEquals("1장을 원래 이름으로 되돌렸어요. 1장은 파일을 찾을 수 없어요.", vm.message.value)
    }

    @Test fun undo_whenEveryFileIsGone_needsNoConsent() = runTest {
        seed()
        media.photos.remove("u1")
        media.photos.remove("u2")
        val vm = vm()

        vm.undo(vm.batch(100).records)

        assertNull(vm.consent.value)
        assertEquals(RecordState.MISSING, states()["u1"])
        assertEquals(RecordState.MISSING, states()["u2"])
        assertEquals("2장은 파일을 찾을 수 없어요.", vm.message.value)
        assertFalse(vm.busy.value)
    }

    @Test fun undo_ofAlreadyRevertedRecords_doesNothing() = runTest {
        seed()
        val vm = vm()
        vm.undo(vm.batch(100).records)
        vm.onConsentShown()
        vm.onConsentResult(granted = true)

        vm.undo(vm.batch(100).records)

        assertNull(vm.consent.value)
        assertFalse(vm.busy.value)
    }

    @Test fun undo_whileAnotherOneIsInProgress_isIgnored() = runTest {
        seed()
        val vm = vm()
        vm.undo(vm.batch(100).records)

        vm.undo(vm.batch(200).records)

        assertEquals(listOf("u1", "u2"), vm.consent.value?.uris?.sorted())
    }

    @Test fun consentResult_withoutARequest_isIgnored() = runTest {
        seed()
        val vm = vm()

        vm.onConsentResult(granted = true)

        assertEquals(renamedNames, names())
    }

    @Test fun clear_removesOnlyTheLog_notTheFiles() = runTest {
        seed()
        val vm = vm()

        vm.clear()

        assertTrue(vm.batches.value.isEmpty())
        assertEquals(renamedNames, names())
    }

    /** SD카드를 뺀 경우처럼 한 장을 조회할 수 없어도, 나머지는 되돌린다. */
    @Test fun undo_whenOneFileCannotBeLookedUp_stillRevertsTheOthers() = runTest {
        seed()
        val vm = vm()
        media.failFind = setOf("u1")

        vm.undo(vm.batch(100).records)
        assertEquals(listOf("u1", "u2"), vm.consent.value?.uris?.sorted())
        vm.onConsentShown()
        vm.onConsentResult(granted = true)

        assertEquals(mapOf("u1" to "영수증.JPG", "u2" to "Screenshot_2.png", "u3" to "풍경.jpg"), names())
        assertEquals(RecordState.RENAMED, states()["u1"])
        assertEquals(RecordState.REVERTED, states()["u2"])
        assertNotNull(vm.message.value)
        assertFalse(vm.busy.value)
    }


    // ── 사본 저장 기록 ─────────────────────────────────────────

    /** 사본은 원래 사진을 바꾸지 않았으므로 되돌릴 수 없다. */
    @Test fun copies_cannotBeUndone() = runTest {
        history.add(RenameRecord(batchId = 300, uri = "u3", oldName = "KakaoTalk_1.jpg", newName = "풍경.jpg", renamedAt = 300, state = RecordState.COPIED))
        val vm = vm()
        assertFalse(vm.batch(300).undoable)

        vm.undo(vm.batch(300).records)

        assertNull(vm.consent.value)
        assertFalse(vm.busy.value)
        assertEquals("풍경.jpg", media.photos["u3"]!!.name)
        assertEquals(RecordState.COPIED, history.records.single().state)
    }
}
