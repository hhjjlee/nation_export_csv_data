package com.photorenamer.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.Paint
import android.provider.MediaStore
import com.photorenamer.app.testing.FakeMediaProvider
import com.photorenamer.app.testing.FakeMediaProvider.Row
import java.io.File
import java.util.Base64
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 실제 이미지 파일을 읽어 줄이고 다시 압축하는 과정을 진짜 이미지 디코더로 돌려 본다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BitmapImageEncoderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var provider: FakeMediaProvider
    private lateinit var encoder: BitmapImageEncoder
    private val base = "content://media/external_primary/images/media"

    @Before fun setUp() {
        provider = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        encoder = BitmapImageEncoder(RuntimeEnvironment.getApplication().contentResolver)
    }

    /** [bands]를 왼쪽→오른쪽(가로 띠) 또는 위→아래(세로로 긴 그림)로 같은 크기씩 칠한 그림 파일을 갤러리에 둔다. */
    private fun image(id: Long, width: Int, height: Int, png: Boolean, vararg bands: Int): String {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        bands.forEachIndexed { i, color ->
            if (Color.alpha(color) == 0) return@forEachIndexed
            paint.color = color
            if (width >= height) {
                canvas.drawRect(width * i / bands.size.toFloat(), 0f, width * (i + 1) / bands.size.toFloat(), height.toFloat(), paint)
            } else {
                canvas.drawRect(0f, height * i / bands.size.toFloat(), width.toFloat(), height * (i + 1) / bands.size.toFloat(), paint)
            }
        }
        val file = File(tmp.root, "$id" + if (png) ".png" else ".jpg")
        file.outputStream().use { bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it) }
        provider.rows += Row(id, file.name, "Pictures/", file = file, mime = if (png) "image/png" else "image/jpeg")
        return "$base/$id"
    }

    private fun decode(uri: String): Bitmap = runBlocking {
        val encoded = encoder.load(uri)
        assertEquals("image/jpeg", encoded.mimeType)
        val bytes = Base64.getDecoder().decode(encoded.base64)
        // JPEG는 FF D8로 시작한다.
        assertEquals(listOf(0xFF.toByte(), 0xD8.toByte()), bytes.take(2))
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun assertColor(expected: Int, actual: Int) {
        val close = abs(Color.red(expected) - Color.red(actual)) < 40 &&
            abs(Color.green(expected) - Color.green(actual)) < 40 &&
            abs(Color.blue(expected) - Color.blue(actual)) < 40
        assertTrue("기대 ${Integer.toHexString(expected)} 실제 ${Integer.toHexString(actual)}", close)
    }

    @Test fun largePhoto_isShrunkSoTheLongSideIs1024_andKeepsThePicture() {
        val out = decode(image(1, 2000, 1500, png = false, Color.RED, Color.BLUE))

        assertEquals(1024 to 768, out.width to out.height)
        assertColor(Color.RED, out.getPixel(100, 384))
        assertColor(Color.BLUE, out.getPixel(900, 384))
    }

    @Test fun smallImage_isNotEnlarged() {
        val out = decode(image(2, 320, 200, png = true, Color.GREEN))

        assertEquals(320 to 200, out.width to out.height)
        assertColor(Color.GREEN, out.getPixel(160, 100))
    }

    /** 스크롤 캡처처럼 아주 긴 이미지는 위쪽 3:1 구간만 보낸다. */
    @Test fun veryTallCapture_keepsOnlyTheTopPart() {
        // 300×3000, 위에서부터 초록(0~999) · 빨강(1000~1999) · 파랑(2000~2999). 위쪽 900줄만 남아야 한다.
        val out = decode(image(3, 300, 3000, png = true, Color.GREEN, Color.RED, Color.BLUE))

        assertEquals(300 to 900, out.width to out.height)
        assertColor(Color.GREEN, out.getPixel(150, 10))
        assertColor(Color.GREEN, out.getPixel(150, 890))
    }

    /** 파노라마처럼 아주 넓은 이미지는 가운데 3:1 구간만 보낸다. */
    @Test fun veryWidePanorama_keepsTheMiddlePart() {
        // 3000×300, 왼쪽부터 빨강 · 초록 · 파랑. 가운데 900칸(1050~1949)은 전부 초록이다.
        val out = decode(image(4, 3000, 300, png = true, Color.RED, Color.GREEN, Color.BLUE))

        assertEquals(900 to 300, out.width to out.height)
        assertColor(Color.GREEN, out.getPixel(10, 150))
        assertColor(Color.GREEN, out.getPixel(890, 150))
    }

    /** JPEG에는 투명이 없다. 투명한 곳이 검게 나오면 AI가 그림을 잘못 읽으니 흰 바탕이어야 한다. */
    @Test fun transparentPng_isPutOnWhite() {
        val out = decode(image(5, 200, 100, png = true, Color.TRANSPARENT, Color.RED))

        assertColor(Color.WHITE, out.getPixel(50, 50))
        assertColor(Color.RED, out.getPixel(150, 50))
    }

    /**
     * 요즘 폰의 HDR 사진(Ultra HDR)에는 밝기 지도가 덧붙어 있다. 그대로 다시 압축하면 그 지도까지 따라가
     * 평범한 JPEG가 아니게 되므로, 보내기 전에 떼어 낸다.
     * (이 테스트 환경은 HDR 사진 파일을 만들거나 읽지 못해서, 떼어 내는 단계만 확인한다.)
     */
    @Test fun brightnessMapOfAnHdrPhoto_isDroppedBeforeSending() {
        val picture = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888)
        picture.gainmap = Gainmap(Bitmap.createBitmap(20, 15, Bitmap.Config.ARGB_8888))
        assertTrue(picture.hasGainmap())

        picture.dropBrightnessMap()

        assertFalse(picture.hasGainmap())
    }

    @Test fun fileThatIsNotAnImage_isReportedAsUnreadable() {
        val file = File(tmp.root, "broken.jpg").apply { writeText("이건 그림이 아니다") }
        provider.rows += Row(6, file.name, "Pictures/", file = file)

        assertThrows(ImageUnreadable::class.java) { runBlocking { encoder.load("$base/6") } }
    }

    @Test fun missingFile_isReportedAsUnreadable() {
        assertThrows(ImageUnreadable::class.java) { runBlocking { encoder.load("$base/404") } }
    }
}
