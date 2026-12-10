package com.subtitlemaker.app.share

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/** 다른 앱에서 고른 결과의 동영상 주소들. 하나면 data, 여러 개면 clipData로 온다(둘 다 오기도 한다). */
object PickedVideos {
    fun uris(data: String?, clip: List<String?>): List<String> = (clip + data).filterNotNull().filter { it.isNotBlank() }.distinct()
}

/**
 * 동영상을 고를 앱부터 고르게 한다: 휴대폰에 있는 파일 관리자·갤러리 등 동영상을 골라 줄 수 있는 앱 목록을 보여 주고,
 * 맨 앞에는 기본 파일 선택기를 둔다(여기서 고른 파일은 앱을 다시 켜도 읽을 수 있다). 고른 앱이 여러 개 고르기를 지원하면
 * 여러 개를 받는다.
 */
class PickVideosWithApp : ActivityResultContract<Unit, List<Uri>>() {
    override fun createIntent(context: Context, input: Unit): Intent {
        val fromApps = Intent(Intent.ACTION_GET_CONTENT)
            .setType("video/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        val documents = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("video/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return Intent.createChooser(fromApps, "동영상을 고를 앱을 선택하세요")
            .putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(LabeledIntent(documents, context.packageName, "기본 파일 선택기", 0)))
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri?.toString() } }.orEmpty()
        return PickedVideos.uris(intent.data?.toString(), clip).map(Uri::parse)
    }
}

/** 고르거나 공유받은 파일을 읽을 권한을 오래 유지한다. */
object UriAccess {
    /**
     * 기본 파일 선택기처럼 허락해 주는 곳이면 영구 권한으로 바꾼다(앱을 다시 켜도 유지). 그 밖의 앱(파일 관리자·갤러리 등)이
     * 준 임시 권한은 이 앱에 다시 부여해, 화면을 닫아도 휴대폰을 다시 켜기 전까지 유지한다: 차례를 기다리는 동안 복사가
     * 끊기지 않게.
     */
    fun keep(context: Context, uri: Uri) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (runCatching { context.contentResolver.takePersistableUriPermission(uri, read) }.isSuccess) return
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return
        runCatching { context.grantUriPermission(context.packageName, uri, read) }
    }
}
