package com.photorenamer.app.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.photorenamer.app.MainActivity
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.FakeSharingProvider
import com.photorenamer.app.testing.FakeSharingProvider.Item
import com.photorenamer.app.testing.TestApp
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
 * 다른 앱의 "공유"로 진짜 앱(MainActivity)을 띄워, 넘겨받은 사진이 미리보기를 거쳐 이름이 바뀌거나 사본으로 저장되기까지를 본다.
 * 시스템 갤러리는 [FakeMediaProvider], 사진을 넘겨주는 앱은 [FakeSharingProvider]가 대신하고,
 * 제목 엔진과 설정 저장만 [TestApp]이 테스트용으로 바꿔 끼운다. 원본 찾기·사본 저장·기록은 진짜 코드다.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi", application = TestApp::class)
class ShareFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private var scenario: ActivityScenario<MainActivity>? = null

    private val app get() = RuntimeEnvironment.getApplication() as TestApp
    private lateinit var gallery: FakeMediaProvider
    private lateinit var other: FakeSharingProvider

    private val today = LocalDate.now().toString()

    @Before fun setUp() {
        gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        gallery.requireConsent = true
        other = Robolectric.setupContentProvider(FakeSharingProvider::class.java, "com.other.files")
    }

    @After fun tearDown() {
        scenario?.close()
    }

    private fun allowPhotos() = shadowOf(RuntimeEnvironment.getApplication())
        .grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)

    private fun haveKey() = runBlocking { app.settings.setApiKey(ApiKeyType.GEMINI, "dummy-value-123") }

    /** 진짜로 열리는 작은 JPEG. 사본을 저장할 때 이미지인지 확인하므로 진짜여야 한다. */
    private fun jpeg(): File {
        val file = tmp.newFile()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return file
    }

    private fun junk(): File = tmp.newFile().apply { writeBytes(ByteArray(64) { it.toByte() }) }

    private fun share(vararg uris: String): Intent {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, MainActivity::class.java).setType("image/*")
        return if (uris.size == 1) {
            intent.setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse(uris[0]))
        } else {
            intent.setAction(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.map(Uri::parse)))
        }
    }

    private fun launch(intent: Intent) {
        scenario = ActivityScenario.launch(intent)
    }

    private fun waitFor(text: String) = waitUntil { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun waitFor(text: String, substring: Boolean) =
        waitUntil { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    /** 다른 스레드에서 끝난 일(갤러리 조회·DB 저장)이 화면 스레드로 돌아와 처리되도록, 기다리는 동안 화면 스레드의 밀린 일을 돌린다. */
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        compose.waitForIdle()
        condition()
    }

    private fun records() = runBlocking { app.history.observeAll().first() }

    // ── 공유 목록에 뜨는지 ─────────────────────────────────────

    private fun offeredFor(action: String, type: String): Boolean {
        val context = RuntimeEnvironment.getApplication()
        val found = context.packageManager.queryIntentActivities(Intent(action).setType(type).setPackage(context.packageName), 0)
        return found.any { it.activityInfo.name == MainActivity::class.java.name }
    }

    @Test fun theAppOffersItselfWhenImagesAreShared_andOnlyThen() {
        assertTrue(offeredFor(Intent.ACTION_SEND, "image/png"))
        assertTrue(offeredFor(Intent.ACTION_SEND, "image/jpeg"))
        assertTrue(offeredFor(Intent.ACTION_SEND_MULTIPLE, "image/*"))
        assertEquals(false, offeredFor(Intent.ACTION_SEND, "video/mp4"))
        assertEquals(false, offeredFor(Intent.ACTION_SEND, "text/plain"))
        assertEquals(false, offeredFor(Intent.ACTION_SEND_MULTIPLE, "application/pdf"))
    }

    // ── 원본이 없는 사진: 사본으로 저장 ────────────────────────

    @Test fun photoWithoutAnOriginal_isSavedAsACopy_withNoSystemPrompt_andTheAppGoesHome() {
        allowPhotos()
        haveKey()
        val source = jpeg()
        val shared = other.put("content://com.other.files/photos/1", Item(source, "KakaoTalk_1.jpg"))

        launch(share(shared))

        waitFor("1장 분석 완료")
        compose.onNodeWithText("새 이름 미리보기").assertIsDisplayed()
        compose.onNodeWithText("KakaoTalk_1.jpg").assertIsDisplayed()
        compose.onNodeWithText("사본으로 저장").assertIsDisplayed()
        compose.onNodeWithText("갤러리에 원본이 없는 1장은 'Pictures/사진 이름 정리'에 새 이름으로 저장돼요.").assertIsDisplayed()
        // 아직 아무것도 저장되지 않았다.
        assertTrue(gallery.rows.isEmpty())

        compose.onNodeWithText("1장 저장").performClick()

        waitFor("1장을 사본으로 저장했어요.")
        assertTrue(gallery.consentRequests.isEmpty())
        val saved = gallery.rows.single()
        assertEquals("모임 안내_$today.jpg", saved.name)
        assertEquals(CopyFolder.PATH, saved.path)
        assertArrayEquals(source.readBytes(), saved.file!!.readBytes())
        assertEquals(
            listOf(Triple("KakaoTalk_1.jpg", "모임 안내_$today.jpg", RecordState.COPIED)),
            records().map { Triple(it.oldName, it.newName, it.state) },
        )

        compose.onNodeWithText("확인").performClick()

        // 홈(갤러리)으로 간다. 방금 저장한 사본이 보인다.
        waitFor("모임 안내_$today.jpg")
        compose.onNodeWithText("사진 이름 정리").assertIsDisplayed()
    }

    // ── 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 갤러리 사진 ──

    /**
     * 이 앱은 갤러리 사진을 자기 권한으로 읽을 수 있어서, 다른 앱이 사진 번호만 적어 보내도 읽을 수 있다.
     * 보낸 앱이 읽을 권한을 함께 넘겨주지 않았다면 사용자가 고른 사진인지 알 수 없으니, 먼저 물어본다.
     * 답하기 전에는 사진을 읽지도, AI에 보내지도 않는다.
     */
    @Test fun galleryPhoto_theSenderGaveNoReadAccessTo_isNotReadOrSent_untilTheUserSaysContinue() {
        allowPhotos()
        haveKey()
        gallery.rows += Row(7, "IMG_7.jpg", "DCIM/Camera/", file = jpeg())
        val shared = "content://media/external/images/media/7"
        app.sharedWithoutReadAccess += shared

        launch(share(shared))

        waitFor("직접 보낸 사진이 맞나요?")
        assertTrue((app.namer as FakeNamer).calls.isEmpty())

        compose.onNodeWithText("계속").performClick()

        waitFor("1장 분석 완료")
        compose.onNodeWithText("IMG_7.jpg").assertIsDisplayed()
    }

    @Test fun galleryPhoto_theSenderGaveNoReadAccessTo_whenTheUserCancels_goesHomeWithoutSendingAnything() {
        allowPhotos()
        haveKey()
        gallery.rows += Row(7, "IMG_7.jpg", "DCIM/Camera/", file = jpeg())
        val shared = "content://media/external/images/media/7"
        app.sharedWithoutReadAccess += shared

        launch(share(shared))
        waitFor("직접 보낸 사진이 맞나요?")
        compose.onNodeWithText("취소").performClick()

        waitFor("사진 이름 정리")
        assertTrue((app.namer as FakeNamer).calls.isEmpty())
        assertTrue(gallery.consentRequests.isEmpty())
        assertEquals("IMG_7.jpg", gallery.rows.single().name)
    }

    // ── 갤러리에 원본이 있는 사진: 그 자리에서 이름만 ──────────

    @Test fun photoThatIsInTheGallery_isRenamedInPlace_afterTheSystemPrompt() {
        allowPhotos()
        haveKey()
        gallery.rows += Row(7, "IMG_7.jpg", "DCIM/Camera/", taken = 1_797_000_000_000)

        launch(share("content://media/external/images/media/7"))

        waitFor("1장 분석 완료")
        compose.onNodeWithText("IMG_7.jpg").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("사본으로 저장").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("갤러리에 원본이 없는", substring = true).fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("1장 이름 바꾸기").performClick()

        // 원본의 이름을 바꾸는 일은 지금처럼 시스템의 허용을 받는다. 허용을 구한 것은 갤러리의 그 사진이다.
        waitUntil { gallery.consentRequests.size == 1 }
        assertEquals(listOf(Uri.parse("content://media/external_primary/images/media/7")), gallery.consentRequests[0])
        assertEquals("IMG_7.jpg", gallery.rows.single().name)

        compose.waitForIdle()
        scenario!!.onActivity { activity ->
            val request = shadowOf(activity).lastIntentSenderRequest
            gallery.allowLastRequest()
            shadowOf(activity).callOnActivityResult(request.requestCode, Activity.RESULT_OK, null)
        }

        waitFor("1장의 이름을 바꿨어요.")
        val renamed = gallery.rows.single()
        assertTrue(renamed.name!!.startsWith("모임 안내_") && renamed.name!!.endsWith(".jpg"))
        assertEquals(listOf(RecordState.RENAMED), records().map { it.state })
    }

    @Test fun originalsAndCopies_canArriveTogether() {
        allowPhotos()
        haveKey()
        gallery.rows += Row(7, "IMG_7.jpg", "DCIM/Camera/", taken = 1_797_000_000_000)
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))

        launch(share("content://media/external/images/media/7", shared))

        waitFor("2장 분석 완료")
        compose.onNodeWithText("IMG_7.jpg").assertIsDisplayed()
        compose.onNodeWithText("KakaoTalk_1.jpg").assertIsDisplayed()
        compose.onNodeWithText("2장 이름 바꾸기·저장").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithText("사본으로 저장").fetchSemanticsNodes().size)
    }

    // ── 사진 접근 권한이 없을 때 ───────────────────────────────

    @Test fun withoutPhotoAccess_itAsksOnce_andADenialStillLetsThePhotoInAsACopy() {
        haveKey()
        gallery.denyQueries = true
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))

        launch(share(shared))

        // 공유로 켜졌을 때는 홈을 거치지 않으므로, 권한을 묻는 것은 이 화면 하나다. 답을 받을 때까지 기다린다.
        waitFor("사진 1장을 확인하는 중…")
        assertTrue(compose.onAllNodesWithText("새 이름 미리보기").fetchSemanticsNodes().isEmpty())
        scenario!!.onActivity { activity ->
            val request = shadowOf(activity).lastRequestedPermission
            assertTrue(Manifest.permission.READ_MEDIA_IMAGES in request.requestedPermissions)
            assertTrue(Manifest.permission.ACCESS_MEDIA_LOCATION in request.requestedPermissions)
            activity.onRequestPermissionsResult(
                request.requestCode, request.requestedPermissions,
                IntArray(request.requestedPermissions.size) { PackageManager.PERMISSION_DENIED },
            )
        }

        waitFor("1장 분석 완료")
        compose.onNodeWithText("사본으로 저장").assertIsDisplayed()
        compose.onNodeWithText(
            "갤러리에 원본이 없는 1장은 'Pictures/사진 이름 정리'에 새 이름으로 저장돼요. " +
                "모든 사진 접근을 허용하면 갤러리 사진은 사본 없이 이름만 바꿀 수 있어요.",
        ).assertIsDisplayed()
    }

    // ── API 키가 없을 때 ───────────────────────────────────────

    @Test fun withoutAnApiKey_itLeadsToSettings_andGoesOnAfterTheKeyIsSaved() {
        allowPhotos()
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))

        launch(share(shared))

        waitFor("API 키가 필요해요")
        compose.onNodeWithText("제목을 지으려면 설정에 Gemini API 키를 넣어야 해요.").assertIsDisplayed()

        compose.onNodeWithText("설정 열기").performClick()
        waitFor("제목 엔진")
        haveKey()
        compose.onNodeWithContentDescription("뒤로").performClick()

        waitFor("1장 분석 완료")
        compose.onNodeWithText("KakaoTalk_1.jpg").assertIsDisplayed()
    }

    @Test fun closingTheApiKeyDialog_goesHome() {
        allowPhotos()
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))
        launch(share(shared))
        waitFor("API 키가 필요해요")

        compose.onNodeWithText("닫기").performClick()

        waitFor("사진이 없어요.")
        compose.onNodeWithText("사진 이름 정리").assertIsDisplayed()
    }

    // ── 받을 수 없는 것 ────────────────────────────────────────

    @Test fun whenNothingSharedIsAnImage_itSaysSo_andGoesHome() {
        allowPhotos()
        haveKey()
        val shared = other.put("content://com.other.files/docs/1", Item(junk(), "notes.txt", mime = "text/plain"))

        launch(share(shared))

        waitFor("받을 수 있는 사진이 없어요")
        assertTrue(gallery.rows.isEmpty())

        compose.onNodeWithText("홈으로").performClick()

        waitFor("사진이 없어요.")
        compose.onNodeWithText("사진 이름 정리").assertIsDisplayed()
    }

    @Test fun whatCouldNotBeTaken_isMentionedOnce_inThePreview() {
        allowPhotos()
        haveKey()
        val photo = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))
        val text = other.put("content://com.other.files/docs/1", Item(junk(), "notes.txt", mime = "text/plain"))

        launch(share(photo, text))

        waitFor("1장 분석 완료")
        waitFor("이미지가 아니거나 열 수 없는 1개는 받지 않았어요.")
    }

    // ── 앱이 떠 있을 때 또 넘겨받으면 ──────────────────────────

    @Test fun aNewShare_replacesThePreviewOnScreen_andBackGoesHome() {
        allowPhotos()
        haveKey()
        val first = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))
        val second = other.put("content://com.other.files/photos/2", Item(junk(), "Download_2.png", mime = "image/png"))
        launch(share(first))
        waitFor("1장 분석 완료")

        scenario!!.onActivity { it.onNewIntent(share(second)) }

        waitFor("Download_2.png")
        waitFor("1장 분석 완료")
        assertTrue(compose.onAllNodesWithText("KakaoTalk_1.jpg").fetchSemanticsNodes().isEmpty())

        compose.onNodeWithContentDescription("뒤로").performClick()

        // 앞의 미리보기로 돌아가지 않고 홈으로 간다.
        waitFor("사진이 없어요.")
        assertTrue(compose.onAllNodesWithText("새 이름 미리보기").fetchSemanticsNodes().isEmpty())
    }

    /** 홈에서 사진을 고르던 중에 넘겨받아도, 넘겨받은 일을 마치고 돌아오면 고른 사진이 그대로다. */
    @Test fun aShareWhileTheAppIsOpen_keepsTheHomeScreenUnderneath() {
        allowPhotos()
        haveKey()
        gallery.rows += Row(7, "IMG_7.jpg", "DCIM/Camera/", taken = 1_797_000_000_000)
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitFor("IMG_7.jpg")
        compose.onNodeWithText("IMG_7.jpg").performClick()
        waitFor("1장 선택됨")

        scenario!!.onActivity { it.onNewIntent(share(shared)) }

        waitFor("1장 분석 완료")
        compose.onNodeWithText("KakaoTalk_1.jpg").assertIsDisplayed()

        compose.onNodeWithContentDescription("뒤로").performClick()

        waitFor("1장 선택됨")
    }

    /** 공유로 켜졌을 때 폰의 뒤로 가기는 앱을 닫지 않고 홈으로 간다. */
    @Test fun whenOpenedByAShare_theSystemBackButtonGoesHome() {
        allowPhotos()
        haveKey()
        val shared = other.put("content://com.other.files/photos/1", Item(junk(), "KakaoTalk_1.jpg"))
        launch(share(shared))
        waitFor("1장 분석 완료")

        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        waitFor("사진이 없어요.")
        compose.onNodeWithText("사진 이름 정리").assertIsDisplayed()
        scenario!!.onActivity { assertEquals(false, it.isFinishing) }
    }
}
