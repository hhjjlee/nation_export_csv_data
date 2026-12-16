package com.photorenamer.desktop.files

import com.photorenamer.desktop.testing.TestImages
import com.photorenamer.desktop.testing.TestImages.Exif
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PicturesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray): Path = Files.write(tmp.root.toPath().resolve(name), bytes)

    private fun near(expected: Color, rgb: Int): Boolean {
        val c = Color(rgb)
        return abs(c.red - expected.red) < 40 && abs(c.green - expected.green) < 40 && abs(c.blue - expected.blue) < 40
    }

    /** 네 귀퉁이의 색: 왼쪽 위, 오른쪽 위, 왼쪽 아래, 오른쪽 아래. */
    private fun cornersOf(img: BufferedImage): List<String> {
        val points = listOf(2 to 2, img.width - 3 to 2, 2 to img.height - 3, img.width - 3 to img.height - 3)
        val known = listOf("빨강" to Color.RED, "초록" to Color.GREEN, "파랑" to Color.BLUE, "노랑" to Color.YELLOW)
        return points.map { (x, y) -> known.firstOrNull { near(it.second, img.getRGB(x, y)) }?.first ?: "?" }
    }

    @Test fun decode_appliesEachOrientation() {
        val f = file("a.png", TestImages.png(40, 20))

        // 1: 그대로
        assertEquals(listOf("빨강", "초록", "파랑", "노랑"), cornersOf(Pictures.decode(f, 1024, 1)))
        // 3: 180도
        assertEquals(listOf("노랑", "파랑", "초록", "빨강"), cornersOf(Pictures.decode(f, 1024, 3)))
        // 6: 시계 방향 90도 — 왼쪽 위(빨강)가 오른쪽 위로 간다
        val six = Pictures.decode(f, 1024, 6)
        assertEquals(20 to 40, six.width to six.height)
        assertEquals(listOf("파랑", "빨강", "노랑", "초록"), cornersOf(six))
        // 8: 반시계 방향 90도 — 왼쪽 위(빨강)가 왼쪽 아래로 간다
        val eight = Pictures.decode(f, 1024, 8)
        assertEquals(20 to 40, eight.width to eight.height)
        assertEquals(listOf("초록", "노랑", "빨강", "파랑"), cornersOf(eight))
    }

    @Test fun decode_appliesTheMirroredOrientationsToo() {
        val f = file("a.png", TestImages.png(40, 20))

        assertEquals(listOf("초록", "빨강", "노랑", "파랑"), cornersOf(Pictures.decode(f, 1024, 2)))
        assertEquals(listOf("파랑", "노랑", "빨강", "초록"), cornersOf(Pictures.decode(f, 1024, 4)))
        assertEquals(listOf("빨강", "파랑", "초록", "노랑"), cornersOf(Pictures.decode(f, 1024, 5)))
        assertEquals(listOf("노랑", "초록", "파랑", "빨강"), cornersOf(Pictures.decode(f, 1024, 7)))
    }

    @Test fun decode_shrinksBigPicturesAndKeepsSmallOnes() {
        val big = Pictures.decode(file("big.jpg", TestImages.jpeg(4000, 3000)), 1024, 1)
        val small = Pictures.decode(file("small.png", TestImages.png(40, 20)), 1024, 1)

        assertEquals(1024 to 768, big.width to big.height)
        assertEquals(listOf("빨강", "초록", "파랑", "노랑"), cornersOf(big))
        assertEquals(40 to 20, small.width to small.height)
    }

    @Test fun decode_ofARotatedBigPicture_sizesTheUprightShape() {
        val f = file("tall.jpg", TestImages.jpeg(4000, 3000))

        val upright = Pictures.decode(f, 1024, 6)

        assertEquals(768 to 1024, upright.width to upright.height)
        assertEquals(listOf("파랑", "빨강", "노랑", "초록"), cornersOf(upright))
    }

    @Test fun decode_ofWebp_works() {
        val img = Pictures.decode(file("a.webp", TestImages.webp(40, 20)), 1024, 1)

        assertEquals(40 to 20, img.width to img.height)
        assertEquals(listOf("빨강", "초록", "파랑", "노랑"), cornersOf(img))
    }

    @Test fun decode_ofGifAndBmp_works() {
        val src = TestImages.image(40, 20)
        for (format in listOf("gif", "bmp")) {
            val f = tmp.root.toPath().resolve("a.$format")
            assertTrue(javax.imageio.ImageIO.write(src, format, f.toFile()))

            assertEquals(format, listOf("빨강", "초록", "파랑", "노랑"), cornersOf(Pictures.decode(f, 1024, 1)))
        }
    }

    /** 다른 길(Skia)로 읽을 때는 그 부품이 회전을 스스로 적용한다. 두 번 돌리지 않는지 본다. */
    @Test fun secondDecoder_turnsThePictureExactlyOnce() {
        val bytes = TestImages.jpeg(40, 20, Exif(orientation = 6))

        val img = Pictures.decodeWithSkia(bytes, 1024)

        assertEquals(20 to 40, img.width to img.height)
        assertEquals(listOf("파랑", "빨강", "노랑", "초록"), cornersOf(img))
    }

    @Test fun decode_ofGarbage_throws() {
        for (bytes in listOf(ByteArray(0), byteArrayOf(1, 2, 3), ByteArray(5000) { 7 })) {
            try {
                Pictures.decode(file("x.jpg", bytes), 1024, 1)
                fail("읽을 수 없는 파일은 예외여야 한다")
            } catch (e: IOException) {
                // 기대한 대로
            }
        }
    }

    /**
     * 사진을 읽는 동안에도 그 사진의 이름을 바꿀 수 있어야 한다.
     * (자바의 옛 방식으로 열면 윈도우에서 그 파일이 잠겨, 우리 앱이 우리 앱의 이름 바꾸기를 막는다.)
     */
    @Test fun openingAPicture_doesNotStopItsOwnRename() {
        val photo = file("바다.jpg", TestImages.jpeg(40, 30))

        Pictures.openInput(photo).use {
            Files.move(photo, photo.resolveSibling("새 이름.jpg"))
        }

        assertTrue(Files.exists(tmp.root.toPath().resolve("새 이름.jpg")))
    }
}
