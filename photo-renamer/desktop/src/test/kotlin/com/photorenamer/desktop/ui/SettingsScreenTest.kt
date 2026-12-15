package com.photorenamer.desktop.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.shell.SendTo
import com.photorenamer.desktop.store.DesktopSettings
import com.photorenamer.desktop.testing.Shots
import com.photorenamer.desktop.testing.TODAY
import com.photorenamer.desktop.testing.testGraph
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private var graph: AppGraph? = null
    private var wentBack = 0
    private val settingsFile: Path get() = tmp.root.toPath().resolve("앱 데이터").resolve(AppGraph.SETTINGS_FILE)

    @After fun tearDown() {
        graph?.close()
    }

    private fun show(cipher: SecretCipher? = ReverseBase64Cipher(), sendTo: SendTo? = null): AppGraph {
        val g = testGraph(tmp.root.toPath(), cipher = cipher, sendTo = sendTo).also { graph = it }
        compose.setContent {
            AppTheme { SettingsScreen(g.settingsModel(), today = TODAY, onBack = { wentBack++ }) }
        }
        return g
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** 파일에 실제로 적힌 설정을 새로 읽는다. */
    private fun stored() = runBlocking { DesktopSettings(settingsFile, ReverseBase64Cipher()).settings.first() }

    @Test fun savedKey_isNeverShownAgain() {
        val g = show()
        Shots.save(compose, "settings")

        compose.onNodeWithTag("key:GEMINI").performTextInput("my-secret-key")
        compose.onNodeWithTag("saveKey:GEMINI").performClick()

        waitFor("키를 저장했어요.")
        waitFor("저장됨")
        assertEquals(0, compose.onAllNodesWithText("my-secret-key", substring = true).fetchSemanticsNodes().size)
        assertEquals("my-secret-key", runBlocking { g.settings.apiKey(ApiKeyType.GEMINI) })
        assertFalse("파일에는 암호화된 글만 있다", Files.readString(settingsFile).contains("my-secret-key"))
    }

    @Test fun engineAndPattern_arePersisted() {
        show()

        compose.onNodeWithTag("engine:CLAUDE").performScrollTo().performClick()
        compose.onNodeWithTag("pattern:DATE_TITLE").performScrollTo().performClick()

        compose.waitUntil(10_000) { stored().engine == Engine.CLAUDE && stored().pattern == NamePattern.DATE_TITLE }
        compose.onNodeWithTag("engine:CLAUDE").assertIsSelected()
        waitFor("예: 2026-12-10_스타벅스 영수증.jpg")
    }

    @Test fun rules_canBeAddedEditedRemoved() {
        show()

        compose.onNodeWithTag("newRule").performScrollTo().performTextInput("영수증은 가게 이름 뒤에 금액을 붙인다")
        compose.onNodeWithText("추가").performScrollTo().performClick()
        compose.waitUntil(10_000) { stored().titleRules == listOf("영수증은 가게 이름 뒤에 금액을 붙인다") }

        compose.onNodeWithTag("editRule:영수증은 가게 이름 뒤에 금액을 붙인다").performScrollTo().performClick()
        compose.onNodeWithTag("ruleEditor").performScrollTo().performTextReplacement("영수증은 가게 이름만 적는다")
        compose.onNodeWithText("규칙 저장").performScrollTo().performClick()
        compose.waitUntil(10_000) { stored().titleRules == listOf("영수증은 가게 이름만 적는다") }

        compose.onNodeWithTag("editRule:영수증은 가게 이름만 적는다").performScrollTo().performClick()
        compose.onNodeWithText("규칙 지우기").performScrollTo().performClick()
        compose.waitUntil(10_000) { stored().titleRules.isEmpty() }
        waitFor("아직 저장된 규칙이 없어요.")
    }

    @Test fun sendToSwitch_installsAndRemoves() {
        val sendTo = SendTo(tmp.root.toPath().resolve("SendTo"), tmp.root.toPath().resolve("PhotoRenamer.exe")) { link, _ ->
            Files.write(link, byteArrayOf(1))
        }
        show(sendTo = sendTo)

        compose.onNodeWithTag("sendTo").performScrollTo().performClick()
        compose.waitUntil(10_000) { Files.exists(sendTo.link) }
        // 스위치가 켜진 것으로 보인 뒤에 다시 누른다(사람이 보는 순서와 같게).
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sendTo") and isOn()).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag("sendTo").performScrollTo().performClick()
        compose.waitUntil(10_000) { !Files.exists(sendTo.link) }
    }

    @Test fun sendToUnavailable_hidesTheSwitch() {
        show(sendTo = null)

        assertEquals(0, compose.onAllNodesWithTag("sendTo").fetchSemanticsNodes().size)
    }

    @Test fun withoutCipher_saysKeysAreNotKept() {
        show(cipher = null)

        waitFor("프로그램을 끄면 키를 다시 넣어야 해요")
    }

    @Test fun withCipher_saysWhereKeysAreKept_andBackWorks() {
        show()

        assertTrue(compose.onAllNodesWithText("프로그램을 끄면 키를 다시 넣어야 해요", substring = true).fetchSemanticsNodes().isEmpty())
        waitFor("이 PC의 윈도우 계정으로 암호화되어 저장")
        compose.onNodeWithText("뒤로").performClick()
        assertEquals(1, wentBack)
    }
}
