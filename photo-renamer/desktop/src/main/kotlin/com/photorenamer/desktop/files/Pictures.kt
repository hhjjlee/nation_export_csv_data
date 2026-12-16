package com.photorenamer.desktop.files

import com.photorenamer.app.media.ImageSizing
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.imageio.stream.ImageInputStream
import kotlin.math.max
import kotlin.math.min
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skiko.toBufferedImage

/** 사진 파일을 화면이나 AI에 쓸 크기의 그림으로 읽는다. 원본 파일은 읽기만 한다. */
object Pictures {
    init {
        // 읽는 동안 임시 파일을 만들지 않는다.
        ImageIO.setUseCache(false)
    }

    /**
     * [file]을 읽어 바로 세운 그림을 준다([orientation]은 EXIF 회전 값 1–8).
     * 크기는 폰과 같은 규칙([ImageSizing.plan])을 따른다: 긴 변이 [maxSide]를 넘지 않게 줄이고(작은 그림은 키우지 않는다),
     * 3:1보다 길쭉하면 세로로 긴 것은 위쪽, 가로로 긴 것은 가운데 구간만 남긴다.
     * 읽을 수 없는 파일이면 [IOException].
     */
    fun decode(file: Path, maxSide: Int, orientation: Int): BufferedImage {
        val upright = try {
            withImageIo(file, maxSide, orientation)
        } catch (e: Exception) {
            // 자바의 기본 부품이 못 읽는 것(WebP, 일부 JPEG)은 화면을 그리는 부품(Skia)으로 읽는다.
            null
        } ?: try {
            decodeWithSkia(Files.readAllBytes(file), maxSide)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("그림을 읽을 수 없음: ${file.fileName}", e)
        }
        return upright
    }

    /**
     * 그림을 읽으려고 파일을 연다. 윈도우에서 자바의 옛 방식(File)으로 열면 그 파일이 잠겨,
     * 읽는 동안 이 앱 자신의 이름 바꾸기가 "다른 프로그램이 쓰고 있어요"로 실패한다. 새 방식(NIO)은 그렇지 않다.
     */
    fun openInput(file: Path): ImageInputStream? {
        val stream = Files.newInputStream(file)
        return try {
            ImageIO.createImageInputStream(stream) ?: stream.close().let { null }
        } catch (e: Throwable) {
            stream.close()
            throw e
        }
    }

    /** ImageIO로 읽는다. 맞는 판독기가 없으면 null. */
    private fun withImageIo(file: Path, maxSide: Int, orientation: Int): BufferedImage? {
        val input = openInput(file) ?: return null
        input.use {
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.setInput(input, true, true)
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                val turned = orientation in 5..8
                // 계획은 바로 세운 모양으로 세우고, 읽을 때는 파일에 저장된 모양으로 바꿔 쓴다.
                val plan = ImageSizing.plan(if (turned) h else w, if (turned) w else h, maxSide)
                val rawW = if (turned) plan.height else plan.width
                val rawH = if (turned) plan.width else plan.height
                // 아주 큰 사진은 건너뛰며 읽어 메모리를 아낀다. 품질을 위해 목표의 두 배보다 작아지지는 않게 한다.
                val step = max(1, min(w / (rawW * 2), h / (rawH * 2)))
                val param = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
                val scaled = scale(reader.read(0, param), rawW, rawH)
                val upright = upright(scaled, orientation)
                return upright.getSubimage(plan.cropLeft, plan.cropTop, plan.cropWidth, plan.cropHeight)
            } finally {
                reader.dispose()
            }
        }
    }

    /** Skia로 읽는다. Skia는 파일에 적힌 회전을 스스로 적용하므로 여기서 다시 돌리지 않는다. */
    internal fun decodeWithSkia(bytes: ByteArray, maxSide: Int): BufferedImage {
        val image = try {
            Image.makeFromEncoded(bytes)
        } catch (e: Exception) {
            throw IOException("그림을 읽을 수 없음", e)
        }
        try {
            val plan = ImageSizing.plan(image.width, image.height, maxSide)
            val bitmap = Bitmap()
            try {
                if (!bitmap.allocN32Pixels(plan.width, plan.height)) throw IOException("그림을 담을 메모리가 모자람")
                val pixels = bitmap.peekPixels() ?: throw IOException("그림을 담을 수 없음")
                if (!image.scalePixels(pixels, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), false)) throw IOException("그림을 줄일 수 없음")
                return bitmap.toBufferedImage().getSubimage(plan.cropLeft, plan.cropTop, plan.cropWidth, plan.cropHeight)
            } finally {
                bitmap.close()
            }
        } finally {
            image.close()
        }
    }

    /** [w]×[h]로 줄인다. 한 번에 절반 넘게 줄이면 거칠어지므로 절반씩 줄여 간다. */
    private fun scale(src: BufferedImage, w: Int, h: Int): BufferedImage {
        var cur = src
        while (cur.width >= w * 2 && cur.height >= h * 2 && (cur.width / 2 > w || cur.height / 2 > h)) {
            cur = draw(cur, max(w, cur.width / 2), max(h, cur.height / 2))
        }
        return if (cur.width == w && cur.height == h && cur.type == BufferedImage.TYPE_INT_ARGB) cur else draw(cur, w, h)
    }

    private fun draw(src: BufferedImage, w: Int, h: Int): BufferedImage {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g: Graphics2D = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    /** EXIF 회전 값에 맞게 돌리거나 뒤집어 바로 세운다. */
    private fun upright(src: BufferedImage, orientation: Int): BufferedImage {
        if (orientation !in 2..8) return src
        val w = src.width
        val h = src.height
        val turned = orientation >= 5
        val outW = if (turned) h else w
        val outH = if (turned) w else h
        val from = src.getRGB(0, 0, w, h, null, 0, w)
        val to = IntArray(outW * outH)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val nx: Int
                val ny: Int
                when (orientation) {
                    2 -> { nx = w - 1 - x; ny = y }
                    3 -> { nx = w - 1 - x; ny = h - 1 - y }
                    4 -> { nx = x; ny = h - 1 - y }
                    5 -> { nx = y; ny = x }
                    6 -> { nx = h - 1 - y; ny = x }
                    7 -> { nx = h - 1 - y; ny = w - 1 - x }
                    else -> { nx = y; ny = w - 1 - x }
                }
                to[ny * outW + nx] = from[y * w + x]
            }
        }
        return BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, outW, outH, to, 0, outW) }
    }
}
