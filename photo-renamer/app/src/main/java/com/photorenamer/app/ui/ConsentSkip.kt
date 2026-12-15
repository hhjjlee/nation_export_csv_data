package com.photorenamer.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import com.photorenamer.app.ui.gallery.PhotoAccess
import com.photorenamer.app.ui.gallery.hasMediaLocation
import com.photorenamer.app.ui.gallery.openAppSettings
import com.photorenamer.app.ui.gallery.photoAccess

/** 이름을 바꿀 때 안드로이드가 "수정 허용" 창을 띄우는지. 창은 시스템이 띄우므로 앱은 상태를 읽을 수만 있다. */
enum class ConsentSkip {
    /** 안드로이드 11: 창을 건너뛰는 기능이 없다. */
    UNSUPPORTED,

    /** 매번 물어본다. */
    OFF,

    /** "미디어 관리 허용"은 켰지만 사진 전체 접근이나 위치 정보 접근이 없어, 창이 여전히 뜬다. */
    NEEDS_PERMISSION,

    /** 묻지 않고 바꾼다. */
    ON,
}

/**
 * 안드로이드의 조건: 12 이상에서 "미디어 관리 허용"을 켜고, 사진을 읽을 권한과 사진의 위치 정보 접근 권한이
 * 모두 있을 때만 수정 허용 창이 생략된다.
 */
fun consentSkip(sdk: Int, canManageMedia: Boolean, fullAccess: Boolean, mediaLocation: Boolean): ConsentSkip = when {
    sdk < Build.VERSION_CODES.S -> ConsentSkip.UNSUPPORTED
    !canManageMedia -> ConsentSkip.OFF
    !fullAccess || !mediaLocation -> ConsentSkip.NEEDS_PERMISSION
    else -> ConsentSkip.ON
}

fun readConsentSkip(context: Context): ConsentSkip {
    val sdk = Build.VERSION.SDK_INT
    val canManage = sdk >= Build.VERSION_CODES.S && runCatching { MediaStore.canManageMedia(context) }.getOrDefault(false)
    return consentSkip(sdk, canManage, photoAccess(context) == PhotoAccess.FULL, hasMediaLocation(context))
}

/** 이 앱의 "미디어 관리 허용" 스위치가 있는 시스템 화면. 그 화면이 없는 폰이면 앱 설정 화면을 연다. */
fun openManageMediaSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        openAppSettings(context)
    }
}
