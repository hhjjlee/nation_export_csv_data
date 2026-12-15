package com.photorenamer.app.screens

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import com.photorenamer.app.MainActivity
import com.photorenamer.app.learn.TitleCorrection
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.FakeSharingProvider
import com.photorenamer.app.testing.FakeSharingProvider.Item
import com.photorenamer.app.testing.TestApp
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 진짜 앱(MainActivity)에서: AI의 이름을 고쳐서 저장 → 결과 창이 규칙을 제안 → 고른 규칙만 설정에 저장 →
 * 설정 화면에 보임 → 다음 사진의 제목을 지을 때 그 규칙이 AI에게 전달됨.
 * 제목 엔진과 규칙 엔진은 [TestApp]의 가짜다(실제 AI가 뽑는 규칙의 품질은 여기서 확인할 수 없다).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi", application = TestApp::class)
class RuleLearningFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val app get() = RuntimeEnvironment.getApplication() as TestApp
    private lateinit var gallery: FakeMediaProvider
    private lateinit var other: FakeSharingProvider
    private val today = LocalDate.now().toString()

    private val receipt = "모임 안내는 누구의 모임인지 앞에 쓴다"
    private val second = "안내문은 장소를 뒤에 붙인다"

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        other = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "com.other.files")
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)
        runBlocking { app.settings.setApiKey(ApiKeyType.GEMINI, "dummy-value-123") }
        app.learner.answer = { _, _ -> listOf(receipt, second) }
    }

    @After fun tearDown() {
        scenario?.close()
    }

    private fun jpeg(): File {
        val file = tmp.newFile()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun share(uri: String): Intent = Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)
        .setAction(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))

    private fun waitFor(text: String) = waitUntil { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        compose.waitForIdle()
        condition()
    }

    private fun savedRules() = runBlocking { app.settings.titleRules() }

    /** 다른 앱에서 사진 한 장을 넘겨받아 미리보기까지 간다. */
    private fun openPreviewOf(name: String, number: Int) {
        val shared = other.put("content://com.other.files/photos/$number", Item(jpeg(), name))
        if (scenario == null) scenario = ActivityScenario.launch(share(shared)) else scenario!!.onActivity { it.onNewIntent(share(shared)) }
        waitFor("1장 분석 완료")
    }

    @Test fun fixingAName_proposesRules_andOnlyTheChosenOneIsSavedAndUsedNextTime() {
        openPreviewOf("KakaoTalk_1.jpg", 1)

        // AI가 지은 "모임 안내"를 "동창 모임 안내"로 고친다.
        compose.onNode(hasSetTextAction()).performTextReplacement("동창 모임 안내_$today")
        waitFor("1장 저장")
        compose.onNodeWithText("1장 저장").performClick()

        // 결과는 그대로 보이고, 그 아래에 찾은 규칙이 나온다.
        waitFor("1장을 사본으로 저장했어요.")
        waitFor("이런 규칙을 찾았어요")
        assertEquals("동창 모임 안내_$today.jpg", gallery.rows.single().name)
        // AI에게 보낸 것은 제목 글자뿐이다.
        assertEquals(listOf(listOf(TitleCorrection("모임 안내", "동창 모임 안내"))), app.learner.calls.map { it.first })
        // 아직 고르지 않았으니 저장된 규칙은 없다.
        assertEquals(emptyList<String>(), savedRules())

        // 두 번째 규칙은 빼고 저장한다.
        compose.onNodeWithText(second).performScrollTo().performClick()
        compose.onNodeWithText("선택한 규칙 저장").performScrollTo().performClick()

        waitFor("규칙 1개를 저장했어요. 설정의 '이름 규칙'에서 고치거나 지울 수 있어요.")
        assertEquals(listOf(receipt), savedRules())
        compose.onNodeWithText("확인").performClick()

        // 홈 → 설정에 그 규칙이 보인다.
        waitFor("동창 모임 안내_$today.jpg")
        compose.onNodeWithContentDescription("설정").performClick()
        waitFor("이름 규칙")
        compose.onNodeWithText(receipt).performScrollTo().assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText(second).fetchSemanticsNodes().isEmpty())

        // 다음 사진의 제목을 지을 때 저장된 규칙이 AI에게 전달된다.
        openPreviewOf("KakaoTalk_2.jpg", 2)
        assertEquals(listOf(receipt), (app.namer as FakeNamer).titleRules.last())
    }

    @Test fun choosingNotToSave_keepsTheRulesEmpty() {
        openPreviewOf("KakaoTalk_1.jpg", 1)
        compose.onNode(hasSetTextAction()).performTextReplacement("동창 모임 안내_$today")
        waitFor("1장 저장")
        compose.onNodeWithText("1장 저장").performClick()
        waitFor("이런 규칙을 찾았어요")

        compose.onNodeWithText("저장 안 함").performScrollTo().performClick()
        compose.waitForIdle()

        assertTrue(compose.onAllNodesWithText("이런 규칙을 찾았어요").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("1장을 사본으로 저장했어요.").assertIsDisplayed()
        assertEquals(emptyList<String>(), savedRules())
    }

    @Test fun closingTheResultWithoutChoosing_savesNothing() {
        openPreviewOf("KakaoTalk_1.jpg", 1)
        compose.onNode(hasSetTextAction()).performTextReplacement("동창 모임 안내_$today")
        waitFor("1장 저장")
        compose.onNodeWithText("1장 저장").performClick()
        waitFor("이런 규칙을 찾았어요")

        compose.onNodeWithText("확인").performClick()

        waitFor("동창 모임 안내_$today.jpg")
        assertEquals(emptyList<String>(), savedRules())
    }

    @Test fun withoutFixingAnyName_noRuleIsSearchedFor() {
        openPreviewOf("KakaoTalk_1.jpg", 1)

        compose.onNodeWithText("1장 저장").performClick()

        waitFor("1장을 사본으로 저장했어요.")
        compose.waitForIdle()
        assertTrue(app.learner.calls.isEmpty())
        assertTrue(compose.onAllNodesWithText("이런 규칙을 찾았어요").fetchSemanticsNodes().isEmpty())
    }

    /** 체크를 푼 뒤 화면이 돌아가도(액티비티가 다시 만들어져도) 풀린 채로 남고, 그 규칙은 저장되지 않는다. */
    @Test fun anUncheckedRule_staysUnchecked_whenTheScreenRotates() {
        openPreviewOf("KakaoTalk_1.jpg", 1)
        compose.onNode(hasSetTextAction()).performTextReplacement("동창 모임 안내_$today")
        waitFor("1장 저장")
        compose.onNodeWithText("1장 저장").performClick()
        waitFor("이런 규칙을 찾았어요")
        compose.onNodeWithText(second).performScrollTo().performClick()
        compose.onNodeWithText(second).assertIsOff()

        scenario!!.recreate()

        waitFor("이런 규칙을 찾았어요")
        compose.onNodeWithText(second).performScrollTo().assertIsOff()
        compose.onNodeWithText(receipt).performScrollTo().assertIsOn()
        compose.onNodeWithText("선택한 규칙 저장").performScrollTo().performClick()
        waitFor("규칙 1개를 저장했어요. 설정의 '이름 규칙'에서 고치거나 지울 수 있어요.")
        assertEquals(listOf(receipt), savedRules())
    }

    /** 규칙 엔진이 실패해도 이름 바꾸기 결과는 그대로 보이고 앱은 계속 쓸 수 있다. */
    @Test fun whenTheRuleEngineFails_theResultStays_andTheAppGoesOn() {
        app.learner.answer = { _, _ -> throw com.photorenamer.app.net.ApiError.RateLimited(null) }
        openPreviewOf("KakaoTalk_1.jpg", 1)
        compose.onNode(hasSetTextAction()).performTextReplacement("동창 모임 안내_$today")
        waitFor("1장 저장")
        compose.onNodeWithText("1장 저장").performClick()

        waitFor("1장을 사본으로 저장했어요.")
        waitUntil { compose.onAllNodesWithText("고친 이름에서 규칙을 찾지 못했어요.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("동창 모임 안내_$today.jpg", gallery.rows.single().name)
        compose.onNodeWithText("확인").performClick()
        waitFor("동창 모임 안내_$today.jpg")
    }
}
