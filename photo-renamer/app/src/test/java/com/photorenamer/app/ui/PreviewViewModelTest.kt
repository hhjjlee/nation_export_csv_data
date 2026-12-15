package com.photorenamer.app.ui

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
}
