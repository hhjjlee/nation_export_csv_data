package com.photorenamer.desktop.files

import com.photorenamer.app.ai.EncodedImage
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.ImageUnreadable
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 사진을 줄여 JPEG로 다시 압축한다(폰의 BitmapImageEncoder와 같은 결과). 회전을 반영해 바로 세우고, 투명한 곳은 흰 바탕에 올린다.
 * 다시 압축하면서 위치 같은 사진 정보(EXIF)는 떨어져 나가므로 AI에는 그림만 간다. 원본 파일은 읽기만 한다.
 */
class DesktopImageEncoder(
    private val gateway: FolderGateway,
    private val meta: PhotoMetaReader,
    private val maxSide: Int = 1024,
    private val quality: Float = 0.85f,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ImageSource {
    override suspend fun load(uri: String): EncodedImage = withContext(io) {
        try {
            val file = gateway.pathOf(uri) ?: throw IOException("파일을 찾을 수 없음")
            val picture = Pictures.decode(file, maxSide, meta.read(file).orientation)
            EncodedImage(Base64.getEncoder().encodeToString(jpeg(onWhite(picture))))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ImageUnreadable(e)
        } catch (e: OutOfMemoryError) {
            throw ImageUnreadable(e)
        }
    }

    /** JPEG에는 투명이 없어서 투명한 곳이 검게 나온다. 흰 바탕에 올려 준다. */
    private fun onWhite(src: BufferedImage): BufferedImage {
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, out.width, out.height)
        g.drawImage(src, 0, 0, null)
        g.dispose()
        return out
    }

    private fun jpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull() ?: throw IOException("JPEG로 압축할 수 없음")
        val out = ByteArrayOutputStream()
        try {
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val param = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
                writer.write(null, IIOImage(image, null, null), param)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}
