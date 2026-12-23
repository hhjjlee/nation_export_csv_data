package com.subtitlemaker.app.audio

import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/**
 * 소리 꺼내기의 마지막 방법: 앱에 넣은 작은 FFmpeg(소리만, LGPL)로 푼다. 안드로이드 기본 디코더와 Media3가 모두 못 여는
 * 형식(WMV/ASF 안의 WMA, RealMedia의 Cook 등)을 위해 쓴다. 결과는 16kHz mono 16비트이고, 소리가 비는 구간은 무음으로 채운다.
 */
object FfmpegAudio {
    /** 네이티브 쪽이 부른다. 같은 short[]를 다시 쓰므로 [count]개만 읽고 바로 복사한다. */
    interface Sink {
        fun onPcm(samples: ShortArray, count: Int): Boolean
        fun onProgress(progress: Float)
    }

    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("subtitle_ffaudio")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    // 네이티브 쪽은 큰 버퍼 하나를 함께 쓰므로 한 번에 하나씩만 푼다.
    private val lock = Any()

    @JvmStatic private external fun nativeDecode(path: String, rate: Int, sink: Sink): String?

    @JvmStatic private external fun nativeDurationUs(path: String): Long

    @JvmStatic private external fun nativeProbe(path: String): String?

    /** 파일 구성(형식·코덱·크기·돌림). 못 읽으면 null. */
    fun probe(file: File): com.subtitlemaker.app.convert.MediaInfo? =
        if (!loaded) null else synchronized(lock) { nativeProbe(file.absolutePath) }?.let(com.subtitlemaker.app.convert.MediaProbe::parse)

    /** 컨테이너가 알려 주는 길이(마이크로초). 모르거나 못 열면 null. */
    fun durationUs(video: File): Long? = if (!loaded) null else synchronized(lock) { nativeDurationUs(video.absolutePath) }.takeIf { it > 0 }

    suspend fun decode(video: File, write: (ShortArray) -> Unit, onProgress: (Float) -> Unit) {
        if (!loaded) throw IOException("FFmpeg 라이브러리를 불러오지 못했어요")
        val ctx = currentCoroutineContext()
        val sink = object : Sink {
            override fun onPcm(samples: ShortArray, count: Int): Boolean {
                write(samples.copyOf(count))
                return ctx.isActive
            }

            override fun onProgress(progress: Float) = onProgress(progress.coerceIn(0f, 1f))
        }
        val result = synchronized(lock) { nativeDecode(video.absolutePath, TARGET_RATE, sink) }
            ?: throw IOException("FFmpeg 호출 실패")
        ctx.ensureActive()
        when {
            result == "OK" -> Unit
            result == "CANCELLED" -> ctx.ensureActive()
            else -> throw IOException(result.removePrefix("ERROR:"))
        }
    }
}
