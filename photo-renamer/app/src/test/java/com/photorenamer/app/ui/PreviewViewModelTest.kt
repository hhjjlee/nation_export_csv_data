package com.photorenamer.app.ui

import com.photorenamer.app.history.RecordState
import com.photorenamer.app.media.Photo
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.rename.ItemStatus
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.testing.FakeHistoryStore
import com.photorenamer.app.testing.FakeImageSource
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.photo
import com.photorenamer.app.testing.result
import com.photorenamer.app.testing.seoulNoonMs
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val p1 = photo("u1", "IMG_1.JPG", takenMs = seoulNoonMs(2026, 12, 10))
    private val p2 = photo("u2", "Screenshot_2.png", takenMs = seoulNoonMs(2026, 12, 11))
    private val titles = mapOf("u1" to "스타벅스 영수증", "u2" to "카카오뱅크 이체 확인")
    private val media = FakeMediaGateway(listOf(p1, p2))
    private val history = FakeHistoryStore()

    private fun vm(namer: FakeNamer = FakeNamer { result(titles.getValue(it)) }) = PreviewViewModel(
        photos = listOf(p1, p2), namer = namer, images = FakeImageSource(), media = media, history = history,
        rules = NameRules(), extraInstruction = "", zone = SEOUL, workScope = CoroutineScope(main.dispatcher),
    )

    private fun names() = media.photos.mapValues { it.value.name }
    private val originalNames = mapOf("u1" to "IMG_1.JPG", "u2" to "Screenshot_2.png")

    @Test fun opening_startsTheAnalysis() = runTest {
        val vm = vm()
        assertEquals(listOf(ItemStatus.READY, ItemStatus.READY), vm.state.value.items.map { it.status })
        assertEquals(Phase.Editing, vm.phase.value)
    }

    @Test fun requestRename_asksTheSystemForConsent_andChangesNothingYet() = runTest {
        val vm = vm()

        vm.requestRename()

        assertEquals(listOf("u1", "u2"), vm.consent.value?.uris)
        assertEquals(originalNames, names())
        assertTrue(history.records.isEmpty())
    }

    @Test fun requestRename_whileStillAnalyzing_isIgnored() = runTest {
        val vm = vm(FakeNamer { delay(1_000); result(titles.getValue(it)) })

        vm.requestRename()
        assertNull(vm.consent.value)

        advanceUntilIdle()
        vm.requestRename()
        assertNotNull(vm.consent.value)
    }

    @Test fun requestRename_withNothingToChange_explainsInsteadOfAsking() = runTest {
        val vm = vm()
        vm.setIncluded("u1", false)
        vm.setIncluded("u2", false)

        vm.requestRename()

        assertNull(vm.consent.value)
        assertNotNull(vm.message.value)
    }

    /** 실패 조건: 사용자가 확인하지 않았는데 이름이 바뀌면 안 된다. */
    @Test fun consentDenied_changesNothing_andStaysInPreview() = runTest {
        val vm = vm()
        vm.requestRename()
        vm.onConsentShown()

        vm.onConsentResult(granted = false)

        assertEquals(originalNames, names())
        assertTrue(history.records.isEmpty())
        assertEquals(Phase.Editing, vm.phase.value)
        assertNotNull(vm.message.value)

        vm.requestRename() // 다시 시도할 수 있다
        assertNotNull(vm.consent.value)
    }

    @Test fun consentGranted_renamesExactlyWhatThePreviewShowed() = runTest {
        val vm = vm()
        val preview = vm.state.value.finalNames
        vm.requestRename()
        vm.onConsentShown()

        vm.onConsentResult(granted = true)

        assertEquals(mapOf("u1" to "스타벅스 영수증_2026-12-10.JPG", "u2" to "카카오뱅크 이체 확인_2026-12-11.png"), preview)
        assertEquals(preview, names())
        assertEquals(2, history.records.size)
        val done = vm.phase.value as Phase.Done
        assertEquals(2, done.outcomes.count { it is RenameOutcome.Renamed })
    }

    @Test fun userEditsAndExclusions_areWhatGetsRenamed() = runTest {
        val vm = vm()
        vm.edit("u1", "내가 지은 이름")
        vm.setIncluded("u2", false)
        vm.requestRename()
        vm.onConsentShown()

        vm.onConsentResult(granted = true)

        assertEquals(mapOf("u1" to "내가 지은 이름.JPG", "u2" to "Screenshot_2.png"), names())
    }

    /** 허용 창이 떠 있는 동안 화면이 다시 그려져도 창을 또 띄우지 않는다. */
    @Test fun consentShown_hidesTheRequest_soItIsNotLaunchedTwice() = runTest {
        val vm = vm()
        vm.requestRename()

        vm.onConsentShown()
        assertNull(vm.consent.value)

        vm.requestRename()
        assertNull(vm.consent.value)

        vm.onConsentResult(granted = true) // 그래도 결과는 받아서 처리한다
        assertEquals(2, history.records.size)
    }

    /** 앱이 다시 만들어진 뒤 늦게 도착한 결과 등. */
    @Test fun consentResult_withoutARequest_isIgnored() = runTest {
        val vm = vm()

        vm.onConsentResult(granted = true)

        assertEquals(originalNames, names())
        assertEquals(Phase.Editing, vm.phase.value)
    }

    @Test fun afterRenaming_furtherRequestsAreIgnored() = runTest {
        val vm = vm()
        vm.requestRename()
        vm.onConsentShown()
        vm.onConsentResult(granted = true)

        vm.requestRename()

        assertNull(vm.consent.value)
        assertEquals(2, history.records.size)
    }

    @Test fun retryFailed_runsTheFailedItemsAgain() = runTest {
        var broken = true
        val vm = vm(FakeNamer { if (broken) throw ApiError.Server(500) else result(titles.getValue(it)) })
        assertTrue(vm.state.value.items.all { it.status == ItemStatus.FAILED })

        broken = false
        vm.retryFailed()

        assertTrue(vm.state.value.items.all { it.status == ItemStatus.READY })
    }

    @Test fun retry_runsOneFailedItemAgain() = runTest {
        var broken = true
        val vm = vm(FakeNamer { if (broken) throw ApiError.Server(500) else result(titles.getValue(it)) })

        broken = false
        vm.retry("u2")

        assertEquals(listOf(ItemStatus.FAILED, ItemStatus.READY), vm.state.value.items.map { it.status })
    }


    // ── 다른 앱에서 넘겨받은 사진: 원본이 없으면 사본으로 저장 ──

    private val shared1 = Photo("content://other.app/1", "KakaoTalk_1.jpg", CopyFolder.KEY, CopyFolder.ALBUM, seoulNoonMs(2026, 11, 3), 0, 0, copy = true)
    private val shared2 = shared1.copy(uri = "content://other.app/2", name = "KakaoTalk_2.png")

    private fun sharedVm(photos: List<Photo>) = PreviewViewModel(
        photos = photos, namer = FakeNamer { result(titles[it] ?: "모임 안내") }, images = FakeImageSource(), media = media,
        history = history, rules = NameRules(), extraInstruction = "", zone = SEOUL, workScope = CoroutineScope(main.dispatcher),
    )

    private fun copies() = media.photos.values.filter { it.folderKey == CopyFolder.KEY }.map { it.name }

    /** 사본은 이 앱이 새로 만드는 파일이라 시스템의 수정 허용이 필요 없다. */
    @Test fun onlyCopies_areSavedRightAway_withoutAskingTheSystem() = runTest {
        val vm = sharedVm(listOf(shared1, shared2))

        vm.requestRename()

        assertNull(vm.consent.value)
        assertEquals(listOf("모임 안내_2026-11-03.jpg", "모임 안내_2026-11-03.png"), copies())
        val done = vm.phase.value as Phase.Done
        assertEquals(2, done.outcomes.count { it is RenameOutcome.Copied })
        assertEquals(originalNames, names().filterKeys { it in originalNames })
    }

    /** 실패 조건: 확인을 누르기 전에는 아무것도 저장되지 않는다. */
    @Test fun copies_areNotSavedBeforeTheUserConfirms() = runTest {
        sharedVm(listOf(shared1))

        assertTrue(copies().isEmpty())
        assertTrue(history.records.isEmpty())
    }

    @Test fun mixedBatch_asksConsentOnlyForPhotosThatWillBeRenamed() = runTest {
        val vm = sharedVm(listOf(p1, shared1))

        vm.requestRename()

        assertEquals(listOf("u1"), vm.consent.value?.uris)
        assertTrue(copies().isEmpty())
    }

    @Test fun mixedBatch_afterConsent_renamesAndSaves() = runTest {
        val vm = sharedVm(listOf(p1, shared1))
        vm.requestRename()
        vm.onConsentShown()

        vm.onConsentResult(granted = true)

        assertEquals("스타벅스 영수증_2026-12-10.JPG", media.photos["u1"]!!.name)
        assertEquals(listOf("모임 안내_2026-11-03.jpg"), copies())
        assertEquals(listOf(RecordState.RENAMED, RecordState.COPIED), history.records.map { it.state })
    }

    /** 섞인 묶음에서 허용을 거부하면 아무것도 하지 않는다(사본만 따로 저장하지 않는다). */
    @Test fun mixedBatch_consentDenied_doesNothingAtAll() = runTest {
        val vm = sharedVm(listOf(p1, shared1))
        vm.requestRename()
        vm.onConsentShown()

        vm.onConsentResult(granted = false)

        assertEquals("IMG_1.JPG", media.photos["u1"]!!.name)
        assertTrue(copies().isEmpty())
        assertTrue(history.records.isEmpty())
        assertEquals(Phase.Editing, vm.phase.value)
        assertNotNull(vm.message.value)
    }

    @Test fun excludedCopy_isNotSaved() = runTest {
        val vm = sharedVm(listOf(shared1, shared2))
        vm.setIncluded(shared2.uri, false)

        vm.requestRename()

        assertEquals(listOf("모임 안내_2026-11-03.jpg"), copies())
    }

    /** 넘겨받을 때 빠진 사진이 있으면, 미리보기가 열리자마자 한 번 알려 준다. */
    @Test fun noticeFromTheIntake_isShownOnce_whenThePreviewOpens() = runTest {
        val vm = PreviewViewModel(
            photos = listOf(shared1), namer = FakeNamer { result("모임 안내") }, images = FakeImageSource(), media = media, history = history,
            rules = NameRules(), extraInstruction = "", zone = SEOUL, workScope = CoroutineScope(main.dispatcher),
            notice = "이미지가 아니거나 열 수 없는 1개는 받지 않았어요.",
        )

        assertEquals("이미지가 아니거나 열 수 없는 1개는 받지 않았어요.", vm.message.value)
    }

    @Test fun withoutANotice_thePreviewOpensQuietly() = runTest {
        assertNull(vm().message.value)
    }
}
