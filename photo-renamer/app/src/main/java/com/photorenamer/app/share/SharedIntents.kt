package com.photorenamer.app.share

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.IntentCompat

/** 다른 앱이 "공유"로 넘겨준 사진 주소를 추린 것. */
data class SharedBatch(
    /** 받을 주소. 넘겨받은 순서 그대로다. */
    val uris: List<String>,
    /** 한 번에 받을 수 있는 수를 넘어서 받지 않은 수. */
    val overLimit: Int = 0,
    /** 받을 수 없는 주소라서 버린 수. */
    val unusable: Int = 0,
    /**
     * [uris] 가운데, 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 갤러리 주소의 수.
     * 이 앱은 갤러리 사진을 자기 권한으로 읽을 수 있어서, 이런 주소는 사용자가 고른 사진인지 확인할 길이 없다.
     */
    val unvouched: Int = 0,
)

object SharedIntents {
    /** 한 번에 받는 사진 수의 상한. 홈 화면에서 고를 수 있는 수와 같다. */
    const val MAX = 100

    /**
     * [intent]가 사진을 넘겨주는 공유면 받을 주소를 추려서 돌려주고, 공유가 아니면 null.
     * - `content://` 주소만 받는다(파일 경로·웹 주소는 이 앱이 읽을 권한을 넘겨받지 못한다).
     * - 이 앱 자신의 주소([isOwn], 사용자 번호를 뗀 주소 이름으로 묻는다)는 받지 않는다. 내부 파일이 갤러리로 복사되면 안 된다.
     * - 같은 주소는 한 번만, 앞에서부터 [MAX]장까지.
     * - 갤러리 주소인데 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 것([sharedWithReadAccess]가 false)은 세어 둔다.
     */
    fun read(
        intent: Intent?,
        isOwn: (authority: String) -> Boolean,
        sharedWithReadAccess: (Uri) -> Boolean = { true },
    ): SharedBatch? {
        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        // 최근 앱 목록에서 다시 열면 시스템이 예전 공유를 다시 준다. 그때는 넘겨받았던 읽기 권한이 이미 사라졌다.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null

        val accepted = LinkedHashSet<String>()
        var unusable = 0
        for (uri in LinkedHashSet(streams(intent, action) + clips(intent))) {
            val authority = uri.authority?.substringAfter('@')
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || authority.isNullOrEmpty() || isOwn(authority)) unusable++ else accepted += uri.toString()
        }
        val taken = accepted.take(MAX)
        val unvouched = taken.count { text ->
            val uri = Uri.parse(text)
            uri.authority?.substringAfter('@') == MediaStore.AUTHORITY && !sharedWithReadAccess(uri)
        }
        return SharedBatch(taken, overLimit = (accepted.size - MAX).coerceAtLeast(0), unusable = unusable, unvouched = unvouched)
    }

    /** 공유가 정식으로 주소를 담는 자리. 엉뚱한 것이 담겨 있으면 없는 것으로 친다. */
    private fun streams(intent: Intent, action: String): List<Uri> = try {
        if (action == Intent.ACTION_SEND) {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        } else {
            // 안드로이드 13 이하에서는 시스템이 목록 안의 것이 주소인지 확인해 주지 않는다.
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterIsInstance<Uri>()
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** 주소를 덧붙임 자료에만 담는 앱도 있다. */
    private fun clips(intent: Intent): List<Uri> = try {
        val clip = intent.clipData
        if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it)?.uri }
    } catch (_: Exception) {
        emptyList()
    }
}

/** [authority](사용자 번호를 뗀 주소 이름)가 이 앱이 내놓는 주소인지. */
fun ownsProvider(context: Context, authority: String): Boolean {
    val me = context.packageName
    if (authority == me || authority.startsWith("$me.")) return true
    return try {
        context.packageManager.resolveContentProvider(authority, 0)?.packageName == me
    } catch (_: Exception) {
        false
    }
}
