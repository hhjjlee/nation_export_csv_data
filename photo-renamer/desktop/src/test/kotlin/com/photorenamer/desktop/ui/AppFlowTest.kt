package com.photorenamer.desktop.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.photorenamer.app.ai.NamingResult
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.result
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.shell.Intake
import com.photorenamer.desktop.shell.Launch
import com.photorenamer.desktop.shell.SingleInstance
import com.photorenamer.desktop.shell.intakeOf
import com.photorenamer.desktop.testing.Shots
import com.photorenamer.desktop.testing.namesIn
import com.photorenamer.desktop.testing.photoFile
import com.photorenamer.desktop.testing.testGraph
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 화면 넷을 이어 붙인 앱 전체. 폴더·기록·설정은 진짜 파일이고 AI만 가짜다. */
class AppFlowTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private var answer: suspend (name: String) -> NamingResult = { result("제목 ${it.substringBefore('.')}") }
    private val namer = FakeNamer { answer(it) }
    private lateinit var graph: AppGraph
    private val folder: Path get() = tmp.root.toPath().resolve("여행 사진")
    private val incoming = Channel<Intake>(Channel.UNLIMITED)
    private var picked: Path? = null
    private val before = setOf("a.jpg", "b.png", "메모.txt")

    @Before fun setUp() {
        photoFile(folder, "a.jpg", width = 20)
        photoFile(folder, "b.png", width = 22)
        Files.write(folder.resolve("메모.txt"), byteArrayOf(1))
        graph = testGraph(tmp.root.toPath(), namer)
        runBlocking { graph.settings.setApiKey(ApiKeyType.GEMINI, "k") }
    }

    @After fun tearDown() = graph.close()

    private fun show(from: Flow<Intake> = incoming.receiveAsFlow()) = compose.setContent { App(graph, from, pickFolder = { picked }) }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun shown(name: String) = compose.onAllNodesWithTag("photo:$name").fetchSemanticsNodes().isNotEmpty()

    private fun waitForPhotos(vararg names: String) = compose.waitUntil(10_000) { names.all(::shown) }

    private fun openFolderAndPropose() {
        picked = folder
        compose.onAllNodesWithText("폴더 열기").onFirst().performClick()
        waitForPhotos("a.jpg", "b.png")
        compose.onNodeWithText("전체 선택").performClick()
        compose.onNodeWithText("2장 이름 제안받기").performClick()
    }

    @Test fun wholeFlow_openFolder_propose_confirm_undo() {
        show()
        openFolderAndPropose()
        waitFor("2장 분석 완료")
        assertEquals("확인 전에는 아무 이름도 바뀌지 않는다", before, namesIn(folder))

        compose.onNodeWithText("2장 이름 바꾸기").performClick()
        waitFor("2장의 이름을 바꿨어요.")
        assertEquals(setOf("제목 a_2026-12-10.jpg", "제목 b_2026-12-10.png", "메모.txt"), namesIn(folder))

        // 결과를 닫으면 고르기 화면으로 돌아오고, 목록은 새 이름으로 다시 읽힌다.
        compose.onNodeWithText("확인").performClick()
        waitForPhotos("제목 a_2026-12-10.jpg", "제목 b_2026-12-10.png")
        assertFalse(shown("a.jpg"))
        Shots.save(compose, "app_after_rename")

        compose.onNodeWithText("기록").performClick()
        waitFor("→ 제목 a_2026-12-10.jpg")
        compose.onNodeWithText("모두 되돌리기").performClick()
        waitFor("2장을 원래 이름으로 되돌렸어요.")
        assertEquals(before, namesIn(folder))

        compose.onNodeWithText("뒤로").performClick()
        waitForPhotos("a.jpg", "b.png")
        assertEquals("고른 두 장만, 한 번씩 AI로 갔다", listOf("a.jpg", "b.png"), namer.calls.sorted())
    }

    @Test fun launchWithFiles_showsThemSelected() {
        incoming.trySend(intakeOf(listOf(folder.resolve("a.jpg"), folder.resolve("메모.txt"))))

        show()

        waitFor("넘겨받은 사진")
        waitFor("1장 선택됨")
        waitFor("이미지가 아닌 1개는 뺐어요.")
        assertTrue(shown("a.jpg"))
        assertFalse(shown("b.png"))
        assertEquals("받기만 해서는 아무것도 AI로 가지 않는다", emptyList<String>(), namer.calls)
        assertEquals(before, namesIn(folder))
    }

    @Test fun secondLaunch_isReceivedByTheOpenWindow() {
        val seat = tmp.root.toPath().resolve("자리")
        SingleInstance(seat).use { one ->
            val first = Launch(one)
            assertTrue("첫 실행은 창을 띄운다", first.start(listOf(folder.toString())))
            show(first.incoming)
            waitForPhotos("a.jpg", "b.png")

            SingleInstance(seat).use { two ->
                assertFalse("두 번째 실행은 창을 띄우지 않고 넘겨준다", Launch(two).start(listOf(folder.resolve("b.png").toString())))
            }

            waitFor("넘겨받은 사진")
            waitFor("1장 선택됨")
            assertTrue(shown("b.png"))
            assertFalse(shown("a.jpg"))
            assertEquals(emptyList<String>(), namer.calls)
            assertEquals(before, namesIn(folder))
        }
    }

    @Test fun photosReceivedDuringPreview_waitUntilThePreviewIsLeft() {
        show()
        openFolderAndPropose()
        waitFor("2장 분석 완료")

        incoming.trySend(intakeOf(listOf(folder.resolve("b.png"))))

        waitFor("새로 받은 사진은 이 미리보기를 마친 뒤에 보여 드려요.")
        compose.onNodeWithText("2장 이름 바꾸기").assertExists()

        compose.onNodeWithText("뒤로").performClick()

        waitFor("넘겨받은 사진")
        waitFor("1장 선택됨")
        assertEquals(before, namesIn(folder))
    }

    @Test fun settingsOpenedFromPreview_comeBackToTheSamePreview() {
        answer = { throw ApiError.Auth(401) }
        show()
        openFolderAndPropose()
        waitFor("API 키가 올바르지 않아 분석을 멈췄어요")
        val asked = namer.calls.size

        compose.onNodeWithText("설정 열기").performClick()
        waitFor("제목 엔진")
        compose.onNodeWithText("뒤로").performClick()

        waitFor("API 키가 올바르지 않아 분석을 멈췄어요")
        assertEquals("설정에 다녀와도 분석을 처음부터 다시 하지 않는다", asked, namer.calls.size)
        assertEquals(before, namesIn(folder))
    }

    @Test fun historyAndSettings_goBackToThePhotos() {
        show()
        picked = folder
        compose.onAllNodesWithText("폴더 열기").onFirst().performClick()
        waitForPhotos("a.jpg", "b.png")

        compose.onNodeWithText("기록").performClick()
        waitFor("아직 바꾼 기록이 없어요.")
        compose.onNodeWithText("뒤로").performClick()
        waitForPhotos("a.jpg", "b.png")

        compose.onNodeWithText("설정").performClick()
        waitFor("제목 엔진")
        compose.onNodeWithText("뒤로").performClick()
        waitForPhotos("a.jpg", "b.png")
    }
}
