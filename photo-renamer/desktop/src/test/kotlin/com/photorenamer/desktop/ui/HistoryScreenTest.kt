package com.photorenamer.desktop.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.rename.PlannedRename
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.testing.Shots
import com.photorenamer.desktop.testing.namesIn
import com.photorenamer.desktop.testing.photoFile
import com.photorenamer.desktop.testing.testGraph
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private lateinit var graph: AppGraph
    private val folder: Path get() = tmp.root.toPath().resolve("여행 사진")
    private var wentBack = 0

    @Before fun setUp() {
        photoFile(folder, "a.jpg", width = 20)
        photoFile(folder, "b.png", width = 22)
        photoFile(folder, "c.jpg", width = 24)
        graph = testGraph(tmp.root.toPath())
    }

    @After fun tearDown() = graph.close()

    /** 앱이 실제로 이름을 바꾼 것처럼 한 묶음을 만든다(옛 이름 → 새 이름). */
    private fun renamed(vararg pairs: Pair<String, String>) {
        graph.media.show(Source.Folder(folder))
        val photos = runBlocking { graph.media.listPhotos() }
        val plans = pairs.map { (old, new) -> PlannedRename(photos.single { it.name == old }.uri, old, new) }
        val outcomes = runBlocking { RenameExecutor(graph.media, graph.history).rename(plans) }
        check(outcomes.all { it is RenameOutcome.Renamed }) { outcomes }
    }

    private fun show() = compose.setContent {
        AppTheme { HistoryScreen(graph.historyModel(), graph, onBack = { wentBack++ }) }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun states() = runBlocking { graph.history.observeAll().first() }.sortedBy { it.id }.map { it.state }

    @Test fun empty_saysSo() {
        show()

        waitFor("아직 바꾼 기록이 없어요.")
        compose.onNodeWithText("뒤로").performClick()
        assertEquals(1, wentBack)
    }

    @Test fun undoBatch_restoresNamesOnDisk() {
        renamed("a.jpg" to "부산 바다.jpg", "b.png" to "영수증.png")
        show()
        waitFor("→ 부산 바다.jpg")
        Shots.save(compose, "history")

        compose.onNodeWithText("모두 되돌리기").performClick()

        waitFor("2장을 원래 이름으로 되돌렸어요.")
        assertEquals(setOf("a.jpg", "b.png", "c.jpg"), namesIn(folder))
        assertEquals(listOf(RecordState.REVERTED, RecordState.REVERTED), states())
        compose.waitUntil(10_000) { compose.onAllNodesWithText("되돌림").fetchSemanticsNodes().size == 2 }
    }

    @Test fun undoOne_restoresJustThatPhoto() {
        renamed("a.jpg" to "부산 바다.jpg", "b.png" to "영수증.png")
        show()
        waitFor("→ 영수증.png")

        compose.onNodeWithTag("undo:영수증.png").performClick()

        waitFor("1장을 원래 이름으로 되돌렸어요.")
        assertEquals(setOf("부산 바다.jpg", "b.png", "c.jpg"), namesIn(folder))
    }

    @Test fun undoOfDeletedFile_marksItMissing() {
        renamed("a.jpg" to "부산 바다.jpg")
        Files.delete(folder.resolve("부산 바다.jpg"))
        show()
        waitFor("→ 부산 바다.jpg")

        compose.onNodeWithTag("undo:부산 바다.jpg").performClick()

        waitFor("1장은 파일을 찾을 수 없어요.")
        waitFor("파일 없음")
        assertEquals(listOf(RecordState.MISSING), states())
        assertEquals("다른 파일은 건드리지 않는다", setOf("b.png", "c.jpg"), namesIn(folder))
    }

    @Test fun clear_removesRecords_notFiles() {
        renamed("a.jpg" to "부산 바다.jpg")
        show()
        waitFor("→ 부산 바다.jpg")

        compose.onNodeWithText("기록 지우기").performClick()
        waitFor("기록을 지울까요?")
        compose.onNodeWithText("지우기").performClick()

        waitFor("아직 바꾼 기록이 없어요.")
        assertEquals(emptyList<RecordState>(), states())
        assertEquals(setOf("부산 바다.jpg", "b.png", "c.jpg"), namesIn(folder))
    }
}
