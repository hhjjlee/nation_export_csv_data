package com.photorenamer.app.screens

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.ui.ConsentSkip
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewContent
import com.photorenamer.app.ui.settings.SettingsContent
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 설정의 "이름 바꿀 때 허용 창" 항목과, 결과 창의 한 번 안내. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class SettingsConsentTest {
    @get:Rule val compose = createComposeRule()

    private var opened = 0
    private var granted = 0

    private fun settings(state: ConsentSkip) = compose.setContent {
        PhotoRenamerTheme {
            SettingsContent(
                settings = AppSettings(), storedKeys = emptySet(), geminiModels = emptyList(), snackbar = SnackbarHostState(),
                onBack = {}, onUpdate = {}, onSaveKey = { _, _ -> }, onLoadGeminiModels = {},
                consentSkip = state, onOpenConsentSettings = { opened++ }, onGrantConsentPermissions = { granted++ },
            )
        }
    }

    @Test fun whenTheSystemAsksEveryTime_settingsSaySo_andOfferTheSystemScreen() {
        settings(ConsentSkip.OFF)

        compose.onNodeWithText("지금: 매번 물어봄").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("시스템 설정 열기").performScrollTo().performClick()

        assertEquals(1, opened)
    }

    @Test fun whenSkipping_settingsSaySo_andStillOfferTheSystemScreen_toTurnItOff() {
        settings(ConsentSkip.ON)

        compose.onNodeWithText("지금: 묻지 않고 바꿈").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("시스템 설정 열기").performScrollTo().performClick()

        assertEquals(1, opened)
    }

    @Test fun whenPermissionsAreMissing_settingsOfferToGrantThem() {
        settings(ConsentSkip.NEEDS_PERMISSION)

        compose.onNodeWithText("지금: 권한이 더 필요함").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("권한 허용").performScrollTo().performClick()

        assertEquals(1, granted)
    }

    @Test fun onAndroid11_settingsExplain_andOfferNothingToPress() {
        settings(ConsentSkip.UNSUPPORTED)

        compose.onNodeWithText("지금: 이 폰에서는 지원하지 않음").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("시스템 설정 열기").assertDoesNotExist()
        compose.onNodeWithText("권한 허용").assertDoesNotExist()
    }

    // ── 이름 바꾸기 결과 창의 한 번 안내 ──

    private fun result(hint: Boolean) = compose.setContent {
        PhotoRenamerTheme {
            PreviewContent(
                state = PreviewState(), phase = Phase.Done(listOf(RenameOutcome.Renamed("u1", "IMG_1.jpg", "영수증.jpg"))),
                snackbar = SnackbarHostState(),
                onBack = {}, onEdit = { _, _ -> }, onInclude = { _, _ -> }, onRetry = {}, onRetryFailed = {},
                onRename = {}, onOpenSettings = {}, onDone = {},
                consentHint = hint, onOpenConsentSettings = { opened++ },
            )
        }
    }

    @Test fun resultWindow_canPointToTheSkipSetting() {
        result(hint = true)

        compose.onNodeWithText("매번 뜨는 허용 창을 없애려면 설정에서 켤 수 있어요.").assertIsDisplayed()
        compose.onNodeWithText("허용 창 설정 열기").performClick()

        assertEquals(1, opened)
    }

    @Test fun resultWindow_withoutTheHint_staysAsBefore() {
        result(hint = false)

        compose.onNodeWithText("매번 뜨는 허용 창을 없애려면 설정에서 켤 수 있어요.").assertDoesNotExist()
        compose.onNodeWithText("허용 창 설정 열기").assertDoesNotExist()
    }
}
