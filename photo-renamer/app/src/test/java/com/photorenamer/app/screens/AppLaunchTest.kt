package com.photorenamer.app.screens

import android.Manifest
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.photorenamer.app.MainActivity
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import org.junit.After
import org.junit.Assert.assertEquals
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
 * 진짜 앱(MainActivity)을 기기 없이 띄워서, 켜자마자 죽지 않는지와 화면 사이의 이동을 본다.
 * 시스템 갤러리는 [FakeMediaProvider]가 대신한다.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class AppLaunchTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        val gallery = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        gallery.rows += Row(1, "Screenshot_1.png", "Pictures/Screenshots/", modified = 30)
        gallery.rows += Row(2, "IMG_2.jpg", "DCIM/Camera/", taken = 20_000)
        gallery.rows += Row(3, "IMG_3.jpg", "DCIM/Camera/", taken = 10_000)
    }

    @After fun tearDown() {
        scenario?.close()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun allowPhotos() = shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)

    private fun waitFor(text: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun firstLaunch_asksForPhotoAccess_andShowsThePhotosOnceAllowed() {
        launch()

        waitFor("사진 접근 권한이 필요해요")
        compose.onNodeWithText("사진 접근 허용").assertIsDisplayed()

        // 앱이 켜지면서 시스템에 권한을 요청했다. 사용자가 허용한 것으로 한다.
        scenario!!.onActivity { activity ->
            val request = shadowOf(activity).lastRequestedPermission
            assertEquals(
                listOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                    Manifest.permission.ACCESS_MEDIA_LOCATION,
                ),
                request.requestedPermissions.toList(),
            )
            allowPhotos()
            activity.onRequestPermissionsResult(
                request.requestCode,
                request.requestedPermissions,
                intArrayOf(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_GRANTED),
            )
        }

        waitFor("IMG_2.jpg")
        compose.onNodeWithText("Screenshot_1.png").assertIsDisplayed()
        compose.onNodeWithText("IMG_3.jpg").assertIsDisplayed()
        compose.onNodeWithText("전체 3").assertIsDisplayed()
        compose.onNodeWithText("Screenshots 1").assertIsDisplayed()
        compose.onNodeWithText("Camera 2").assertIsDisplayed()
    }

    @Test fun choosingPhotos_thenNamingWithoutAnApiKey_leadsToSettings_andBack() {
        allowPhotos()
        launch()
        waitFor("IMG_2.jpg")

        compose.onNodeWithText("IMG_2.jpg").performClick()
        compose.onNodeWithText("IMG_3.jpg").performClick()
        waitFor("2장 선택됨")
        compose.onNodeWithText("고른 사진을 작게 줄여 Gemini(Google)에 보내 제목을 지어요.").assertIsDisplayed()

        compose.onNodeWithText("이름 짓기").performClick()
        waitFor("API 키가 필요해요")
        compose.onNodeWithText("제목을 지으려면 설정에 Gemini API 키를 넣어야 해요.").assertIsDisplayed()

        compose.onNodeWithText("설정 열기").performClick()
        waitFor("제목 엔진")
        compose.onNodeWithText("Gemini API 키").assertIsDisplayed()

        compose.onNodeWithContentDescription("뒤로").performClick()
        waitFor("사진 이름 정리")
        // 설정에 다녀와도 고른 사진은 그대로다.
        compose.onNodeWithText("2장 선택됨").assertIsDisplayed()
    }

    @Test fun albumChip_showsOnlyThatFolder() {
        allowPhotos()
        launch()
        waitFor("IMG_2.jpg")

        compose.onNodeWithText("Screenshots 1").performClick()

        compose.waitUntil(10_000) { compose.onAllNodesWithText("IMG_2.jpg").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Screenshot_1.png").assertIsDisplayed()
    }

    @Test fun history_opensEmpty_andComesBack() {
        allowPhotos()
        launch()
        waitFor("IMG_2.jpg")

        compose.onNodeWithText("기록").performClick()
        waitFor("아직 바꾼 기록이 없어요.")

        compose.onNodeWithContentDescription("뒤로").performClick()
        waitFor("IMG_2.jpg")
    }
}
