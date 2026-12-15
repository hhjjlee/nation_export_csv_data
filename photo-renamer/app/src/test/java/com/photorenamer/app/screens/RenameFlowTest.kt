package com.photorenamer.app.screens

import android.app.Activity
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.photorenamer.app.App
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import com.photorenamer.app.ui.gallery.PreviewSession
import com.photorenamer.app.ui.history.HistoryScreen
import com.photorenamer.app.ui.preview.PreviewScreen
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 미리보기 → 시스템 허용 → 이름 바꾸기 → 기록 → 되돌리기를, 진짜 화면과 진짜 앱 부품(갤러리 연동·기록 DB)으로 돌려 본다.
 * 시스템 갤러리와 허용 창은 [FakeMediaProvider]가 대신하고, 실제 시스템처럼 허용받은 사진만 고칠 수 있다.
 *
 * 사진 파일 내용은 두지 않는다. 그래서 분석은 "사진을 열 수 없어요"로 끝나고 제목은 손으로 적는다.
 * (테스트용 그래픽 엔진은 여러 스레드가 동시에 이미지를 풀면 죽기 때문이다. 이미지 축소는 BitmapImageEncoderTest가,
 * AI 응답 처리는 ProposalEngineTest·GeminiNamerTest·ClaudeNamerTest가 따로 본다.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class RenameFlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = RuntimeEnvironment.getApplication() as App
    private lateinit var gallery: FakeMediaProvider
    private val first = Uri.parse("content://media/external_primary/images/media/1")

    private var screen by mutableStateOf("preview")
    private var finished = false

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        gallery.requireConsent = true
        gallery.rows += Row(1, "IMG_1.jpg", "DCIM/Camera/", taken = 20_000)
        gallery.rows += Row(2, "IMG_2.jpg", "DCIM/Camera/", taken = 10_000)
    }

    private fun names() = gallery.rows.map { it.name }
    private fun records() = runBlocking { app.history.observeAll().first() }

    private fun waitFor(text: String) = waitUntil { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** 다른 스레드에서 끝난 일(갤러리 조회·DB 저장)이 화면 스레드로 돌아와 처리되도록, 기다리는 동안 화면 스레드의 밀린 일을 돌린다. */
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        compose.waitForIdle()
        condition()
    }

    /** 갤러리에서 사진을 모두 고르고 [이름 짓기]를 누른 직후의 미리보기 화면을 연다. */
    private fun openPreview() {
        val photos = runBlocking { app.media.listPhotos() }
        app.previewSession = PreviewSession(photos, AppSettings().rules, "")
        compose.setContent {
            PhotoRenamerTheme {
                when (screen) {
                    "preview" -> PreviewScreen(onBack = {}, onDone = { finished = true }, onOpenSettings = {})
                    else -> HistoryScreen(onBack = {})
                }
            }
        }
        // 분석이 실패로 끝나고, 손으로 적을 수 있는 칸이 나온다.
        waitFor("2장 중 2장 실패")
    }

    /** 첫 사진의 이름을 손으로 적고 [1장 이름 바꾸기]를 눌러, 시스템 허용 창이 요청된 상태까지 간다. */
    private fun typeNameAndAskToRename() {
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("스타벅스 영수증")
        waitFor("1장 이름 바꾸기")
        compose.onNodeWithText("1장 이름 바꾸기").performClick()
        waitUntil { gallery.consentRequests.size == 1 }
    }

    /** 사용자가 시스템 허용 창에 답한 것으로 한다. */
    private fun answerConsent(allow: Boolean) {
        compose.waitForIdle()
        val request = shadowOf(compose.activity).lastIntentSenderRequest
        if (allow) gallery.allowLastRequest()
        compose.runOnUiThread {
            shadowOf(compose.activity).callOnActivityResult(
                request.requestCode, if (allow) Activity.RESULT_OK else Activity.RESULT_CANCELED, null,
            )
        }
    }

    @Test fun typedName_isAppliedOnlyAfterTheUserAllows_andHistoryCanUndoIt() {
        openPreview()
        typeNameAndAskToRename()

        // 허용을 구한 것은 이름을 적은 그 사진 하나뿐이고, 아직 아무것도 바뀌지 않았다.
        assertEquals(listOf(listOf(first)), gallery.consentRequests)
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg"), names())

        answerConsent(allow = true)

        waitFor("1장의 이름을 바꿨어요.")
        assertEquals(listOf("스타벅스 영수증.jpg", "IMG_2.jpg"), names())
        assertEquals(listOf(Triple("IMG_1.jpg", "스타벅스 영수증.jpg", RecordState.RENAMED)), records().map { Triple(it.oldName, it.newName, it.state) })
        compose.onNodeWithText("확인").performClick()
        compose.waitForIdle()
        assertTrue(finished)

        // 기록 화면에서 되돌린다. 되돌리기도 시스템 허용을 다시 받는다.
        screen = "history"
        waitFor("되돌리기")
        compose.onNodeWithText("→ 스타벅스 영수증.jpg", substring = true).assertIsDisplayed()
        compose.onNodeWithText("되돌리기").performClick()
        waitUntil { gallery.consentRequests.size == 2 }
        assertEquals(listOf(first), gallery.consentRequests[1])
        assertEquals("스타벅스 영수증.jpg", names()[0])

        answerConsent(allow = true)

        waitFor("되돌림")
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg"), names())
        assertEquals(listOf(RecordState.REVERTED), records().map { it.state })
    }

    @Test fun whenTheUserDoesNotAllow_nothingIsRenamedOrRecorded() {
        openPreview()
        typeNameAndAskToRename()

        answerConsent(allow = false)

        waitFor("허용하지 않아서 이름을 바꾸지 않았어요.")
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg"), names())
        assertEquals(0, records().size)
        // 미리보기는 그대로 남아 다시 시도할 수 있다.
        compose.onNodeWithText("1장 이름 바꾸기").assertIsDisplayed()
    }
}
