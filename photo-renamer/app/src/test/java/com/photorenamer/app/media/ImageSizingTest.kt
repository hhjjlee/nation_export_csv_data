package com.photorenamer.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSizingTest {
    @Test fun smallImage_isSentAsIs() {
        val p = ImageSizing.plan(800, 600, 1024)
        assertEquals(SizePlan(800, 600, 0, 0, 800, 600), p)
        assertFalse(p.cropped)
    }

    @Test fun largeLandscape_isScaledSoLongSideIs1024() {
        assertEquals(SizePlan(1024, 768, 0, 0, 1024, 768), ImageSizing.plan(4000, 3000, 1024))
    }

    @Test fun largePortrait_isScaledSoLongSideIs1024() {
        assertEquals(SizePlan(768, 1024, 0, 0, 768, 1024), ImageSizing.plan(3000, 4000, 1024))
    }

    @Test fun phoneScreenshot_isNotCropped() {
        val p = ImageSizing.plan(1080, 2400, 1024)
        assertEquals(SizePlan(461, 1024, 0, 0, 461, 1024), p)
        assertFalse(p.cropped)
    }

    /** 스크롤 캡처처럼 아주 긴 이미지를 통째로 줄이면 글자를 읽을 수 없으니, 위쪽 3:1 구간만 보낸다. */
    @Test fun veryTallCapture_keepsOnlyTheTopPart() {
        val p = ImageSizing.plan(1080, 20000, 1024)
        assertEquals(SizePlan(341, 6321, 0, 0, 341, 1024), p)
        assertTrue(p.cropped)
    }

    @Test fun veryWidePanorama_keepsTheMiddlePart() {
        val p = ImageSizing.plan(12000, 2000, 1024)
        assertEquals(SizePlan(2048, 341, 512, 0, 1024, 341), p)
        assertTrue(p.cropped)
    }

    @Test fun brokenSizes_neverProduceZero() {
        val p = ImageSizing.plan(0, 0, 1024)
        assertEquals(SizePlan(1, 1, 0, 0, 1, 1), p)
    }
}
