package com.subtitlemaker.app.cut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CutLookTest {
    private val src = listOf(CutSource("a", "a.mp4", 10_000, 1280, 720))
    private val clips = listOf(CutClip(0, 0, 10_000))

    @Test
    fun defaultChangesNothing() {
        assertTrue(CutLook().isDefault)
        assertFalse(CutLook().hasColor)
        assertEquals("", CutLook().summary())
    }

    @Test
    fun valuesAreClamped() {
        val l = CutLook(brightness = 500, contrast = -500, saturation = 101, sharpness = -5).clamped()
        assertEquals(CutLook(100, -100, 100, 0), l)
    }

    @Test
    fun mapsToEffectValues() {
        val l = CutLook(brightness = 100, contrast = -50, saturation = 40, sharpness = 50)
        assertEquals(0.5f, l.brightnessValue, 0.0001f)
        assertEquals(-0.4f, l.contrastValue, 0.0001f)
        assertEquals(40f, l.saturationValue, 0.0001f)
        assertEquals(0.75f, l.sharpenAmount, 0.0001f)
    }

    @Test
    fun summaryListsWhatChanged() {
        assertEquals("밝기 +20 · 선명도 30 · 2160p로 키움", CutLook(brightness = 20, sharpness = 30, upscale = 2160).summary())
        assertEquals("대비 -10 · 채도 +5", CutLook(contrast = -10, saturation = 5).summary())
    }

    @Test
    fun upscaleEnlargesOutput() {
        assertEquals(3840 to 2160, CutOutput.size(src, clips, look = CutLook(upscale = 2160)))
        assertEquals(1920 to 1080, CutOutput.size(src, clips, look = CutLook(upscale = 1080)))
    }

    @Test
    fun upscaleNeverShrinks() {
        val big = listOf(CutSource("a", "a.mp4", 10_000, 2560, 1440))
        assertEquals(2560 to 1440, CutOutput.size(big, clips, look = CutLook(upscale = 1080)))
    }

    @Test
    fun safeRetryIgnoresUpscale() {
        assertEquals(1280 to 720, CutOutput.size(src, clips, safe = true, look = CutLook(upscale = 2160)))
    }

    @Test
    fun jobAndProjectKeepLook() {
        val look = CutLook(brightness = 10, upscale = 1440)
        val job = CutJob(src, clips, CutSave.JOIN, "a.mp4", look = look)
        assertEquals(look, CutJob.decode(job.encode()).look)
        assertEquals(CutLook(), CutJob.decode("""{"sources":[],"clips":[],"save":"JOIN","name":"a"}""").look)
    }
}
