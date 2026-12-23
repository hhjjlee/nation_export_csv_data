package com.subtitlemaker.app.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 자막 입힌 동영상 만들기가 실패한 까닭을 알기 쉬운 말로 바꾸고, 안전한 설정으로 다시 해 볼지 정한다. */
class BurnFailureTest {
    @Test fun codecAndMuxingFailures_retryWithSafeSettings() {
        listOf(
            "ERROR_CODE_DECODER_INIT_FAILED", "ERROR_CODE_DECODING_FAILED", "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
            "ERROR_CODE_ENCODER_INIT_FAILED", "ERROR_CODE_ENCODING_FAILED", "ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED",
            "ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED", "ERROR_CODE_MUXING_FAILED", "ERROR_CODE_MUXING_TIMEOUT",
        ).forEach { assertTrue(it, BurnFailure.retrySafe(it)) }
    }

    @Test fun missingFileOrPermission_doNotRetry() {
        assertFalse(BurnFailure.retrySafe("ERROR_CODE_IO_FILE_NOT_FOUND"))
        assertFalse(BurnFailure.retrySafe("ERROR_CODE_IO_NO_PERMISSION"))
        assertFalse(BurnFailure.retrySafe(null))
    }

    @Test fun explain_givesPlainReasonWithCode() {
        assertEquals(
            "원본 동영상을 찾을 수 없어요(지워졌거나 옮겨졌어요). [IO_FILE_NOT_FOUND]",
            BurnFailure.explain("ERROR_CODE_IO_FILE_NOT_FOUND", "x"),
        )
        assertEquals(
            "원본 동영상을 읽을 권한이 없어요. 앱에서 동영상을 다시 가져와 주세요. [IO_NO_PERMISSION]",
            BurnFailure.explain("ERROR_CODE_IO_NO_PERMISSION", null),
        )
        assertTrue(BurnFailure.explain("ERROR_CODE_DECODING_FORMAT_UNSUPPORTED", null).startsWith("이 휴대폰이 동영상(또는 소리) 형식을 풀지 못해요."))
        assertTrue(BurnFailure.explain("ERROR_CODE_ENCODER_INIT_FAILED", null).startsWith("이 휴대폰이 새 동영상을 만들지 못했어요"))
    }

    @Test fun explain_unknownCode_keepsDetail() =
        assertEquals("동영상을 만들지 못했어요: 뭔가 잘못됨 [UNSPECIFIED]", BurnFailure.explain("ERROR_CODE_UNSPECIFIED", "뭔가 잘못됨"))

    @Test fun afterSafeRetry_saysSo() =
        assertEquals(
            "원본 동영상을 찾을 수 없어요(지워졌거나 옮겨졌어요). [IO_FILE_NOT_FOUND] (안전한 설정으로 다시 해 봤지만 실패)",
            BurnFailure.explain("ERROR_CODE_IO_FILE_NOT_FOUND", null, retried = true),
        )

    @Test fun explain_frameProcessing_saysWhatWasBeingMade() {
        assertTrue(BurnFailure.explain("ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED", null).startsWith("화면에 자막을 그리다가 실패했어요."))
        assertTrue(
            BurnFailure.explain("ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED", null, edit = true)
                .startsWith("화면을 바꾸다가 실패했어요(자르기·회전·색·자막)."),
        )
    }
}
