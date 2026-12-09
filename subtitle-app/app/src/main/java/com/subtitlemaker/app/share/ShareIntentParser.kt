package com.subtitlemaker.app.share

/** 다른 앱이 보낸 항목 하나(주소, 형식, 파일 이름). */
data class SharedItem(val uri: String?, val mimeType: String?, val displayName: String?)

data class SharedVideo(val uri: String, val displayName: String)

sealed interface ShareResult {
    /** 받을 동영상들(보낸 순서대로). [skipped]는 동영상이 아니어서 뺀 항목 수. */
    data class Videos(val videos: List<SharedVideo>, val skipped: Int = 0) : ShareResult
    data class Rejected(val messageKo: String) : ShareResult
}

object ShareIntentParser {
    private const val ACTION_SEND = "android.intent.action.SEND"
    private const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
    private const val ONLY_VIDEOS = "동영상 파일만 자막을 만들 수 있어요."

    /** 다른 앱에서 공유(하나: SEND, 여러 개: SEND_MULTIPLE)로 받은 것을 판정한다. 공유가 아니면 null. */
    fun parse(action: String?, items: List<SharedItem>): ShareResult? {
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE) return null
        val videos = items
            .filter { it.mimeType?.startsWith("video/") == true && !it.uri.isNullOrBlank() }
            .distinctBy { it.uri }
            .map { SharedVideo(it.uri!!, it.displayName?.takeIf { n -> n.isNotBlank() } ?: "동영상") }
        if (videos.isEmpty()) return ShareResult.Rejected(ONLY_VIDEOS)
        val dropped = items.count { it.mimeType?.startsWith("video/") != true || it.uri.isNullOrBlank() }
        return ShareResult.Videos(videos, skipped = dropped)
    }
}
