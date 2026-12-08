package com.subtitlemaker.app.share

sealed interface ShareResult {
    data class Video(val uri: String, val displayName: String) : ShareResult
    data class Rejected(val messageKo: String) : ShareResult
}

object ShareIntentParser {
    private const val ACTION_SEND = "android.intent.action.SEND"

    /** 다른 앱에서 공유(ACTION_SEND)로 받은 것을 판정한다. 공유가 아니면 null. */
    fun parse(action: String?, mimeType: String?, streamUri: String?, displayName: String?): ShareResult? {
        if (action != ACTION_SEND) return null
        if (mimeType?.startsWith("video/") != true || streamUri.isNullOrBlank()) {
            return ShareResult.Rejected("동영상 파일만 자막을 만들 수 있어요.")
        }
        return ShareResult.Video(streamUri, displayName?.takeIf { it.isNotBlank() } ?: "동영상")
    }
}
