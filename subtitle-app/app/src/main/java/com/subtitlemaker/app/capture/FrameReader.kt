package com.subtitlemaker.app.capture

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import java.io.Closeable

/**
 * 동영상 파일에서 장면을 직접 읽는다(GIF의 장면들, 화면 복사를 못 했을 때의 캡처).
 * 한 번 열어 여러 장면을 읽고, 다 쓰면 [close] 한다.
 */
class FrameReader private constructor(private val retriever: MediaMetadataRetriever) : Closeable {
    /** 화면에 보이는 방향(돌려 찍은 영상은 돌린 뒤)의 크기. 모르면 0. */
    val width: Int
    val height: Int

    /** 길이(밀리초). 모르면 0. */
    val durationMs: Long get() = try {
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.trim()?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    }

    init {
        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        width = if (turned) h else w
        height = if (turned) w else h
    }

    private fun number(key: Int): Int = try {
        retriever.extractMetadata(key)?.trim()?.toIntOrNull() ?: 0
    } catch (_: Exception) {
        0
    }

    /** [timeMs]에 가장 가까운 장면을 영상 원래 크기로. 못 읽으면 null. */
    fun full(timeMs: Long): Bitmap? = read { option ->
        val us = timeMs.coerceAtLeast(0) * 1000
        if (Build.VERSION.SDK_INT >= 30) retriever.getFrameAtTime(us, option, trueColor()) else retriever.getFrameAtTime(us, option)
    }

    /** [timeMs]에 가장 가까운 장면을 [width]×[height] 안에 들어가게 줄여서(비율 유지). 못 읽으면 null. */
    fun scaled(timeMs: Long, width: Int, height: Int): Bitmap? = read { option ->
        val us = timeMs.coerceAtLeast(0) * 1000
        when {
            Build.VERSION.SDK_INT >= 30 -> retriever.getScaledFrameAtTime(us, option, width, height, trueColor())
            Build.VERSION.SDK_INT >= 27 -> retriever.getScaledFrameAtTime(us, option, width, height)
            else -> retriever.getFrameAtTime(us, option)
        }
    }

    /** 정확한 장면을 먼저 읽어 보고, 안 되면 가까운 키프레임이라도 읽는다. */
    private inline fun read(grab: (Int) -> Bitmap?): Bitmap? {
        for (option in intArrayOf(MediaMetadataRetriever.OPTION_CLOSEST, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)) {
            try {
                grab(option)?.let { return it }
            } catch (_: Exception) {
                // 다음 방법으로.
            } catch (_: OutOfMemoryError) {
                return null
            }
        }
        return null
    }

    /** 색을 줄이지 않은 그림으로 받는다(기본값은 색이 6만 가지뿐인 RGB_565라 색 띠가 생긴다). */
    @androidx.annotation.RequiresApi(30)
    private fun trueColor() = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }

    override fun close() {
        try {
            retriever.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        /** [uri]를 연다. 이 휴대폰이 읽지 못하는 동영상이면 null. */
        fun open(context: Context, uri: Uri): FrameReader? {
            val retriever = MediaMetadataRetriever()
            return try {
                val path = uri.path
                if (uri.scheme == null || uri.scheme == "file") retriever.setDataSource(path) else retriever.setDataSource(context, uri)
                FrameReader(retriever)
            } catch (_: Exception) {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
                null
            }
        }
    }
}
