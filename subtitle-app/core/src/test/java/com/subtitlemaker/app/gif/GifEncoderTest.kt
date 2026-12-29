package com.subtitlemaker.app.gif

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 만든 GIF를 자바의 GIF 해독기(javax.imageio)로 다시 읽어 확인한다. */
class GifEncoderTest {
    private fun encode(
        width: Int,
        height: Int,
        frames: List<IntArray>,
        delays: List<Int> = frames.map { 10 },
        dither: Boolean = false,
        maxColors: Int = 256,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val enc = GifEncoder(out, width, height, dither = dither, maxColors = maxColors)
        frames.forEachIndexed { i, f -> enc.addFrame(f, delays[i]) }
        enc.finish()
        return out.toByteArray()
    }

    private class Decoded(val width: Int, val height: Int, val frames: List<IntArray>, val delays: List<Int>, val loop: Int?)

    private fun decode(bytes: ByteArray): Decoded {
        val reader = ImageIO.getImageReadersByFormatName("gif").next()
        reader.input = ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
        val count = reader.getNumImages(true)
        val frames = ArrayList<IntArray>()
        val delays = ArrayList<Int>()
        var loop: Int? = null
        for (i in 0 until count) {
            val img = reader.read(i)
            frames += IntArray(img.width * img.height) { p -> img.getRGB(p % img.width, p / img.width) and 0xFFFFFF }
            val root = reader.getImageMetadata(i).getAsTree("javax_imageio_gif_image_1.0") as IIOMetadataNode
            val gce = root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
            delays += gce.getAttribute("delayTime").toInt()
            val apps = root.getElementsByTagName("ApplicationExtension")
            for (a in 0 until apps.length) {
                val node = apps.item(a) as IIOMetadataNode
                if (node.getAttribute("applicationID") == "NETSCAPE") {
                    val data = node.userObject as ByteArray
                    loop = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
                }
            }
        }
        return Decoded(reader.getWidth(0), reader.getHeight(0), frames, delays, loop)
    }

    private fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b

    @Test fun header_isGif89a_withScreenSize() {
        val bytes = encode(300, 2, listOf(IntArray(600) { 0x112233 }))
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        // 가로·세로는 2바이트(작은 자리 먼저): 300 = 0x012C.
        assertArrayEquals(byteArrayOf(0x2C, 0x01, 0x02, 0x00), bytes.copyOfRange(6, 10))
        assertEquals(0x3B, bytes.last().toInt())
        val d = decode(bytes)
        assertEquals(300, d.width)
        assertEquals(2, d.height)
    }

    @Test fun fewColors_comeBackExactly() {
        val frame = intArrayOf(
            0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF,
            0x000000, 0x010101, 0xFF0000, 0x123456,
        )
        val d = decode(encode(4, 2, listOf(frame)))
        assertArrayEquals(frame, d.frames.single())
    }

    @Test fun singleColorFrame_works() {
        val frame = IntArray(9) { 0x7F7F7F }
        assertArrayEquals(frame, decode(encode(3, 3, listOf(frame))).frames.single())
    }

    @Test fun alphaIsIgnored() {
        val opaque = intArrayOf(0xFF102030.toInt(), 0xFF405060.toInt())
        val plain = intArrayOf(0x102030, 0x405060)
        assertArrayEquals(encode(2, 1, listOf(plain)), encode(2, 1, listOf(opaque)))
    }

    @Test fun frames_keepOrderAndDelays() {
        val a = IntArray(4) { 0xFF0000 }
        val b = IntArray(4) { 0x00FF00 }
        val c = intArrayOf(0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF)
        val d = decode(encode(2, 2, listOf(a, b, c), delays = listOf(10, 7, 6)))
        assertEquals(3, d.frames.size)
        assertArrayEquals(a, d.frames[0])
        assertArrayEquals(b, d.frames[1])
        assertArrayEquals(c, d.frames[2])
        assertEquals(listOf(10, 7, 6), d.delays)
    }

    @Test fun loopsForever() {
        assertEquals(0, decode(encode(1, 1, listOf(intArrayOf(0)))).loop)
    }

