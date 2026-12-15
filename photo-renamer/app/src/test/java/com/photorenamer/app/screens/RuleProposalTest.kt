package com.photorenamer.app.screens

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.ui.preview.Learning
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewContent
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 이름 바꾸기 결과 창 아래쪽의 "이런 규칙을 찾았어요". 사용자가 고른 것만 저장을 요청해야 한다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class RuleProposalTest {
    @get:Rule val compose = createComposeRule()

    private val receipt = "영수증은 가게 이름 뒤에 금액을 붙인다"
    private val screenshot = "스크린샷은 앱 이름을 앞에 쓴다"

    /** 화면은 무엇이 체크됐는지 스스로 기억하지 않는다. 받은 상태를 그리고, 누른 것을 알릴 뿐이다. */
    private var learning by mutableStateOf<Learning>(Learning.None)

    /** [선택한 규칙 저장]을 눌렀을 때 체크되어 있던 규칙. */
    private var saved: List<String>? = null
    private var dismissed = 0
    private var finished = 0

    private fun toggle(rule: String) {
        val s = learning as Learning.Proposed
        learning = s.copy(checked = if (rule in s.checked) s.checked - rule else s.checked + rule)
    }

    private fun result(initial: Learning) {
        learning = initial
        compose.setContent {
            PhotoRenamerTheme {
                PreviewContent(
                    state = PreviewState(), phase = Phase.Done(listOf(RenameOutcome.Renamed("u1", "IMG_1.jpg", "스타벅스 영수증 4500원.jpg"))),
                    snackbar = SnackbarHostState(),
                    onBack = {}, onEdit = { _, _ -> }, onInclude = { _, _ -> }, onRetry = {}, onRetryFailed = {},
                    onRename = {}, onOpenSettings = {}, onDone = { finished++ },
                    learning = learning, onToggleRule = ::toggle,
                    onSaveRules = { saved = (learning as Learning.Proposed).let { p -> p.rules.filter { it in p.checked } } },
                    onDismissRules = { dismissed++ },
                )
            }
        }
    }

    @Test fun foundRules_areListed_belowTheResult() {
        result(Learning.Proposed(listOf(receipt, screenshot)))

        compose.onNodeWithText("1장의 이름을 바꿨어요.").assertIsDisplayed()
        compose.onNodeWithText("이런 규칙을 찾았어요").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(receipt).performScrollTo().assertIsDisplayed().assertIsOn()
        compose.onNodeWithText(screenshot).performScrollTo().assertIsDisplayed().assertIsOn()
        // 보여 주기만 했을 뿐, 아직 아무것도 저장을 요청하지 않았다.
        assertNull(saved)
    }

    /**
     * 화면이 다시 만들어진 뒤(화면 회전 등)에도, 풀어 둔 체크는 풀린 채로 보여야 한다.
     * 화면이 "처음엔 모두 체크"라고 스스로 정하면, 사용자가 뺀 규칙이 다시 체크되어 저장될 수 있다.
     */
    @Test fun aRuleThatWasUnchecked_isShownUnchecked_whenTheScreenIsBuiltAgain() {
        result(Learning.Proposed(listOf(receipt, screenshot), checked = setOf(screenshot)))

        compose.onNodeWithText(receipt).performScrollTo().assertIsOff()
        compose.onNodeWithText(screenshot).performScrollTo().assertIsOn()
        compose.onNodeWithText("선택한 규칙 저장").performScrollTo().performClick()

        assertEquals(listOf(screenshot), saved)
    }

    @Test fun save_asksToStoreOnlyTheCheckedRules() {
        result(Learning.Proposed(listOf(receipt, screenshot)))

        compose.onNodeWithText(receipt).performScrollTo().performClick()
        compose.onNodeWithText(receipt).assertIsOff()
        compose.onNodeWithText("선택한 규칙 저장").performScrollTo().performClick()

        assertEquals(listOf(screenshot), saved)
    }

    @Test fun withNothingChecked_thereIsNothingToSave() {
        result(Learning.Proposed(listOf(receipt)))

        compose.onNodeWithText(receipt).performScrollTo().performClick()

        compose.onNodeWithText("선택한 규칙 저장").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("저장 안 함").assertIsEnabled()
    }

    @Test fun doNotSave_dismissesWithoutStoring() {
        result(Learning.Proposed(listOf(receipt)))

        compose.onNodeWithText("저장 안 함").performScrollTo().performClick()

        assertEquals(1, dismissed)
        assertNull(saved)
    }

    /** 규칙을 찾는 중이어도 결과는 이미 보이고 [확인]으로 닫을 수 있다. */
    @Test fun whileSearching_theResultCanStillBeClosed() {
        compose.mainClock.autoAdvance = false
        result(Learning.Working)
        compose.mainClock.advanceTimeBy(600)

        compose.onNodeWithText("1장의 이름을 바꿨어요.").assertIsDisplayed()
        compose.onNodeWithText("고친 이름에서 규칙을 찾는 중…").assertIsDisplayed()
        compose.onNodeWithText("확인").performClick()
        compose.mainClock.advanceTimeBy(600)

        assertEquals(1, finished)
    }

    @Test fun afterSaving_saysWhereTheRulesLive() {
        result(Learning.Saved(2))

        compose.onNodeWithText("규칙 2개를 저장했어요. 설정의 '이름 규칙'에서 고치거나 지울 수 있어요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("선택한 규칙 저장").assertDoesNotExist()
    }

    @Test fun whenNothingNewWasSaved_saysSo() {
        result(Learning.Saved(0))

        compose.onNodeWithText("새로 저장된 규칙이 없어요. 이미 있는 규칙이거나 자리가 없어요.").performScrollTo().assertIsDisplayed()
    }

    @Test fun aProblem_isOnlyOneLine_underTheResult() {
        result(Learning.Notice("고친 이름에서 규칙을 찾지 못했어요. 인터넷 연결을 확인한 뒤 다시 시도해 주세요."))

        compose.onNodeWithText("1장의 이름을 바꿨어요.").assertIsDisplayed()
        compose.onNodeWithText("고친 이름에서 규칙을 찾지 못했어요. 인터넷 연결을 확인한 뒤 다시 시도해 주세요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("확인").assertIsEnabled()
    }

    @Test fun withNothingLearned_theResultLooksAsBefore() {
        result(Learning.None)

        compose.onNodeWithText("1장의 이름을 바꿨어요.").assertIsDisplayed()
        compose.onNodeWithText("이런 규칙을 찾았어요").assertDoesNotExist()
        compose.onNodeWithText("선택한 규칙 저장").assertDoesNotExist()
    }
}
