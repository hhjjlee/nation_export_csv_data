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

    private val found = listOf(
        picker("com.alphainventor.filemanager", "파일관리자 +"),
        picker("com.google.android.apps.photos", "포토"),
        picker("com.example.gallery", "갤러리"),
    )

    @Test fun pinned_comeFirst_inPinnedOrder_thenLastUsed() {
        val list = VideoSources.arrange(
            found, emptyList(), own, last = "picker:com.alphainventor.filemanager",
            pinned = listOf("picker:com.google.android.apps.photos", "system"),
        )
        assertEquals(listOf("포토", "기본 파일 선택기", "파일관리자 +", "갤러리"), list.map { it.label })
    }

    @Test fun pinned_missingApp_isIgnored() {
        val list = VideoSources.arrange(found, emptyList(), own, null, pinned = listOf("picker:gone.app", "picker:com.example.gallery"))
        assertEquals(listOf("갤러리", "파일관리자 +", "포토", "기본 파일 선택기"), list.map { it.label })
    }

    @Test fun added_withoutPicker_becomesOpenApp() {
        val list = VideoSources.arrange(found, emptyList(), own, null, added = listOf(VideoSource.OpenApp("com.example.cloud", "클라우드")))
        assertEquals(VideoSource.OpenApp("com.example.cloud", "클라우드"), list[3])
        assertEquals(5, list.size)
    }

    @Test fun added_withPicker_keepsPicker_once() {
        val list = VideoSources.arrange(found, emptyList(), own, null, added = listOf(VideoSource.OpenApp("com.google.android.apps.photos", "포토")))
        assertEquals(1, list.count { it.label == "포토" })
        assertTrue(list.first { it.label == "포토" } is VideoSource.Picker)
    }

    @Test fun pins_toggle() {
        assertEquals(listOf("a", "b"), Pins.toggle(listOf("a"), "b"))
        assertEquals(listOf("b"), Pins.toggle(listOf("a", "b"), "a"))
    }

    @Test fun pins_move() {
        assertEquals(listOf("b", "a", "c"), Pins.move(listOf("a", "b", "c"), "b", -1))
        assertEquals(listOf("a", "c", "b"), Pins.move(listOf("a", "b", "c"), "b", 1))
        assertEquals(listOf("a", "b", "c"), Pins.move(listOf("a", "b", "c"), "a", -1))
        assertEquals(listOf("a", "b", "c"), Pins.move(listOf("a", "b", "c"), "c", 1))
        assertEquals(listOf("a", "b"), Pins.move(listOf("a", "b"), "x", 1))
    }
}
