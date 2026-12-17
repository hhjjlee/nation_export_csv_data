package com.subtitlemaker.app.capture

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

/** 플레이어가 지금 보여 주는 장면을 그대로 복사한다(동영상 파일에서 장면을 직접 읽지 못할 때의 대안). */
object ScreenCopy {
    /** 영상 원래 크기([size])의 그림으로 돌려준다. 화면이 아직 없거나 복사하지 못하면 null. */
    @OptIn(UnstableApi::class)
    suspend fun of(view: PlayerView, size: VideoSize): Bitmap? {
        val surfaceView = view.videoSurfaceView as? SurfaceView ?: return null
        if (!surfaceView.holder.surface.isValid) return null
        val width = (size.width * size.pixelWidthHeightRatio).roundToInt()
        val height = size.height
        if (width <= 0 || height <= 0) return null
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            // 아주 큰 영상(8K 등)은 절반 크기로라도 담아 본다.
            try {
                Bitmap.createBitmap(width / 2, height / 2, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
        }
        return suspendCancellableCoroutine { cont ->
            try {
                PixelCopy.request(surfaceView, bitmap, { result ->
                    if (cont.isActive) cont.resume(if (result == PixelCopy.SUCCESS) bitmap else null)
                }, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                // 화면이 막 사라졌을 때.
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}
