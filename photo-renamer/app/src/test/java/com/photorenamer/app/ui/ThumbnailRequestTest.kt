package com.photorenamer.app.ui

import coil3.request.CachePolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 작은 그림을 기억해 두고 다시 써도 되는 주소와 안 되는 주소. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThumbnailRequestTest {
    private val context get() = RuntimeEnvironment.getApplication()

    /** 갤러리 사진의 주소는 사진마다 하나라서, 한 번 그린 작은 그림을 기억해 두고 다시 쓴다. */
    @Test fun galleryPhoto_isRemembered() {
        for (uri in listOf("content://media/external_primary/images/media/7", "content://0@media/external/images/media/7")) {
            for (readOriginal in listOf(false, true)) {
                assertEquals(uri, CachePolicy.ENABLED, thumbnailRequest(context, uri, readOriginal).memoryCachePolicy)
            }
        }
    }

    /**
     * 다른 앱이 넘겨준 주소는 같은 주소로 다른 사진이 올 수 있다(늘 같은 임시 파일로 공유하는 앱).
     * 예전 그림을 다시 쓰면, 미리보기에 보이는 사진과 실제로 분석·저장되는 사진이 달라진다.
     */
    @Test fun photoHandedOverByAnotherApp_isNotRemembered() {
        for (readOriginal in listOf(false, true)) {
            val request = thumbnailRequest(context, "content://com.other.files/cache/share.jpg", readOriginal)
            assertEquals(CachePolicy.DISABLED, request.memoryCachePolicy)
        }
    }
}
