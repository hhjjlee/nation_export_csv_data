package com.photorenamer.desktop.testing

import java.awt.Color
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skiko.toBitmap

/** 테스트용 이미지 파일의 내용을 만든다. */
object TestImages {
    /** JPEG에 넣을 사진 정보. [taken]은 "2026:12:10 09:30:00" 꼴, [orientation]은 1–8. */
    class Exif(val taken: String? = null, val orientation: Int? = null)

    /** 네 귀퉁이 색이 다른 그림: 왼쪽 위 빨강, 오른쪽 위 초록, 왼쪽 아래 파랑, 오른쪽 아래 노랑. 회전을 알아볼 수 있다. */
    val corners: (Graphics2D, Int, Int) -> Unit = { g, w, h ->
        g.color = Color.RED; g.fillRect(0, 0, w / 2, h / 2)
        g.color = Color.GREEN; g.fillRect(w / 2, 0, w - w / 2, h / 2)
        g.color = Color.BLUE; g.fillRect(0, h / 2, w / 2, h - h / 2)
        g.color = Color.YELLOW; g.fillRect(w / 2, h / 2, w - w / 2, h - h / 2)
    }

    fun image(w: Int, h: Int, type: Int = BufferedImage.TYPE_INT_RGB, paint: (Graphics2D, Int, Int) -> Unit = corners): BufferedImage {
        val img = BufferedImage(w, h, type)
        val g = img.createGraphics()
        paint(g, w, h)
        g.dispose()
        return img
    }

    fun jpeg(w: Int, h: Int, exif: Exif? = null, paint: (Graphics2D, Int, Int) -> Unit = corners): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = 0.95f
            }
            writer.write(null, IIOImage(image(w, h, paint = paint), null, null), param)
        }
        writer.dispose()
        val plain = out.toByteArray()
        return if (exif == null) plain else withExif(plain, exif)
    }

    /** [transparent]면 전체가 투명한 PNG. */
    fun png(w: Int, h: Int, transparent: Boolean = false, paint: (Graphics2D, Int, Int) -> Unit = corners): ByteArray {
        val img = if (transparent) BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB) else image(w, h, paint = paint)
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    fun webp(w: Int = 40, h: Int = 20): ByteArray =
        Image.makeFromBitmap(image(w, h, BufferedImage.TYPE_INT_ARGB).toBitmap()).encodeToData(EncodedImageFormat.WEBP, 100)!!.bytes

    fun read(bytes: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(bytes))

    /** JPEG의 맨 앞(SOI 바로 뒤)에 EXIF 조각을 끼워 넣는다. */
    private fun withExif(jpeg: ByteArray, exif: Exif): ByteArray {
        val tiff = tiff(exif)
        val body = "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + tiff
        val len = body.size + 2
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + body
        return jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
    }

    /** 큰 끝(MM) TIFF: IFD0(회전, Exif IFD 위치) + Exif IFD(촬영 시각). */
    private fun tiff(exif: Exif): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8); out.write(v) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        val ifd0Entries = (if (exif.orientation != null) 1 else 0) + (if (exif.taken != null) 1 else 0)
        val ifd0Size = 2 + ifd0Entries * 12 + 4
        val subIfdAt = 8 + ifd0Size
        out.write(byteArrayOf(0x4D, 0x4D, 0x00, 0x2A)); u32(8)
        u16(ifd0Entries)
        exif.orientation?.let { u16(0x0112); u16(3); u32(1); u16(it); u16(0) }
        if (exif.taken != null) { u16(0x8769); u16(4); u32(1); u32(subIfdAt) }
        u32(0)
        exif.taken?.let { taken ->
            val text = taken.toByteArray(Charsets.US_ASCII) + 0
            u16(1)
            u16(0x9003); u16(2); u32(text.size); u32(subIfdAt + 2 + 12 + 4)
            u32(0)
            out.write(text)
        }
        return out.toByteArray()
    }
}
