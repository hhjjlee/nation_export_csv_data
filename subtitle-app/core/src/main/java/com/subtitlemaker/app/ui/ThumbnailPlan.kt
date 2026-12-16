package com.subtitlemaker.app.ui

/** 썸네일 장면을 어디서·언제 꺼낼지. */
object ThumbnailPlan {
    /** 장면을 읽을 곳, 앞에서부터 시도: 앱 사본(있으면 file 경로) → 원본(지우지 않았으면) → 자막 입힌 영상. */
    fun sources(videoPath: String?, copyExists: Boolean, sourceUri: String, originalDeleted: Boolean, burnedUri: String?): List<String> =
        buildList {
            if (!videoPath.isNullOrBlank() && copyExists) add(videoPath)
            if (sourceUri.isNotBlank() && !originalDeleted) add(sourceUri)
            if (!burnedUri.isNullOrBlank()) add(burnedUri)
        }.distinct()

    /** 대표 장면: 앞 10% 지점(첫 화면이 검은 경우가 많아서). 길이를 모르면 1초. */
    fun coverTimeMs(durationMs: Long): Long = if (durationMs <= 0) 1_000 else durationMs / 10

    /** 미리보기 띠: 고르게 [count]칸, 각 칸의 가운데 시각. 길이를 모르면 빈 목록. */
    fun stripTimesMs(durationMs: Long, count: Int): List<Long> =
        if (durationMs <= 0 || count <= 0) emptyList()
        else List(count) { i -> ((i + 0.5) / count * durationMs).toLong() }
}
