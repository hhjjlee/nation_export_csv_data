package com.subtitlemaker.app.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntentParserTest {
    private val send = "android.intent.action.SEND"
    private val sendMultiple = "android.intent.action.SEND_MULTIPLE"

    @Test fun send_video_accepted() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://a/1", "m.mp4"))),
        ShareIntentParser.parse(send, listOf(SharedItem("content://a/1", "video/mp4", "m.mp4"))),
    )

    @Test fun send_video_withoutName_usesDefault() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://a/1", "동영상"))),
        ShareIntentParser.parse(send, listOf(SharedItem("content://a/1", "video/*", null))),
    )

    @Test fun send_image_rejected() = assertEquals(
        ShareResult.Rejected("동영상 파일만 자막을 만들 수 있어요."),
        ShareIntentParser.parse(send, listOf(SharedItem("content://a/1", "image/png", null))),
    )

    @Test fun send_noUri_rejected() {
        assertTrue(ShareIntentParser.parse(send, listOf(SharedItem(null, "video/mp4", null))) is ShareResult.Rejected)
        assertTrue(ShareIntentParser.parse(send, emptyList()) is ShareResult.Rejected)
    }

    @Test fun otherActions_ignored() = assertNull(ShareIntentParser.parse("android.intent.action.MAIN", listOf(SharedItem("content://a/1", "video/mp4", null))))

    // ---- 파일 관리자에서 "다른 앱으로 열기"·공유 ----

    @Test fun view_video_accepted() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://fm/1", "a.mkv"))),
        ShareIntentParser.parse("android.intent.action.VIEW", listOf(SharedItem("content://fm/1", "video/x-matroska", "a.mkv"))),
    )

    // 파일 관리자는 .ts·.m2ts를 "application/octet-stream"이나 Qt 번역 파일 형식으로 알려 주기도 한다: 이름으로 알아본다.
    @Test fun mislabelledVideo_acceptedByName() {
        for ((mime, name) in listOf("application/octet-stream" to "clip.ts", "text/vnd.trolltech.linguist" to "b.TS", null to "c.m2ts", "*/*" to "d.mkv")) {
            assertEquals(
                "$mime $name",
                ShareResult.Videos(listOf(SharedVideo("content://fm/1", name))),
                ShareIntentParser.parse(send, listOf(SharedItem("content://fm/1", mime, name))),
            )
        }
    }

    @Test fun unknownTypeWithoutVideoName_rejected() {
        assertTrue(ShareIntentParser.parse(send, listOf(SharedItem("content://fm/1", "application/octet-stream", "doc.pdf"))) is ShareResult.Rejected)
        assertTrue(ShareIntentParser.parse(send, listOf(SharedItem("content://fm/1", "application/octet-stream", null))) is ShareResult.Rejected)
    }

    // ---- 여러 개를 한꺼번에 공유받기 ----

    @Test fun sendMultiple_videos_acceptedInOrder() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://a/1", "a.mp4"), SharedVideo("content://a/2", "동영상"))),
        ShareIntentParser.parse(sendMultiple, listOf(SharedItem("content://a/1", "video/mp4", "a.mp4"), SharedItem("content://a/2", "video/x-matroska", " "))),
    )

    @Test fun sendMultiple_skipsNonVideos_andCountsThem() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://a/2", "b.mp4")), skipped = 2),
        ShareIntentParser.parse(
            sendMultiple,
            listOf(SharedItem("content://a/1", "image/jpeg", "a.jpg"), SharedItem("content://a/2", "video/mp4", "b.mp4"), SharedItem(null, "video/mp4", "c.mp4")),
        ),
    )

    @Test fun sendMultiple_withoutAnyVideo_rejected() = assertEquals(
        ShareResult.Rejected("동영상 파일만 자막을 만들 수 있어요."),
        ShareIntentParser.parse(sendMultiple, listOf(SharedItem("content://a/1", "image/jpeg", "a.jpg"))),
    )

    @Test fun sendMultiple_sameFileTwice_keptOnce() = assertEquals(
        ShareResult.Videos(listOf(SharedVideo("content://a/1", "a.mp4"))),
        ShareIntentParser.parse(sendMultiple, listOf(SharedItem("content://a/1", "video/mp4", "a.mp4"), SharedItem("content://a/1", "video/mp4", "a.mp4"))),
    )
}
