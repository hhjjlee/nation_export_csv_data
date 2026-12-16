package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleLayoutTest {
    @Test fun defaultStyle_matchesOldBurnIn() {
        val s = SubtitleStyle()
        assertEquals(59, SubtitleLayout.textSizePx(s, 1920, 1080))
        assertEquals(29, SubtitleLayout.maxChars(s, 1920, 1080))
        assertEquals(-0.92f, SubtitleLayout.backgroundAnchorY(s), 1e-4f)
        assertEquals(-1f, SubtitleLayout.overlayAnchorY(s), 0f)
        assertEquals(0.92f, SubtitleLayout.verticalBias(s), 1e-4f)
    }

    @Test fun double_size() {
        assertEquals(118, SubtitleLayout.textSizePx(SubtitleStyle(sizePercent = 200), 1920, 1080))
    }

    @Test fun top_and_middle() {
        val top = SubtitleStyle(verticalPercent = SubtitleStyle.TOP)
        assertEquals(-0.88f, SubtitleLayout.verticalBias(top), 1e-4f)
        assertEquals(0.88f, SubtitleLayout.backgroundAnchorY(top), 1e-4f)
        assertEquals(1f, SubtitleLayout.overlayAnchorY(top), 0f)
        val mid = SubtitleStyle(verticalPercent = SubtitleStyle.MIDDLE)
        assertEquals(0f, SubtitleLayout.verticalBias(mid), 0f)
        assertEquals(0f, SubtitleLayout.overlayAnchorY(mid), 0f)
    }

    @Test fun tinyVideo_minimums() {
        assertEquals(12, SubtitleLayout.textSizePx(SubtitleStyle(), 100, 100))
        assertEquals(8, SubtitleLayout.maxChars(SubtitleStyle(), 100, 100))
    }

    @Test fun backgroundAlpha() {
        assertEquals(0, SubtitleLayout.backgroundAlpha(SubtitleBackground.NONE))
        assertEquals(0xAA, SubtitleLayout.backgroundAlpha(SubtitleBackground.TRANSLUCENT))
        assertEquals(0xEE, SubtitleLayout.backgroundAlpha(SubtitleBackground.SOLID))
    }

    @Test fun overlayTop_bottomStyle_putsBoxBottomAt96Percent() =
        assertEquals(860, SubtitleLayout.overlayTopPx(SubtitleStyle(), 1000, 100))

    @Test fun overlayTop_topStyle_putsBoxTopAt6Percent() =
        assertEquals(60, SubtitleLayout.overlayTopPx(SubtitleStyle(verticalPercent = SubtitleStyle.TOP), 1000, 100))

    @Test fun overlayTop_middleStyle_centersBox() =
        assertEquals(450, SubtitleLayout.overlayTopPx(SubtitleStyle(verticalPercent = SubtitleStyle.MIDDLE), 1000, 100))

    @Test fun overlayTop_staysInsideFrame() {
        assertEquals(0, SubtitleLayout.overlayTopPx(SubtitleStyle(verticalPercent = 0), 1000, 100))
        assertEquals(900, SubtitleLayout.overlayTopPx(SubtitleStyle(verticalPercent = 100), 1000, 100))
        // 자막 상자가 화면보다 크면 맨 위에 붙인다.
        assertEquals(0, SubtitleLayout.overlayTopPx(SubtitleStyle(), 100, 300))
    }
}
