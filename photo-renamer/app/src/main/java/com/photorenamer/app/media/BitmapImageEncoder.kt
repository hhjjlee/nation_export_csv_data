package com.photorenamer.app.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import com.photorenamer.app.ai.EncodedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 사진을 줄여 JPEG로 다시 압축한다. 회전 정보(EXIF)는 디코더가 반영하고, 움직이는 이미지는 첫 장면만 쓴다.
 * 다시 압축하면서 위치 같은 사진 정보(EXIF)는 떨어져 나가므로 AI에는 그림만 간다. 원본 파일은 읽기만 한다.
 */
class BitmapImageEncoder(
    private val resolver: ContentResolver,
    private val maxSide: Int = 1024,
    private val quality: Int = 85,
) : ImageSource {
    override suspend fun load(uri: String): EncodedImage = withContext(Dispatchers.IO) {
        try {
            val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, Uri.parse(uri))) { decoder, info, _ ->
                // 압축하려면 메모리에 있는 비트맵이어야 하고, 색 영역은 어디서나 같게 보이는 sRGB로 맞춘다.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val plan = ImageSizing.plan(info.size.width, info.size.height, maxSide)
                decoder.setTargetSize(plan.width, plan.height)
                if (plan.cropped) {
                    decoder.crop = Rect(plan.cropLeft, plan.cropTop, plan.cropLeft + plan.cropWidth, plan.cropTop + plan.cropHeight)
                }
            }
            val opaque = onWhite(decoded)
            val out = ByteArrayOutputStream()
            val ok = opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
            opaque.recycle()
            if (!ok) throw IOException("JPEG로 압축하지 못함")
            EncodedImage(Base64.getEncoder().encodeToString(out.toByteArray()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ImageUnreadable(e)
        } catch (e: OutOfMemoryError) {
            throw ImageUnreadable(e)
        }
    }

    /** JPEG에는 투명이 없어서 투명한 곳이 검게 나온다. 흰 바탕에 올려 준다. */
    private fun onWhite(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, 0f, 0f, null)
        }
        src.recycle()
        return out
    }
}
