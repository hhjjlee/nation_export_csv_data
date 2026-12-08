package com.subtitlemaker.app.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntentParserTest {
    private val send = "android.intent.action.SEND"

    @Test fun send_video_accepted() =
        assertEquals(ShareResult.Video("content://a/1", "m.mp4"), ShareIntentParser.parse(send, "video/mp4", "content://a/1", "m.mp4"))

    @Test fun send_video_withoutName_usesDefault() =
        assertEquals(ShareResult.Video("content://a/1", "동영상"), ShareIntentParser.parse(send, "video/*", "content://a/1", null))

    @Test fun send_image_rejected() =
        assertEquals(ShareResult.Rejected("동영상 파일만 자막을 만들 수 있어요."), ShareIntentParser.parse(send, "image/png", "content://a/1", null))

    @Test fun send_noUri_rejected() = assertTrue(ShareIntentParser.parse(send, "video/mp4", null, null) is ShareResult.Rejected)

    @Test fun view_ignored() = assertNull(ShareIntentParser.parse("android.intent.action.VIEW", "video/mp4", "content://a/1", null))
}
