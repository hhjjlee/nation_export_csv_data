package com.photorenamer.app.screens

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.ui.ConsentSkip
import com.photorenamer.app.ui.settings.SettingsContent
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 설정의 "이름 규칙": 저장된 규칙을 보고, 직접 더하고, 목록의 그 자리에서 고치고, 지운다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class SettingsRulesTest {
    @get:Rule val compose = createComposeRule()

    private val receipt = "영수증은 가게 이름 뒤에 금액을 붙인다"
    private val screenshot = "스크린샷은 앱 이름을 앞에 쓴다"

    private var settings by mutableStateOf(AppSettings())

    @Composable
    private fun Screen() = PhotoRenamerTheme {
        SettingsContent(
            settings = settings, storedKeys = emptySet(), geminiModels = emptyList(), snackbar = SnackbarHostState(),
            onBack = {}, onUpdate = { f -> settings = f(settings) }, onSaveKey = { _, _ -> }, onLoadGeminiModels = {},
            consentSkip = ConsentSkip.OFF, onOpenConsentSettings = {}, onGrantConsentPermissions = {},
        )
    }

    private fun open(vararg rules: String) {
        settings = AppSettings(titleRules = rules.toList())
        compose.setContent { Screen() }
    }

    private val newRule get() = compose.onNode(hasSetTextAction() and hasText("새 규칙"))

    @Test fun savedRules_areListed_withHowManyThereAre() {
        open(receipt, screenshot)

        compose.onNodeWithText("이름 규칙").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(receipt).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(screenshot).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2 / ${TitleRules.MAX_COUNT}").performScrollTo().assertIsDisplayed()
    }

    @Test fun withoutRules_saysThereAreNoneYet() {
        open()

        compose.onNodeWithText("아직 저장된 규칙이 없어요.").performScrollTo().assertIsDisplayed()
    }

    @Test fun typingARule_andAdding_storesIt_andClearsTheField() {
        open(receipt)

        newRule.performScrollTo().performTextInput("  제목은  영어로 쓴다 ")
        compose.onNodeWithText("추가").performScrollTo().performClick()

        assertEquals(listOf(receipt, "제목은 영어로 쓴다"), settings.titleRules)
        compose.onNodeWithText("제목은 영어로 쓴다").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2 / ${TitleRules.MAX_COUNT}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("추가").performScrollTo().assertIsNotEnabled()
    }

    @Test fun aRuleThatIsAlreadySaved_cannotBeAddedAgain() {
        open(receipt)

        newRule.performScrollTo().performTextInput(receipt)

        compose.onNodeWithText("이미 있는 규칙이에요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("추가").performScrollTo().assertIsNotEnabled()
    }

    @Test fun aRuleThatIsTooLong_cannotBeAdded() {
        open()

        newRule.performScrollTo().performTextInput("가".repeat(TitleRules.MAX_LENGTH + 1))

        compose.onNodeWithText("${TitleRules.MAX_LENGTH}자까지 쓸 수 있어요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("추가").performScrollTo().assertIsNotEnabled()
    }

    @Test fun whenTheListIsFull_itExplainsInsteadOfOfferingTheField() {
        open(*(1..TitleRules.MAX_COUNT).map { "규칙 $it" }.toTypedArray())

        compose.onNodeWithText("규칙은 ${TitleRules.MAX_COUNT}개까지 저장할 수 있어요. 새로 넣으려면 먼저 하나를 지워 주세요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("추가").assertDoesNotExist()
    }

    @Test fun onlyTheRuleBeingEdited_turnsIntoAField_inItsPlace() {
        open(receipt, screenshot)

        compose.onNodeWithContentDescription("규칙 고치기: $receipt").performScrollTo().performClick()

        compose.onNode(hasSetTextAction() and hasText(receipt)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("규칙 고치기: $receipt").assertDoesNotExist()
        compose.onNodeWithContentDescription("규칙 고치기: $screenshot").performScrollTo().assertIsDisplayed()
        assertEquals(listOf(receipt, screenshot), settings.titleRules)
    }

    /** 적는 도중에 화면이 다시 만들어져도(화면 회전 등) 적던 글과 고치던 줄이 그대로 남는다. */
    @Test fun whatWasBeingTyped_survivesTheScreenBeingBuiltAgain() {
        settings = AppSettings(titleRules = listOf(receipt, screenshot))
        val restore = StateRestorationTester(compose)
        restore.setContent { Screen() }
        newRule.performScrollTo().performTextInput("제목은 영어로 쓴다")
        compose.onNodeWithContentDescription("규칙 고치기: $receipt").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(receipt)).performScrollTo().performTextReplacement("영수증은 금액만 쓴다")

        restore.emulateSavedInstanceStateRestore()

        compose.onNode(hasSetTextAction() and hasText("제목은 영어로 쓴다")).performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("영수증은 금액만 쓴다")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("규칙 저장").performScrollTo().performClick()
        assertEquals(listOf("영수증은 금액만 쓴다", screenshot), settings.titleRules)
    }

    @Test fun editingARule_replacesIt() {
        open(receipt, screenshot)

        compose.onNodeWithContentDescription("규칙 고치기: $screenshot").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(screenshot)).performScrollTo().performTextReplacement("스크린샷은 앱 이름만 쓴다")
        compose.onNodeWithText("규칙 저장").performScrollTo().performClick()

        assertEquals(listOf(receipt, "스크린샷은 앱 이름만 쓴다"), settings.titleRules)
        compose.onNodeWithText("스크린샷은 앱 이름만 쓴다").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("규칙 저장").assertDoesNotExist()
    }

    @Test fun editingARule_intoAnotherExistingRule_isNotPossible() {
        open(receipt, screenshot)

        compose.onNodeWithContentDescription("규칙 고치기: $screenshot").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(screenshot)).performScrollTo().performTextReplacement(receipt)

        compose.onNodeWithText("이미 있는 규칙이에요.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("규칙 저장").performScrollTo().assertIsNotEnabled()
    }

    @Test fun cancellingTheEdit_changesNothing() {
        open(receipt, screenshot)

        compose.onNodeWithContentDescription("규칙 고치기: $receipt").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(receipt)).performScrollTo().performTextReplacement("다른 글")
        compose.onNodeWithText("취소").performScrollTo().performClick()

        assertEquals(listOf(receipt, screenshot), settings.titleRules)
        compose.onNodeWithText(receipt).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("다른 글").assertDoesNotExist()
    }

    @Test fun deletingARule_removesIt() {
        open(receipt, screenshot)

        compose.onNodeWithContentDescription("규칙 고치기: $receipt").performScrollTo().performClick()
        compose.onNodeWithText("규칙 지우기").performScrollTo().assertIsEnabled().performClick()

        assertEquals(listOf(screenshot), settings.titleRules)
        compose.onNodeWithText(receipt).assertDoesNotExist()
        compose.onNodeWithText("1 / ${TitleRules.MAX_COUNT}").performScrollTo().assertIsDisplayed()
    }
}
