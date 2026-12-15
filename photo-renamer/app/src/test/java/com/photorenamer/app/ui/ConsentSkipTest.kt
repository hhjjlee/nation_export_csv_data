package com.photorenamer.app.ui

import android.Manifest
import com.photorenamer.app.ui.gallery.photoPermissions
import org.junit.Assert.assertEquals
import org.junit.Test

class ConsentSkipTest {
    /** 안드로이드 11에는 허용 창을 건너뛰는 기능이 없다. */
    @Test fun android11_isUnsupported_whateverIsGranted() =
        assertEquals(ConsentSkip.UNSUPPORTED, consentSkip(sdk = 30, canManageMedia = true, fullAccess = true, mediaLocation = true))

    @Test fun withoutMediaManagement_theSystemAsksEveryTime() =
        assertEquals(ConsentSkip.OFF, consentSkip(sdk = 31, canManageMedia = false, fullAccess = true, mediaLocation = true))

    /** 미디어 관리만 켜서는 부족하다. 사진 전체 접근이 있어야 창이 생략된다. */
    @Test fun mediaManagementWithoutFullPhotoAccess_needsPermission() =
        assertEquals(ConsentSkip.NEEDS_PERMISSION, consentSkip(sdk = 34, canManageMedia = true, fullAccess = false, mediaLocation = true))

    /** 사진의 위치 정보 접근도 있어야 창이 생략된다(안드로이드의 조건). */
    @Test fun mediaManagementWithoutMediaLocation_needsPermission() =
        assertEquals(ConsentSkip.NEEDS_PERMISSION, consentSkip(sdk = 34, canManageMedia = true, fullAccess = true, mediaLocation = false))

    @Test fun everythingGranted_skipsTheWindow() =
        assertEquals(ConsentSkip.ON, consentSkip(sdk = 31, canManageMedia = true, fullAccess = true, mediaLocation = true))

    // ── 사진 접근을 요청할 때 위치 정보 접근도 함께 요청한다 ──

    @Test fun android11and12_askForStorageAndMediaLocation() {
        val expected = listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
        assertEquals(expected, photoPermissions(sdk = 30).toList())
        assertEquals(expected, photoPermissions(sdk = 32).toList())
    }

    @Test fun android13_asksForImagesAndMediaLocation() = assertEquals(
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION),
        photoPermissions(sdk = 33).toList(),
    )

    /** 안드로이드 14 이상은 "선택한 사진만 허용"을 다시 고를 수 있게 그 권한도 함께 요청한다. */
    @Test fun android14_alsoAsksForSelectedPhotosAccess() = assertEquals(
        listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION,
        ),
        photoPermissions(sdk = 34).toList(),
    )
}
