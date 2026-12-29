package com.subtitlemaker.app.export

/**
 * 자막 입힌 동영상 만들기(Media3 Transformer)가 실패한 까닭. [codeName]은 ExportException의 오류 이름
 * (예: ERROR_CODE_DECODING_FORMAT_UNSUPPORTED).
 */
object BurnFailure {
    private val SAFE_RETRY = setOf(
        "ERROR_CODE_DECODER_INIT_FAILED", "ERROR_CODE_DECODING_FAILED", "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED",
        "ERROR_CODE_ENCODER_INIT_FAILED", "ERROR_CODE_ENCODING_FAILED", "ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED",
        "ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED", "ERROR_CODE_MUXING_FAILED", "ERROR_CODE_MUXING_TIMEOUT",
    )

    /** 코덱·화면 처리·파일 쓰기 실패는 안전한 설정(H.264, 짧은 변 720, 인코더 대체 허용)으로 한 번 더 해 볼 만하다. */
    fun retrySafe(codeName: String?): Boolean = codeName in SAFE_RETRY

    /**
     * 알기 쉬운 까닭과 끝에 짧은 오류 이름. [retried]: 안전한 설정으로 다시 해 봤는데도 실패했다.
     * [edit]: 자막 입힌 동영상이 아니라 편집한 동영상을 만들던 중이다.
     */
    fun explain(codeName: String?, detail: String?, retried: Boolean = false, edit: Boolean = false): String {
        val code = codeName?.removePrefix("ERROR_CODE_")
        val text = when (codeName) {
            "ERROR_CODE_IO_FILE_NOT_FOUND" -> "원본 동영상을 찾을 수 없어요(지워졌거나 옮겨졌어요)."
            "ERROR_CODE_IO_NO_PERMISSION" -> "원본 동영상을 읽을 권한이 없어요. 앱에서 동영상을 다시 가져와 주세요."
            "ERROR_CODE_IO_UNSPECIFIED", "ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE" ->
                "원본 동영상을 읽다가 멈췄어요. 파일이 덜 받아졌거나 깨졌을 수 있어요."
            "ERROR_CODE_DECODER_INIT_FAILED", "ERROR_CODE_DECODING_FAILED", "ERROR_CODE_DECODING_FORMAT_UNSUPPORTED" ->
                "이 휴대폰이 동영상(또는 소리) 형식을 풀지 못해요. AVI·오래된 코덱이면 MP4로 바꾼 뒤 다시 해 보세요."
            "ERROR_CODE_ENCODER_INIT_FAILED", "ERROR_CODE_ENCODING_FAILED", "ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED" ->
                "이 휴대폰이 새 동영상을 만들지 못했어요(화질이 너무 높거나 형식을 지원하지 않아요)."
            "ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED" ->
                if (edit) "화면을 바꾸다가 실패했어요(자르기·회전·색·자막)." else "화면에 자막을 그리다가 실패했어요."
            "ERROR_CODE_AUDIO_PROCESSING_FAILED" -> "소리를 처리하다가 실패했어요."
            "ERROR_CODE_MUXING_FAILED", "ERROR_CODE_MUXING_TIMEOUT", "ERROR_CODE_MUXING_APPEND" ->
                "새 동영상 파일을 쓰다가 실패했어요. 저장 공간이 넉넉한지 확인해 주세요."
            else -> "동영상을 만들지 못했어요" + (detail?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".")
        }
        return buildString {
            append(text)
            if (code != null) append(" [").append(code).append(']')
            if (retried) append(" (안전한 설정으로 다시 해 봤지만 실패)")
        }
    }
}
