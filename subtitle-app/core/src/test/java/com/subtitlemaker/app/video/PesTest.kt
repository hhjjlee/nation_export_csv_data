package com.subtitlemaker.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PesTest {
    /** PTS 5바이트([prefix]: 0x2 = PTS만, 0x3 = PTS+DTS의 PTS). */
    private fun ts(pts: Long, prefix: Int = 0x2): ByteArray = byteArrayOf(
        ((prefix shl 4) or (((pts shr 30) and 7).toInt() shl 1) or 1).toByte(),
        ((pts shr 22) and 0xFF).toByte(),
        ((((pts shr 15) and 0x7F).toInt() shl 1) or 1).toByte(),
        ((pts shr 7) and 0xFF).toByte(),
        (((pts and 0x7F).toInt() shl 1) or 1).toByte(),
    )

    private fun mpeg2(sid: Int, pts: Long?): ByteArray {
        val opt = if (pts != null) ts(pts) else ByteArray(0)
        return byteArrayOf(0, 0, 1, sid.toByte(), 0, 0, 0x80.toByte(), (if (pts != null) 0x80 else 0).toByte(), opt.size.toByte()) +
            opt + ByteArray(20) { 7 }
    }

    @Test fun mpeg2Header_givesPts() {
        val big = (1L shl 33) - 12345
        assertEquals(big, Pes.pts(mpeg2(0xC0, big), 0, 40))
        assertEquals(900_000L, Pes.pts(mpeg2(0xE0, 900_000), 0, 40))
    }

    @Test fun mpeg2Header_withoutPts_isNull() = assertNull(Pes.pts(mpeg2(0xC0, null), 0, 40))

    @Test fun mpeg1Header_withStuffingAndBufferSize_givesPts() {
        val b = byteArrayOf(0, 0, 1, 0xC0.toByte(), 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0x40, 0x20) + ts(123_456, prefix = 0x3) + ts(1, prefix = 0x1)
        assertEquals(123_456L, Pes.pts(b, 0, b.size))
    }

    @Test fun headerWithoutTimestamps_orCut_isNull() {
        assertNull(Pes.pts(mpeg2(0xBE, 5), 0, 40)) // 채움 스트림
        assertNull(Pes.pts(mpeg2(0xC0, 5), 0, 12)) // 머리가 잘림
        assertNull(Pes.pts(ByteArray(20), 0, 20)) // 시작 코드가 아님
    }

    @Test fun brokenMarkerBits_areRejected() {
        val b = mpeg2(0xC0, 5)
        b[13] = (b[13].toInt() and 0xFE).toByte()
        assertNull(Pes.pts(b, 0, b.size))
    }

    @Test fun unwrap_followsClockAcrossWrap() {
        val near = (1L shl 33) - 1000
        assertEquals((1L shl 33) + 500, Pes.unwrap(500, near))
        assertEquals(near - 10, Pes.unwrap(near - 10, near))
        assertEquals(2000L, Pes.unwrap(2000, 1000))
    }

    @Test fun toUs_converts90kHzTicks() = assertEquals(1_000_000L, Pes.toUs(90_000))
}
