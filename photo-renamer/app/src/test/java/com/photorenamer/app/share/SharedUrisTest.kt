package com.photorenamer.app.share

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 넘겨받은 주소가 시스템 갤러리의 어느 사진을 가리키는지 읽어 낸다. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedUrisTest {
    private fun id(uri: String, ownUser: Int = 0) = SharedUris.galleryImageId(Uri.parse(uri), ownUser)

    @Test fun galleryPhotoAddress() {
        assertEquals(7L, id("content://media/external/images/media/7"))
        assertEquals(7L, id("content://media/external_primary/images/media/7"))
        assertEquals(7L, id("content://media/1a2b-3c4d/images/media/7"))
    }

    /** 삼성 폰 등은 주소 앞에 사용자 번호를 붙인다. 이 앱이 도는 사용자와 같을 때만 같은 갤러리다. */
    @Test fun userNumberInFront_isAcceptedOnlyForTheSameUser() {
        assertEquals(7L, id("content://0@media/external/images/media/7", ownUser = 0))
        assertEquals(7L, id("content://10@media/external/images/media/7", ownUser = 10))
        // 업무 프로필·보안 폴더의 갤러리는 다른 갤러리다. 같은 번호가 다른 사진일 수 있다.
        assertNull(id("content://10@media/external/images/media/7", ownUser = 0))
        assertNull(id("content://0@media/external/images/media/7", ownUser = 10))
        assertNull(id("content://x@media/external/images/media/7", ownUser = 0))
    }

    /** 파일 관리 앱은 파일 목록 꼴 주소를 넘기기도 한다. 번호는 사진 목록과 같다. */
    @Test fun fileListAddress() {
        assertEquals(7L, id("content://media/external/file/7"))
    }

    /** 구글 포토는 자기 주소 안에 갤러리 주소를 통째로 넣어 넘긴다. */
    @Test fun galleryAddressCarriedInsideAnotherAddress() {
        val googlePhotos = "content://com.google.android.apps.photos.contentprovider/-1/1/" +
            "content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F12345/ORIGINAL/NONE/image%2Fjpeg/987654321"
        assertEquals(12345L, id(googlePhotos))
        val otherUser = "content://com.google.android.apps.photos.contentprovider/0/1/" +
            "content%3A%2F%2F10%40media%2Fexternal%2Fimages%2Fmedia%2F5/ORIGINAL/NONE/1"
        assertNull(id(otherUser, ownUser = 0))
    }

    /**
     * 다른 프로필(업무 프로필 등)의 앱이 넘겨줄 때 시스템은 바깥 주소에 그쪽 사용자 번호를 붙인다.
     * 그 안에 적힌 갤러리 번호는 그쪽 갤러리의 것이라, 이 갤러리의 같은 번호 사진과는 다른 사진이다.
     */
    @Test fun galleryAddressCarriedInsideAnAddressFromAnotherUser_isNotThisGallery() {
        val fromWork = "content://10@com.google.android.apps.photos.contentprovider/-1/1/" +
            "content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F123/ORIGINAL/NONE/1"
        assertNull(id(fromWork, ownUser = 0))
        assertEquals(123L, id(fromWork, ownUser = 10))
        assertEquals(123L, id(fromWork.replace("10@", "0@"), ownUser = 0))
    }

    @Test fun otherAddresses_areNotGalleryPhotos() {
        assertNull(id("content://com.kakao.talk.FileProvider/external_files/emulated/0/Pictures/KakaoTalk/1.jpg"))
        assertNull(id("content://com.android.providers.downloads.documents/document/42"))
        // 시스템 내장 이미지는 번호 체계가 다른 별도 목록이다.
        assertNull(id("content://media/internal/images/media/7"))
        // 사진 선택 창이 주는 주소, 동영상, 목록 전체, 번호가 아닌 것, 작은 그림 목록.
        assertNull(id("content://media/picker/0/com.android.providers.media.photopicker/media/1000000033"))
        assertNull(id("content://media/external/video/media/7"))
        assertNull(id("content://media/external/images/media"))
        assertNull(id("content://media/external/images/media/abc"))
        assertNull(id("content://media/external/images/thumbnails/7"))
        assertNull(id("file:///sdcard/DCIM/1.jpg"))
    }
}
