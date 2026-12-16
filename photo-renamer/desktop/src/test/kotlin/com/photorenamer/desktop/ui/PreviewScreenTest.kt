package com.photorenamer.desktop.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.photorenamer.app.ai.NamingResult
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.FakeRuleLearner
import com.photorenamer.app.testing.result
import com.photorenamer.app.ui.gallery.PreviewSession
import com.photorenamer.app.ui.preview.PreviewViewModel
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.testing.Shots
import com.photorenamer.desktop.testing.namesIn
import com.photorenamer.desktop.testing.photoFile
import com.photorenamer.desktop.testing.testGraph
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewScreenTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    /** 사진의 파일 이름 → AI의 답. 테스트마다 바꿔 끼운다. */
    private var answer: suspend (name: String) -> NamingResult = { result("제목 ${it.substringBefore('.')}") }
    private val namer = FakeNamer { answer(it) }
    private val learner = FakeRuleLearner()
    private lateinit var graph: AppGraph
    private lateinit var vm: PreviewViewModel
    private val folder: Path get() = tmp.root.toPath().resolve("여행 사진")

    private var wentBack = 0
    private var settingsOpened = 0

    @Before fun setUp() {
        photoFile(folder, "a.jpg", width = 20)
        photoFile(folder, "b.png", width = 22)
        Files.write(folder.resolve("메모.txt"), byteArrayOf(1))
        graph = testGraph(tmp.root.toPath(), namer, learner)
    }

    @After fun tearDown() = graph.close()

    /** 폴더의 사진 가운데 [names]를 골라 미리보기를 연다. */
    private fun open(vararg names: String = arrayOf("a.jpg", "b.png")) {
        graph.media.show(Source.Folder(folder))
        val all = runBlocking { graph.media.listPhotos() }
        val photos = names.map { n -> all.single { it.name == n } }
        val s = runBlocking { graph.settings.settings.first() }
        vm = graph.previewModel(PreviewSession(photos, s.rules, s.extraInstruction, titleRules = s.titleRules))
        compose.setContent {
            AppTheme { PreviewScreen(vm, graph, onBack = { wentBack++ }, onSettings = { settingsOpened++ }) }
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun history() = runBlocking { graph.history.observeAll().first() }

    @Test fun analyzing_showsProgress_thenProposals() {
        val gate = CompletableDeferred<Unit>()
        answer = { gate.await(); result("제목 ${it.substringBefore('.')}") }

        open()

        waitFor("분석 중 0 / 2")
        compose.onNodeWithText("분석이 끝나면 바꿀 수 있어요").assertIsNotEnabled()

        gate.complete(Unit)

        waitFor("2장 분석 완료")
        compose.onNodeWithTag("name:a.jpg").assertTextContains("제목 a_2026-12-10")
        compose.onNodeWithTag("name:b.png").assertTextContains("제목 b_2026-12-10")
        compose.onNodeWithText("2장 이름 바꾸기").assertExists()
        assertEquals("고른 사진만 AI로 간다", setOf("a.jpg", "b.png"), namer.calls.toSet())
        Shots.save(compose, "preview_ready")
    }

    @Test fun nothingChangesOnDisk_untilConfirm() {
        open()
        waitFor("2장 분석 완료")

        compose.onNodeWithTag("name:a.jpg").performTextReplacement("고친 이름")
        compose.waitForIdle()

        assertEquals(setOf("a.jpg", "b.png", "메모.txt"), namesIn(folder))
        assertEquals(emptyList<Any>(), history())
    }

    @Test fun confirm_renamesOnDisk_andShowsTheResult() {
        open()
        waitFor("2장 분석 완료")

        compose.onNodeWithText("2장 이름 바꾸기").performClick()

        waitFor("2장의 이름을 바꿨어요.")
        waitFor("기록 화면에서 언제든 원래 이름으로 되돌릴 수 있어요.")
        assertEquals(setOf("제목 a_2026-12-10.jpg", "제목 b_2026-12-10.png", "메모.txt"), namesIn(folder))
        assertEquals(listOf("a.jpg", "b.png"), history().sortedBy { it.id }.map { it.oldName })
        assertTrue(history().all { it.state == RecordState.RENAMED })

        compose.onNodeWithText("확인").performClick()

        assertEquals(1, wentBack)
    }

    @Test fun editingAName_changesTheFinalName() {
        open()
        waitFor("2장 분석 완료")

        compose.onNodeWithTag("name:a.jpg").performTextReplacement("부산 여행: 첫날")
        waitFor("실제 이름: 부산 여행 첫날.jpg")
        compose.onNodeWithText("2장 이름 바꾸기").performClick()

        waitFor("2장의 이름을 바꿨어요.")
        assertEquals(setOf("부산 여행 첫날.jpg", "제목 b_2026-12-10.png", "메모.txt"), namesIn(folder))
    }

    @Test fun excludedPhoto_keepsItsName() {
        open()
        waitFor("2장 분석 완료")

        compose.onNodeWithTag("include:b.png").performClick()
        compose.onNodeWithText("1장 이름 바꾸기").performClick()

        waitFor("1장의 이름을 바꿨어요.")
        assertEquals(setOf("제목 a_2026-12-10.jpg", "b.png", "메모.txt"), namesIn(folder))
    }

    @Test fun failedItem_canBeRetried() {
        var failB = true
        answer = { if (it == "b.png" && failB) throw ApiError.Server(503) else result("제목 ${it.substringBefore('.')}") }
        open()
        waitFor("2장 중 1장 실패")
        compose.onNodeWithText("AI 서버에 문제가 있어요. 잠시 후 다시 시도해 주세요.").assertExists()
        compose.onNodeWithText("1장 이름 바꾸기").assertExists()

        failB = false
        compose.onNodeWithTag("retry:b.png").performClick()

        waitFor("2장 분석 완료")
        compose.onNodeWithTag("name:b.png").assertTextContains("제목 b_2026-12-10")
    }

    @Test fun wrongKey_pointsToSettings() {
        answer = { throw ApiError.Auth(401) }

        open()

        waitFor("API 키가 올바르지 않아 분석을 멈췄어요")
        compose.onNodeWithText("설정 열기").performClick()
        assertEquals(1, settingsOpened)
        assertEquals(setOf("a.jpg", "b.png", "메모.txt"), namesIn(folder))
    }

    @Test fun correctedTitles_leadToRuleProposal_andOnlyCheckedOnesAreSaved() {
        learner.answer = { _, _ -> listOf("여행 사진은 도시 이름으로 시작한다", "날짜는 붙이지 않는다") }
        open()
        waitFor("2장 분석 완료")
        compose.onNodeWithTag("name:a.jpg").performTextReplacement("부산 첫날")
        compose.onNodeWithText("2장 이름 바꾸기").performClick()

        waitFor("이런 규칙을 찾았어요")
        assertEquals("찾기만 했을 때는 아무것도 저장되지 않는다", emptyList<String>(), runBlocking { graph.settings.titleRules() })
        assertEquals("규칙을 찾을 때는 고친 제목 글자만 간다", 1, learner.calls.single().first.size)
        Shots.save(compose, "preview_done_rules")

        compose.onNodeWithTag("rule:날짜는 붙이지 않는다").performClick()
        compose.onNodeWithText("선택한 규칙 저장").performClick()

        waitFor("규칙 1개를 저장했어요")
        assertEquals(listOf("여행 사진은 도시 이름으로 시작한다"), runBlocking { graph.settings.titleRules() })
    }

    @Test fun dismiss_savesNothing() {
        learner.answer = { _, _ -> listOf("여행 사진은 도시 이름으로 시작한다") }
        open()
        waitFor("2장 분석 완료")
        compose.onNodeWithTag("name:a.jpg").performTextReplacement("부산 첫날")
        compose.onNodeWithText("2장 이름 바꾸기").performClick()
        waitFor("이런 규칙을 찾았어요")

        compose.onNodeWithText("저장 안 함").performClick()

        compose.waitUntil(10_000) { compose.onAllNodesWithText("이런 규칙을 찾았어요").fetchSemanticsNodes().isEmpty() }
        assertEquals(emptyList<String>(), runBlocking { graph.settings.titleRules() })
    }

    @Test fun back_beforeConfirm_leavesEverythingAsItWas() {
        open()
        waitFor("2장 분석 완료")

        compose.onNodeWithText("뒤로").performClick()

        assertEquals(1, wentBack)
        assertEquals(setOf("a.jpg", "b.png", "메모.txt"), namesIn(folder))
    }

    /** 기록 파일에 쓰지 못했으면, 이름은 바뀌었어도 그 사실을 알려 준다(끄면 되돌릴 수 없게 되므로). */
    @Test fun whenTheHistoryCannotBeWritten_theScreenSaysSo() {
        graph.historyProblem.value = "기록을 파일에 남기지 못했어요."

        open()

        waitFor("기록을 파일에 남기지 못했어요.")
    }
}
