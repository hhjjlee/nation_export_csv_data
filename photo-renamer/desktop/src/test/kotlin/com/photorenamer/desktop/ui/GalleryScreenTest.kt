package com.photorenamer.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.result
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.app.ui.gallery.PreviewSession
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.shell.intakeOf
import com.photorenamer.desktop.testing.Shots
import com.photorenamer.desktop.testing.TODAY
import com.photorenamer.desktop.testing.namesIn
import com.photorenamer.desktop.testing.photoFile
import com.photorenamer.desktop.testing.testGraph
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class GalleryScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val namer = FakeNamer { result("제목") }
    private lateinit var graph: AppGraph
    private lateinit var vm: GalleryViewModel
    private val folder: Path get() = tmp.root.toPath().resolve("여행 사진")

    private val previews = mutableListOf<PreviewSession>()
    private var settingsOpened = 0
    private var historyOpened = 0

    @Before fun setUp() {
        Files.createDirectories(folder)
        graph = testGraph(tmp.root.toPath(), namer)
        vm = GalleryViewModel(graph.media, graph.settings)
    }

    @After fun tearDown() = graph.close()

    private fun show(pick: Path? = folder) = compose.setContent {
        AppTheme {
            GalleryScreen(
                vm = vm,
                graph = graph,
                onPreview = { previews += it },
                onHistory = { historyOpened++ },
                onSettings = { settingsOpened++ },
                pickFolder = { pick },
            )
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openFolder() {
        compose.onAllNodesWithText("폴더 열기").onFirst().performClick()
        compose.waitUntil(10_000) { !vm.state.value.loading && vm.state.value.photos.size == namesIn(folder).count { !it.endsWith(".txt") } }
        compose.waitForIdle()
    }

    private fun photo(name: String) = compose.onNodeWithTag("photo:$name")

    /** 사흘에 걸친 사진 넷. 목록에는 d(오늘 13시), c(오늘 12시), b(어제), a(12월 5일) 순으로 늘어선다. */
    private fun fourPhotos() {
        photoFile(folder, "a.jpg", TODAY.minusDays(5), width = 20)
        photoFile(folder, "b.jpg", TODAY.minusDays(1), width = 22)
        photoFile(folder, "c.png", TODAY, hour = 12, width = 24)
        photoFile(folder, "d.jpg", TODAY, hour = 13, width = 26)
    }

    @Test fun emptyStart_asksToOpenAFolder() {
        show()

        waitFor("폴더를 열거나")
        compose.onAllNodesWithText("폴더 열기").onFirst().assertExists()
        compose.onNodeWithText("기록").performClick()
        compose.onNodeWithText("설정").performClick()
        assertEquals(1 to 1, historyOpened to settingsOpened)
        Shots.save(compose, "gallery_empty")
    }

    @Test fun folder_showsPhotosGroupedByDay() {
        fourPhotos()
        Files.write(folder.resolve("메모.txt"), byteArrayOf(1))
        show()

        openFolder()

        compose.onNodeWithText("오늘").assertExists()
        compose.onNodeWithText("어제").assertExists()
        compose.onNodeWithText("2026년 12월 5일 (토)").assertExists()
        listOf("a.jpg", "b.jpg", "c.png", "d.jpg").forEach { photo(it).assertExists() }
        compose.onNodeWithText(folder.toString(), substring = true).assertExists()
        compose.onNodeWithText("메모.txt").assertDoesNotExist()
        assertEquals("연 폴더를 기억해 다음에 켤 때 다시 보여 준다", folder.toString(), graph.settings.lastFolder)
    }

    @Test fun folderWithoutPhotos_saysSo() {
        show()

        openFolder()

        waitFor("사진이 없어요")
    }

    @Test fun cancellingTheFolderPicker_changesNothing() {
        show(pick = null)

        compose.onAllNodesWithText("폴더 열기").onFirst().performClick()
        compose.waitForIdle()

        waitFor("폴더를 열거나")
    }

    @Test fun click_selectsAndUnselects() {
        fourPhotos()
        show()
        openFolder()

        photo("c.png").performClick()

        photo("c.png").assertIsSelected()
        compose.onNodeWithText("1장 선택됨").assertExists()

        photo("c.png").performClick()

        photo("c.png").assertIsNotSelected()
        compose.onNodeWithText("1장 선택됨").assertDoesNotExist()
    }

    @Test fun shiftClick_selectsTheRange() {
        fourPhotos()
        show()
        openFolder()
        photo("d.jpg").performClick()

        compose.onAllNodes(isRoot()).onFirst().performKeyInput { keyDown(Key.ShiftLeft) }
        photo("b.jpg").performMouseInput { click() }
        compose.onAllNodes(isRoot()).onFirst().performKeyInput { keyUp(Key.ShiftLeft) }

        compose.onNodeWithText("3장 선택됨").assertExists()
        listOf("d.jpg", "c.png", "b.jpg").forEach { photo(it).assertIsSelected() }
        photo("a.jpg").assertIsNotSelected()
    }

    @Test fun dayTitle_selectsThatDay() {
        fourPhotos()
        show()
        openFolder()

        compose.onNodeWithTag("day:$TODAY").performClick()

        compose.onNodeWithText("2장 선택됨").assertExists()
        listOf("c.png", "d.jpg").forEach { photo(it).assertIsSelected() }

        compose.onNodeWithTag("day:$TODAY").performClick()

        photo("c.png").assertIsNotSelected()
    }

    @Test fun selectAll_stopsAt100AndSaysSo() {
        repeat(102) { photoFile(folder, "p%03d.jpg".format(it), width = 8 + it) }
        show()
        openFolder()

        compose.onNodeWithText("전체 선택").performClick()

        compose.onNodeWithText("100장 선택됨").assertExists()
        waitFor("순서대로 100장까지만 골랐어요")
    }

    @Test fun droppedFiles_areShownAllSelected_andNothingIsSentYet() {
        val a = photoFile(folder, "a.jpg", width = 20)
        val b = photoFile(folder, "b.png", width = 22)
        photoFile(folder, "남는 사진.jpg", width = 24)
        val notes = Files.write(folder.resolve("메모.txt"), byteArrayOf(1))
        show()

        runBlocking { showIntake(intakeOf(listOf(a, b, notes)), graph, vm) }

        waitFor("2장 선택됨")
        photo("a.jpg").assertIsSelected()
        photo("b.png").assertIsSelected()
        photo("남는 사진.jpg").assertDoesNotExist()
        waitFor("이미지가 아닌 1개는 뺐어요")
        assertEquals("고르기만 했을 때는 어떤 사진도 AI로 가지 않는다", emptyList<String>(), namer.calls)
        assertEquals(setOf("a.jpg", "b.png", "남는 사진.jpg", "메모.txt"), namesIn(folder))
    }

    @Test fun proposeWithoutKey_pointsToSettings() {
        fourPhotos()
        show()
        openFolder()
        photo("c.png").performClick()

        compose.onNodeWithText("1장 이름 제안받기").performClick()

        waitFor("API 키가 필요해요")
        compose.onNodeWithText("설정 열기").performClick()
        assertEquals(1, settingsOpened)
        assertEquals(emptyList<PreviewSession>(), previews)
        assertEquals(emptyList<String>(), namer.calls)
    }

    @Test fun propose_handsTheSelectionToPreview() {
        fourPhotos()
        runBlocking { graph.settings.setApiKey(ApiKeyType.GEMINI, "test-key") }
        show()
        openFolder()
        photo("d.jpg").performClick()
        photo("a.jpg").performClick()
        Shots.save(compose, "gallery_selected")

        compose.onNodeWithText("2장 이름 제안받기").performClick()

        compose.waitUntil(10_000) { previews.isNotEmpty() }
        assertEquals(listOf("d.jpg", "a.jpg"), previews.single().photos.map { it.name })
        assertEquals("미리보기를 열기 전에는 AI를 부르지 않는다", emptyList<String>(), namer.calls)
    }
}