    @Test fun bigNoisyImage_survivesDictionaryResets() {
        // 16색 무작위 무늬: LZW 사전(4096개)이 여러 번 가득 차 비워진다.
        val random = Random(7)
        val colors = IntArray(16) { rgb(it * 17, 255 - it * 17, (it * 53) and 0xFF) }
        val frame = IntArray(256 * 256) { colors[random.nextInt(16)] }
        assertArrayEquals(frame, decode(encode(256, 256, listOf(frame))).frames.single())
    }

    @Test fun twoHundredFiftySixColors_comeBackExactly() {
        val frame = IntArray(256 * 4) { rgb(it % 256, (it % 256) xor 0x55, 255 - it % 256) }
        assertArrayEquals(frame, decode(encode(256, 4, listOf(frame))).frames.single())
    }

    @Test fun photoLikeImage_isReducedTo256Colors_andStaysClose() {
        // 색이 수천 가지인 부드러운 그림.
        val w = 128
        val h = 128
        val frame = IntArray(w * h) { p ->
            val x = p % w
            val y = p / w
            rgb(x * 2, y * 2, (x + y))
        }
        val got = decode(encode(w, h, listOf(frame))).frames.single()
        assertTrue("256색 이하여야 한다", got.toSet().size <= 256)
        // 두 방향으로 고르게 퍼진 색을 256칸으로 나누면 채널 평균 오차는 이론상 3.6쯤이다. 16색 수준(오차 16 이상)이면 걸린다.
        assertTrue("평균 오차 ${meanError(frame, got)}", meanError(frame, got) < 6.0)
    }

    @Test fun dither_keepsAverageColorWhenPaletteIsSmall() {
        // 8×8 구역마다 한 가지 회색(64단계)인 그림을 8색으로 줄인다: 그냥 줄이면 구역 색이 가까운 8색 중 하나로 뭉개지고,
        // 디더를 켜면 두 색을 섞어 구역의 평균색이 원본에 가까워진다.
        val w = 64
        val h = 64
        val frame = IntArray(w * h) { p -> ((p / w / 8 * 8 + p % w / 8) * 4).let { v -> rgb(v, v, v) } }
        val plain = decode(encode(w, h, listOf(frame), maxColors = 8)).frames.single()
        val dithered = decode(encode(w, h, listOf(frame), dither = true, maxColors = 8)).frames.single()
        val plainError = blockError(frame, plain, w, h)
        val ditheredError = blockError(frame, dithered, w, h)
        assertTrue("디더 $ditheredError < 그냥 $plainError", ditheredError < plainError * 0.6)
    }

    @Test fun wrongFrameSize_isRejected() {
        val enc = GifEncoder(ByteArrayOutputStream(), 4, 4)
        assertThrows(IllegalArgumentException::class.java) { enc.addFrame(IntArray(15), 10) }
    }

    @Test fun zeroSize_isRejected() {
        assertThrows(IllegalArgumentException::class.java) { GifEncoder(ByteArrayOutputStream(), 0, 4) }
    }

    private fun channels(c: Int) = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)

    private fun meanError(a: IntArray, b: IntArray): Double {
        var sum = 0L
        for (i in a.indices) {
            val x = channels(a[i])
            val y = channels(b[i])
            for (k in 0..2) sum += abs(x[k] - y[k])
        }
        return sum / (a.size * 3.0)
    }

    /** 8×8 구역마다 평균 밝기의 차이를 구해 평균한다. */
    private fun blockError(a: IntArray, b: IntArray, w: Int, h: Int): Double {
        var total = 0.0
        var blocks = 0
        for (by in 0 until h step 8) for (bx in 0 until w step 8) {
            var sa = 0
            var sb = 0
            for (y in by until by + 8) for (x in bx until bx + 8) {
                sa += channels(a[y * w + x])[0]
                sb += channels(b[y * w + x])[0]
            }
            total += abs(sa - sb) / 64.0
            blocks++
        }
        return total / blocks
    }
}
