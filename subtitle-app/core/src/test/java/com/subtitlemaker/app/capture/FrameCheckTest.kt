package com.subtitlemaker.app.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCheckTest {
    private val black = 0xFF000000.toInt()

    @Test fun allTransparent_isBlank() = assertTrue(FrameCheck.isBlank(IntArray(64)))

    @Test fun allBlack_isBlank() = assertTrue(FrameCheck.isBlank(IntArray(64) { black }))

    @Test fun nothingToLookAt_isBlank() = assertTrue(FrameCheck.isBlank(IntArray(0)))

    @Test fun nearlyBlackNoise_isStillBlank() =
        assertTrue(FrameCheck.isBlank(IntArray(64) { if (it % 2 == 0) 0xFF060504.toInt() else black }))

    @Test fun onePixelWithAPicture_isNotBlank() {
        val pixels = IntArray(64) { black }
        pixels[37] = 0xFF001900.toInt()
        assertFalse(FrameCheck.isBlank(pixels))
    }

    @Test fun eachChannelCounts() {
        assertFalse(FrameCheck.isBlank(intArrayOf(0xFF400000.toInt())))
        assertFalse(FrameCheck.isBlank(intArrayOf(0xFF000040.toInt())))
    }

    @Test fun ordinaryPicture_isNotBlank() = assertFalse(FrameCheck.isBlank(IntArray(64) { 0xFF808080.toInt() }))

    @Test fun samplePoints_coverTheWholeFrame() {
        val points = FrameCheck.samplePoints(1920, 1080)
        assertTrue(points.size >= 64)
        assertTrue(points.all { (x, y) -> x in 0 until 1920 && y in 0 until 1080 })
        // 네 귀퉁이 쪽과 가운데가 모두 들어 있다.
        assertTrue(points.any { (x, y) -> x < 480 && y < 270 })
        assertTrue(points.any { (x, y) -> x > 1440 && y > 810 })
        assertTrue(points.any { (x, y) -> x in 800..1120 && y in 400..680 })
    }

    @Test fun samplePoints_tinyFrame_staysInside() {
        val points = FrameCheck.samplePoints(3, 2)
        assertTrue(points.isNotEmpty())
        assertTrue(points.all { (x, y) -> x in 0 until 3 && y in 0 until 2 })
    }

    @Test fun samplePoints_emptyFrame_hasNone() = assertTrue(FrameCheck.samplePoints(0, 100).isEmpty())
}
