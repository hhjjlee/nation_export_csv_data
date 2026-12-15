package com.photorenamer.app.ui

import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.TitleCorrection
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.testing.FakeHistoryStore
import com.photorenamer.app.testing.FakeImageSource
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.FakeRuleLearner
import com.photorenamer.app.testing.FakeRuleStore
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.photo
import com.photorenamer.app.testing.result
import com.photorenamer.app.testing.seoulNoonMs
import com.photorenamer.app.ui.preview.Learning
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 이름 규칙 학습: 미리보기에서 AI의 이름을 고쳐서 바꾸면, 고친 내용에서 규칙을 찾아 "저장할까요?"라고 묻는다.
 * 확인하지 않은 규칙은 저장되지 않고, 규칙 찾기가 실패해도 이름 바꾸기 결과는 그대로 보여야 한다.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PreviewLearningTest {
    @get:Rule val main = MainDispatcherRule()

    private val p1 = photo("u1", "IMG_1.JPG", takenMs = seoulNoonMs(2026, 12, 10))
    private val p2 = photo("u2", "Screenshot_2.png", takenMs = seoulNoonMs(2026, 12, 11))
    private val titles = mapOf("u1" to "스타벅스 영수증", "u2" to "카카오뱅크 이체 확인")
    private val media = FakeMediaGateway(listOf(p1, p2))
    private val found = listOf("영수증은 가게 이름 뒤에 금액을 붙인다", "스크린샷은 앱 이름을 앞에 쓴다")
    private val learner = FakeRuleLearner { _, _ -> found }
    private val store = FakeRuleStore()

    private fun vm(
        photos: List<Photo> = listOf(p1, p2),
        learner: RuleLearner? = this.learner,
        store: FakeRuleStore? = this.store,
    ) = PreviewViewModel(
        photos = photos, namer = FakeNamer { result(titles[it] ?: "모임 안내") }, images = FakeImageSource(), media = media,
        history = FakeHistoryStore(), rules = NameRules(), extraInstruction = "", zone = SEOUL,
        workScope = CoroutineScope(main.dispatcher), learner = learner, ruleStore = store,
    )

    /** [N장 이름 바꾸기]를 누르고 시스템 허용 창에서 허용한다. */
    private fun PreviewViewModel.renameAll() {
        requestRename()
        if (consent.value != null) onConsentResult(granted = true)
    }

    private fun PreviewViewModel.fixFirstTitle() = edit("u1", "스타벅스 영수증 4500원_2026-12-10")

    @Test fun editedTitles_areSentToFindRules_afterTheRename() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        assertTrue(learner.calls.isEmpty())

        vm.renameAll()

        assertEquals(listOf(listOf(TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원"))), learner.calls.map { it.first })
        assertEquals(Learning.Proposed(found), vm.learning.value)
    }

    /** 사용자가 확인하지 않은 규칙은 저장되지 않는다. */
    @Test fun proposedRules_areNotSaved_untilTheUserChooses() = runTest {
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertEquals(emptyList<String>(), store.saved)
    }

    @Test fun saveRules_storesOnlyTheChosenOnes() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.saveRules(listOf(found[1]))

        assertEquals(listOf(found[1]), store.saved)
        assertEquals(Learning.Saved(1), vm.learning.value)
    }

    @Test fun saveRules_ignoresTextThatWasNotProposed() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.saveRules(listOf("제안에 없던 규칙", found[0]))

        assertEquals(listOf(found[0]), store.saved)
    }

    @Test fun saveRules_withNothingChosen_savesNothing_andKeepsAsking() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.saveRules(emptyList())

        assertEquals(emptyList<String>(), store.saved)
        assertEquals(Learning.Proposed(found), vm.learning.value)
    }

    @Test fun saveRules_beforeAnythingWasProposed_doesNothing() = runTest {
        val vm = vm()

        vm.saveRules(found)

        assertEquals(emptyList<String>(), store.saved)
        assertEquals(Learning.None, vm.learning.value)
    }

    @Test fun dismissRules_savesNothing() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.dismissRules()

        assertEquals(emptyList<String>(), store.saved)
        assertEquals(Learning.None, vm.learning.value)
    }

    @Test fun withoutAnyEdit_nothingIsAsked() = runTest {
        val vm = vm()

        vm.renameAll()

        assertTrue(vm.phase.value is Phase.Done)
        assertTrue(learner.calls.isEmpty())
        assertEquals(Learning.None, vm.learning.value)
    }

    /** 이미 저장된 규칙을 함께 보내야 같은 뜻의 규칙이 또 나오지 않는다. */
    @Test fun rulesAlreadySaved_areSentAlong() = runTest {
        store.saved = listOf("제목은 영어로 쓴다")
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertEquals(listOf("제목은 영어로 쓴다"), learner.calls.single().second)
    }

    /** 뺀 사진이나 바꾸지 못한 사진에서 고친 이름은 세지 않는다. */
    @Test fun editsOfPhotosThatWereNotRenamed_areNotCounted() = runTest {
        media.failRename = setOf("u1")
        val vm = vm()
        vm.fixFirstTitle()
        vm.edit("u2", "카뱅 이체 확인_2026-12-11")
        vm.setIncluded("u2", false)

        vm.renameAll()

        assertTrue((vm.phase.value as Phase.Done).outcomes.single() is RenameOutcome.Failed)
        assertTrue(learner.calls.isEmpty())
    }

    @Test fun editsOfPhotosSavedAsCopies_countToo() = runTest {
        val shared = Photo("content://other.app/1", "KakaoTalk_1.jpg", CopyFolder.KEY, CopyFolder.ALBUM, seoulNoonMs(2026, 11, 3), 0, 0, copy = true)
        val vm = vm(photos = listOf(shared))
        vm.edit(shared.uri, "동창 모임 안내_2026-11-03")

        vm.renameAll()

        assertEquals(listOf(TitleCorrection("모임 안내", "동창 모임 안내")), learner.calls.single().first)
    }

    @Test fun whenNoRuleIsFound_nothingIsShown() = runTest {
        learner.answer = { _, _ -> emptyList() }
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertEquals(1, learner.calls.size)
        assertEquals(Learning.None, vm.learning.value)
    }

    /** 규칙을 찾지 못해도 이름 바꾸기 결과는 그대로 보이고, 한 줄로만 알린다. */
    @Test fun whenFindingRulesFails_theResultIsStillShown_withOneLine() = runTest {
        learner.answer = { _, _ -> throw ApiError.Network(java.io.IOException("끊김")) }
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        val done = vm.phase.value as Phase.Done
        assertEquals(2, done.outcomes.count { it is RenameOutcome.Renamed })
        val note = (vm.learning.value as Learning.Notice).text
        assertTrue(note, note.startsWith("고친 이름에서 규칙을 찾지 못했어요."))
        assertEquals(emptyList<String>(), store.saved)
    }

    @Test fun whenFindingRulesCrashes_theResultIsStillShown() = runTest {
        learner.answer = { _, _ -> throw IllegalStateException("예상 못 한 오류") }
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertTrue(vm.phase.value is Phase.Done)
        assertTrue(vm.learning.value is Learning.Notice)
    }

    /** 규칙 찾기가 느려도 결과 창은 바로 뜬다. 답을 기다리느라 멈추지 않는다. */
    @Test fun whileFindingRulesIsSlow_theResultIsAlreadyShown() = runTest {
        learner.answer = { _, _ -> delay(30_000); found }
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertTrue(vm.phase.value is Phase.Done)
        assertEquals(Learning.Working, vm.learning.value)

        advanceUntilIdle()
        assertEquals(Learning.Proposed(found), vm.learning.value)
    }

    @Test fun dismissRules_whileStillFinding_stopsWaiting() = runTest {
        learner.answer = { _, _ -> awaitCancellation() }
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.dismissRules()
        advanceUntilIdle()

        assertEquals(Learning.None, vm.learning.value)
    }

    @Test fun whenRulesAreAlreadyFull_nothingIsAsked_andTheUserIsTold() = runTest {
        store.saved = (1..TitleRules.MAX_COUNT).map { "규칙 $it" }
        val vm = vm()
        vm.fixFirstTitle()

        vm.renameAll()

        assertTrue(learner.calls.isEmpty())
        val note = (vm.learning.value as Learning.Notice).text
        assertTrue(note, note.contains("${TitleRules.MAX_COUNT}개"))
    }

    @Test fun whenSavingFails_theUserIsTold_andNothingIsLost() = runTest {
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()
        store.failOnAdd = java.io.IOException("저장소 오류")

        vm.saveRules(found)

        assertTrue(vm.phase.value is Phase.Done)
        assertEquals(Learning.Notice("규칙을 저장하지 못했어요."), vm.learning.value)
    }

    @Test fun whenOnlySomeFitUnderTheLimit_theCountSaysHowManyWereSaved() = runTest {
        store.saved = (1..TitleRules.MAX_COUNT - 1).map { "규칙 $it" }
        val vm = vm()
        vm.fixFirstTitle()
        vm.renameAll()

        vm.saveRules(found)

        assertEquals(Learning.Saved(1), vm.learning.value)
        assertEquals(TitleRules.MAX_COUNT, store.saved.size)
    }

    /** 규칙 학습을 쓰지 않도록 만든 화면(부품을 주지 않음)에서는 아무 일도 일어나지 않는다. */
    @Test fun withoutALearner_nothingHappens() = runTest {
        val vm = vm(learner = null, store = null)
        vm.fixFirstTitle()

        vm.renameAll()

        assertTrue(vm.phase.value is Phase.Done)
        assertEquals(Learning.None, vm.learning.value)
    }

    /** 미리보기가 열릴 때 저장되어 있던 규칙은 이름을 지을 때 AI에게 전달된다. */
    @Test fun savedTitleRules_areUsedWhenNaming() = runTest {
        val namer = FakeNamer { result("제목") }
        PreviewViewModel(
            photos = listOf(p1), namer = namer, images = FakeImageSource(), media = media, history = FakeHistoryStore(),
            rules = NameRules(), extraInstruction = "", zone = SEOUL, workScope = CoroutineScope(main.dispatcher),
            titleRules = listOf("영수증은 금액을 붙인다"),
        )

        assertEquals(listOf(listOf("영수증은 금액을 붙인다")), namer.titleRules)
    }
}
