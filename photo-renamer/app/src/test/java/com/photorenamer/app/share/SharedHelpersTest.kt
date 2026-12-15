package com.photorenamer.app.share

import com.photorenamer.app.media.ImageTypes
import com.photorenamer.app.testing.SEOUL
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedHelpersTest {
    // ── 내용 비교 ──────────────────────────────────────────────

    private fun data(size: Int, seed: Int = 0) = ByteArray(size) { (it * 7 + seed).toByte() }

    /** 한 번에 조금씩만 내주는 흐름(네트워크·다른 앱의 파일은 이렇게 올 수 있다). */
    private class Trickle(private val bytes: ByteArray, private val chunk: Int) : InputStream() {
        private var at = 0
        override fun read(): Int = if (at < bytes.size) bytes[at++].toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= bytes.size) return -1
            val n = minOf(len, chunk, bytes.size - at)
            System.arraycopy(bytes, at, b, off, n)
            at += n
            return n
        }
    }

    @Test fun sameBytes_trueOnlyWhenEveryByteMatches() {
        val a = data(200_000)
        assertTrue(sameBytes(ByteArrayInputStream(a), ByteArrayInputStream(a.copyOf())))
        assertFalse(sameBytes(ByteArrayInputStream(a), ByteArrayInputStream(a.copyOf().also { it[199_999] = 1 })))
        assertFalse(sameBytes(ByteArrayInputStream(a), ByteArrayInputStream(a.copyOf().also { it[0] = 1 })))
    }

    @Test fun sameBytes_differentLengths_areDifferent() {
        val a = data(70_000)
        assertFalse(sameBytes(ByteArrayInputStream(a), ByteArrayInputStream(a.copyOf(69_999))))
        assertFalse(sameBytes(ByteArrayInputStream(a.copyOf(69_999)), ByteArrayInputStream(a)))
        assertTrue(sameBytes(ByteArrayInputStream(ByteArray(0)), ByteArrayInputStream(ByteArray(0))))
    }

    @Test fun sameBytes_doesNotDependOnHowTheBytesArrive() {
        val a = data(150_000)
        assertTrue(sameBytes(Trickle(a, 7), Trickle(a.copyOf(), 4_099)))
        assertFalse(sameBytes(Trickle(a, 7), Trickle(a.copyOf().also { it[100_000] = 9 }, 4_099)))
    }

    // ── 사진 안의 촬영 시각 ────────────────────────────────────

    @Test fun exifTime_isReadAsLocalTimeOfThePhone() {
        assertEquals(
            LocalDateTime.of(2026, 11, 3, 14, 22, 10).atZone(SEOUL).toInstant().toEpochMilli(),
            parseExifTime("2026:11:03 14:22:10", SEOUL),
        )
    }

    @Test fun exifTime_thatIsMissingOrNonsense_isIgnored() {
        assertNull(parseExifTime(null, SEOUL))
        assertNull(parseExifTime("", SEOUL))
        assertNull(parseExifTime("0000:00:00 00:00:00", SEOUL))
        assertNull(parseExifTime("    :  :     :  :  ", SEOUL))
        assertNull(parseExifTime("2026-11-03", SEOUL))
    }

    // ── 이미지 종류 ────────────────────────────────────────────

    @Test fun imageTypes_goBothWays() {
        assertEquals("image/jpeg", ImageTypes.mimeOf(".JPG"))
        assertEquals("image/png", ImageTypes.mimeOf("png"))
        assertNull(ImageTypes.mimeOf(".pdf"))
        assertEquals(".jpg", ImageTypes.extensionOf("image/jpeg"))
        assertEquals(".heic", ImageTypes.extensionOf("IMAGE/HEIC"))
        assertNull(ImageTypes.extensionOf("application/pdf"))
        assertNull(ImageTypes.extensionOf(null))
    }
}
