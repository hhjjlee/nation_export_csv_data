package com.photorenamer.desktop.files

import com.drew.imaging.ImageMetadataReader
import com.photorenamer.app.media.ImageUnreadable
import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.testing.TestImages
import com.photorenamer.desktop.testing.TestImages.Exif
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopImageEncoderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath()
    private val meta = ExifMetaReader()
    private val gateway by lazy { FolderGateway(meta).also { it.show(Source.Folder(dir)) } }
    private val encoder by lazy { DesktopImageEncoder(gateway, meta) }

    private fun put(name: String, bytes: ByteArray): Path = Files.write(dir.resolve(name), bytes)

    private suspend fun uriOf(name: String): String = gateway.listPhotos().single { it.name == name }.uri

    private suspend fun encoded(name: String): ByteArray {
        val e = encoder.load(uriOf(name))
        assertEquals("image/jpeg", e.mimeType)
        return Base64.getDecoder().decode(e.base64)
    }

    private fun near(expected: Color, rgb: Int): Boolean {
        val c = Color(rgb)
        return abs(c.red - expected.red) < 40 && abs(c.green - expected.green) < 40 && abs(c.blue - expected.blue) < 40
    }

    @Test fun encoder_shrinksToMaxSide() = runBlocking {
        put("big.jpg", TestImages.jpeg(4000, 3000))

        val out = TestImages.read(encoded("big.jpg"))

        assertEquals(1024 to 768, out.width to out.height)
        assertTrue(near(Color.RED, out.getRGB(5, 5)))
        assertTrue(near(Color.YELLOW, out.getRGB(1018, 762)))
    }

    @Test fun encoder_doesNotEnlargeSmallImages() = runBlocking {
        put("small.png", TestImages.png(40, 20))

        val out = TestImages.read(encoded("small.png"))

        assertEquals(40 to 20, out.width to out.height)
    }

    /** 스크롤 캡처처럼 아주 긴 그림은 통째로 줄이면 글자를 읽을 수 없다. 폰과 같이 위쪽 3:1 구간만 보낸다. */
    @Test fun encoder_cropsVeryTallImages() = runBlocking {
        put("long.png", TestImages.png(1000, 9000) { g, w, h ->
            g.color = Color.GREEN; g.fillRect(0, 0, w, 3000)
            g.color = Color.RED; g.fillRect(0, 3000, w, h - 3000)
        })

        val out = TestImages.read(encoded("long.png"))

        assertEquals(341 to 1024, out.width to out.height)
        assertTrue("맨 위", near(Color.GREEN, out.getRGB(170, 3)))
        assertTrue("맨 아래도 위쪽 3000줄 안이어야 한다", near(Color.GREEN, out.getRGB(170, 1015)))
    }

    @Test fun encoder_putsTransparentOnWhite() = runBlocking {
        put("clear.png", TestImages.png(60, 40, transparent = true))

        val out = TestImages.read(encoded("clear.png"))

        assertTrue(near(Color.WHITE, out.getRGB(30, 20)))
    }

    @Test fun encoder_turnsThePictureUpright() = runBlocking {
        put("turned.jpg", TestImages.jpeg(400, 200, Exif(orientation = 6)))

        val out = TestImages.read(encoded("turned.jpg"))

        assertEquals(200 to 400, out.width to out.height)
        assertTrue("왼쪽 위(빨강)가 오른쪽 위로", near(Color.RED, out.getRGB(190, 10)))
    }

    /** 위치 같은 사진 정보가 AI로 가지 않는다: 보낸 그림에는 그림만 있다. */
    @Test fun encoder_outputHasNoExif() = runBlocking {
        put("a.jpg", TestImages.jpeg(400, 200, Exif(taken = "2026:12:10 09:30:00", orientation = 1)))

        val meta = ImageMetadataReader.readMetadata(ByteArrayInputStream(encoded("a.jpg")))

        val names = meta.directories.map { it.name }
        assertTrue(names.toString(), names.none { it.contains("Exif") || it.contains("GPS") || it.contains("XMP") })
    }

    @Test fun encoder_ofUnreadable_throwsImageUnreadable() = runBlocking {
        put("broken.jpg", ByteArray(3000) { 9 })
        val uri = uriOf("broken.jpg")

        try {
            encoder.load(uri)
            fail("읽을 수 없으면 ImageUnreadable")
        } catch (e: ImageUnreadable) {
            // 기대한 대로
        }
    }

    @Test fun encoder_ofADeletedFile_throwsImageUnreadable() = runBlocking {
        val f = put("a.jpg", TestImages.jpeg(40, 20))
        val uri = uriOf("a.jpg")
        Files.delete(f)

        try {
            encoder.load(uri)
            fail("없는 파일이면 ImageUnreadable")
        } catch (e: ImageUnreadable) {
            // 기대한 대로
        }
    }

    @Test fun encoder_afterRename_readsTheNewPath() = runBlocking {
        put("a.jpg", TestImages.jpeg(400, 200))
        val uri = uriOf("a.jpg")
        gateway.rename(uri, "새 이름.jpg")

        val out: BufferedImage = TestImages.read(Base64.getDecoder().decode(encoder.load(uri).base64))

        assertEquals(400 to 200, out.width to out.height)
    }

    @Test fun encoder_neverChangesTheOriginal() = runBlocking {
        val bytes = TestImages.jpeg(400, 200, Exif(orientation = 6))
        val f = put("a.jpg", bytes)
        val modified = Files.getLastModifiedTime(f)

        encoded("a.jpg")

        assertTrue(bytes.contentEquals(Files.readAllBytes(f)))
        assertEquals(modified, Files.getLastModifiedTime(f))
    }
}
