package com.subtitlemaker.app.transcribe

/**
 * whisper.cpp JNI(`libsubtitle_whisper.so`). 핸들은 네이티브 컨텍스트 포인터다.
 * 세그먼트 시각(t0·t1)은 whisper.cpp 규약대로 10ms 단위다.
 */
object WhisperNative {
    init {
        System.loadLibrary("subtitle_whisper")
    }

    external fun init(modelPath: String): Long
    external fun full(ctx: Long, samples: FloatArray, language: String?, threads: Int): Int
    external fun segmentCount(ctx: Long): Int
    external fun segmentT0(ctx: Long, i: Int): Long
    external fun segmentT1(ctx: Long, i: Int): Long

    /** whisper가 멀티바이트 글자를 세그먼트 경계에서 자를 수 있어, 바이트로 받아 너그럽게 디코딩한다. */
    fun segmentText(ctx: Long, i: Int): String = String(segmentTextBytes(ctx, i), Charsets.UTF_8)
    private external fun segmentTextBytes(ctx: Long, i: Int): ByteArray

    external fun detectedLanguage(ctx: Long): String

    /** 진행 중인 [full]을 가능한 빨리 멈추게 한다(다른 스레드에서 불러도 된다). */
    external fun abort(ctx: Long)
    external fun free(ctx: Long)
}
