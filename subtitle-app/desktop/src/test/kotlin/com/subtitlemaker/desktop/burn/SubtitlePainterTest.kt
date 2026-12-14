package com.subtitlemaker.desktop.burn

import java.awt.image.BufferedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlePainterTest {
    private fun opaque(img: BufferedImage, white: Boolean): Int {
        var n = 0
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val argb = img.getRGB(x, y)
            val a = argb ushr 24
            val rgb = argb and 0xFFFFFF
            if (a > 200 && (!white || rgb == 0xFFFFFF)) n++
        }
        return n
    }

    @Test
    fun everyPictureHasTheSameSize_soTheStripNeverJumps() {
        val p = SubtitlePainter(1280, 720)
        assertEquals(p.stripWidth to p.stripHeight, p.paint("짧은 말").let { it.width to it.height })
        assertEquals(p.stripWidth to p.stripHeight, p.paint("아주 긴 자막 ".repeat(30)).let { it.width to it.height })
        assertEquals(1280, p.stripWidth)
    }

    @Test
    fun blank_isFullyTransparent() {
        val img = SubtitlePainter(640, 360).paint(null)
        assertEquals(0, opaque(img, white = false))
        var any = 0
        for (y in 0 until img.height) for (x in 0 until img.width) if (img.getRGB(x, y) ushr 24 != 0) any++
        assertEquals(0, any)
    }

    @Test
    fun koreanText_drawsWhiteLettersNearTheBottom() {
        val p = SubtitlePainter(640, 360)
        assertTrue("한글 글꼴: ${p.fontName}", p.canShowKorean)
        val img = p.paint("안녕하세요")
        val bottomHalf = img.getSubimage(0, img.height / 2, img.width, img.height / 2)
        assertTrue(opaque(bottomHalf, white = true) > 50)
        val topHalf = img.getSubimage(0, 0, img.width, img.height / 2)
        assertEquals(0, opaque(topHalf, white = true))
    }

    @Test
    fun longLines_wrapInsideTheFrame() {
        val p = SubtitlePainter(640, 360)
        assertTrue(p.wrap("가".repeat(200)).lines().size > 1)
        assertTrue(p.wrap("가".repeat(200)).lines().all { it.length <= p.maxChars })
    }
}
