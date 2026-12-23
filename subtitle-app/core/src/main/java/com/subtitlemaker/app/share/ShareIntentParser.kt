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
    private const val ACTION_VIEW = "android.intent.action.VIEW"
    private const val ONLY_VIDEOS = "동영상 파일만 자막을 만들 수 있어요."

    /** 동영상 파일 확장자. 파일 관리자는 .ts 등을 엉뚱한 형식(octet-stream, Qt 번역 파일)으로 알려 주기도 한다. */
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "wmv", "flv", "3gp", "3g2",
        "ts", "m2ts", "mts", "tp", "trp", "mpg", "mpeg", "vob", "m2v", "ogv", "asf", "rm", "rmvb",
    )

    /** 형식이 video/로 시작하거나, 이름이 동영상 확장자로 끝난다. */
    fun isVideo(mimeType: String?, displayName: String?): Boolean =
        mimeType?.startsWith("video/") == true ||
            displayName?.substringAfterLast('.', "")?.lowercase()?.let { it in VIDEO_EXTENSIONS } == true

    /**
     * 다른 앱에서 받은 것을 판정한다: 공유(하나: SEND, 여러 개: SEND_MULTIPLE)와 파일 관리자의 "다른 앱으로 열기"(VIEW).
     * 그 밖의 동작이면 null.
     */
    fun parse(action: String?, items: List<SharedItem>): ShareResult? {
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE && action != ACTION_VIEW) return null
        val accepted = { it: SharedItem -> isVideo(it.mimeType, it.displayName) && !it.uri.isNullOrBlank() }
        val videos = items
            .filter(accepted)
            .distinctBy { it.uri }
            .map { SharedVideo(it.uri!!, it.displayName?.takeIf { n -> n.isNotBlank() } ?: "동영상") }
        if (videos.isEmpty()) return ShareResult.Rejected(ONLY_VIDEOS)
        val dropped = items.count { !accepted(it) }
        return ShareResult.Videos(videos, skipped = dropped)
    }
}
