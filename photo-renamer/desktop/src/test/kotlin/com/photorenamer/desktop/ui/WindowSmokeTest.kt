package com.photorenamer.desktop.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

/** 창을 띄우지 않고 화면을 그려 본다. 이 테스트가 윈도우 서버에서 통과하면 그림을 그리는 부품(Skia)이 그 윈도우에서 돈다는 뜻이다. */
class WindowSmokeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun appTheme_drawsKoreanText() {
        compose.setContent { AppTheme { Text("사진 이름 정리") } }

        compose.onNodeWithText("사진 이름 정리").assertIsDisplayed()
    }
}
