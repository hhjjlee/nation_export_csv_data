package com.subtitlemaker.app.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "동영상 가져오기" 목록: 파일 관리자 앱에서 바로 고를 수 있게 한다. */
class VideoSourcesTest {
    private val own = "com.subtitlemaker.app"
    private fun picker(pkg: String, label: String, variant: PickVariant = PickVariant.GET_CONTENT_VIDEO, activity: String = "$pkg.Pick") =
        VideoSource.Picker(pkg, activity, label, variant)

    @Test fun fileManagersFirst_thenOtherPickers_thenOpenApp_thenSystem() {
        val list = VideoSources.arrange(
            found = listOf(
                picker("com.google.android.apps.photos", "포토"),
                picker("com.alphainventor.filemanager", "파일관리자 +"),
                picker("com.android.documentsui", "파일"),
            ),
            fileManagers = listOf(VideoSource.OpenApp("com.sec.android.app.myfiles", "내 파일")),
            ownPackage = own,
            last = null,
        )
        assertEquals(listOf("파일관리자 +", "포토", "내 파일", "기본 파일 선택기"), list.map { it.label })
        assertTrue(list.last() is VideoSource.System)
    }

    // 같은 앱이 여러 방식으로 잡히면 하나만, 동영상만 고르는 방식으로 남긴다.
    @Test fun sameAppFoundTwice_keptOnce_withBestVariant() {
        val list = VideoSources.arrange(
            found = listOf(
                picker("com.alphainventor.filemanager", "파일관리자 +", PickVariant.GET_CONTENT_ANY, "a.Any"),
                picker("com.alphainventor.filemanager", "파일관리자 +", PickVariant.GET_CONTENT_VIDEO, "a.Video"),
            ),
            fileManagers = listOf(VideoSource.OpenApp("com.alphainventor.filemanager", "파일관리자 +")),
            ownPackage = own,
            last = null,
        )
        assertEquals(2, list.size)
        val p = list.first() as VideoSource.Picker
        assertEquals(PickVariant.GET_CONTENT_VIDEO, p.variant)
        assertEquals("a.Video", p.activity)
    }

    @Test fun ownApp_isNeverListed() {
        val list = VideoSources.arrange(listOf(picker(own, "자막 번역기")), emptyList(), own, null)
        assertEquals(listOf("기본 파일 선택기"), list.map { it.label })
    }

    @Test fun lastUsed_comesFirst() {
        val found = listOf(picker("com.alphainventor.filemanager", "파일관리자 +"), picker("com.google.android.apps.photos", "포토"))
        assertEquals("포토", VideoSources.arrange(found, emptyList(), own, "picker:com.google.android.apps.photos").first().label)
        assertEquals("기본 파일 선택기", VideoSources.arrange(found, emptyList(), own, "system").first().label)
        assertEquals("파일관리자 +", VideoSources.arrange(found, emptyList(), own, "picker:gone.app").first().label)
    }
}
