package com.subtitlemaker.app.share

import org.junit.Assert.assertEquals
import org.junit.Test

/** 파일 관리자·갤러리 등 다른 앱에서 고른 결과: 하나면 data, 여러 개면 clipData로 온다(둘 다 오기도 한다). */
class PickedVideosTest {
    @Test fun single_comesAsData() =
        assertEquals(listOf("content://fm/a.mp4"), PickedVideos.uris("content://fm/a.mp4", emptyList()))

    @Test fun several_comeAsClipData_inPickedOrder() =
        assertEquals(
            listOf("content://fm/b.mp4", "content://fm/a.mp4"),
            PickedVideos.uris(null, listOf("content://fm/b.mp4", "content://fm/a.mp4")),
        )

    @Test fun dataRepeatingFirstClipItem_isNotDoubled() =
        assertEquals(
            listOf("content://fm/a.mp4", "content://fm/b.mp4"),
            PickedVideos.uris("content://fm/a.mp4", listOf("content://fm/a.mp4", "content://fm/b.mp4")),
        )

    @Test fun nothingPicked_isEmpty() {
        assertEquals(emptyList<String>(), PickedVideos.uris(null, emptyList()))
        assertEquals(emptyList<String>(), PickedVideos.uris(" ", listOf(null, "")))
    }
}
