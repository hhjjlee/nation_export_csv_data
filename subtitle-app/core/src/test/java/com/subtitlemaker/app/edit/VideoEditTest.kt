package com.subtitlemaker.app.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditTest {
    private val plain = VideoEdit(subtitles = false)

    @Test fun nothingChanged_isNoOp() {
        assertTrue(plain.isNoOp())
        assertEquals(emptyList<EditStep>(), plain.steps())
    }

    @Test fun addingSubtitles_isAChange() {
        assertFalse(VideoEdit().isNoOp())
        assertEquals(listOf(EditStep.Subtitles), VideoEdit().steps())
    }

    @Test fun eachSetting_isAChange() {
        assertFalse(plain.copy(startMs = 1).isNoOp())
        assertFalse(plain.copy(endMs = 5_000).isNoOp())
        assertFalse(plain.copy(crop = CropRatio.SQUARE).isNoOp())
        assertFalse(plain.copy(rotation = 90).isNoOp())
        assertFalse(plain.copy(flip = true).isNoOp())
        assertFalse(plain.copy(speed = 2f).isNoOp())
        assertFalse(plain.copy(mute = true).isNoOp())
        assertFalse(plain.copy(shortSide = 720).isNoOp())
        assertFalse(plain.copy(brightness = 1).isNoOp())
        assertFalse(plain.copy(contrast = -1).isNoOp())
        assertFalse(plain.copy(saturation = 1).isNoOp())
        assertFalse(plain.copy(grayscale = true).isNoOp())
    }

    @Test fun steps_runInTheOrderTheViewerExpects() {
        // 돌리고 뒤집은 화면을 기준으로 비율을 자르고, 크기를 줄이고, 색을 바꾼 뒤, 맨 위에 자막을 얹는다.
        val edit = VideoEdit(
            crop = CropRatio.WIDE, rotation = 90, flip = true, shortSide = 720,
            brightness = 20, contrast = -50, saturation = 30, subtitles = true,
        )
        assertEquals(
            listOf(
                EditStep.Rotate(90),
                EditStep.FlipHorizontal,
                EditStep.Crop(16f / 9f),
                EditStep.ShortSide(720),
                EditStep.Brightness(0.1f),
                EditStep.Contrast(-0.4f),
                EditStep.Saturation(30f),
                EditStep.Subtitles,
            ),
            edit.steps(),
        )
    }

    @Test fun grayscale_replacesSaturation() {
        assertEquals(listOf(EditStep.Grayscale), plain.copy(saturation = 40, grayscale = true).steps())
    }

    @Test fun trimSpeedAndMute_areNotPictureSteps() {
        // 구간·속도·소리는 화면 처리 단계가 아니다(동영상을 읽을 때 정한다).
        assertEquals(emptyList<EditStep>(), plain.copy(startMs = 1_000, endMs = 2_000, speed = 2f, mute = true).steps())
    }

    @Test fun sourceTime_followsTrimAndSpeed() {
        // 10초부터 자르고 2배속이면, 결과의 3초는 원본의 16초.
        assertEquals(16_000L, VideoEdit(startMs = 10_000, speed = 2f).sourceTimeMs(3_000))
        assertEquals(3_000L, VideoEdit().sourceTimeMs(3_000))
        assertEquals(11_500L, VideoEdit(startMs = 10_000, speed = 0.5f).sourceTimeMs(3_000))
    }

    @Test fun outputDuration_isTrimmedLengthDividedBySpeed() {
        assertEquals(10_000L, VideoEdit(startMs = 10_000, endMs = 30_000, speed = 2f).outputDurationMs(60_000))
        assertEquals(50_000L, VideoEdit(startMs = 10_000).outputDurationMs(60_000))
        assertEquals(120_000L, VideoEdit(speed = 0.5f).outputDurationMs(60_000))
    }

    @Test fun normalized_keepsValuesInRange() {
        val n = VideoEdit(
            startMs = -5, endMs = 99_000, rotation = 450, speed = 9f,
            brightness = 500, contrast = -500, saturation = 101,
        ).normalized(60_000)
        assertEquals(0L, n.startMs)
        // 영상 끝을 넘는 끝 시각은 "끝까지"로 본다.
        assertNull(n.endMs)
        assertEquals(90, n.rotation)
        assertEquals(VideoEdit.MAX_SPEED, n.speed, 0f)
        assertEquals(100, n.brightness)
        assertEquals(-100, n.contrast)
        assertEquals(100, n.saturation)
    }

    @Test fun normalized_negativeRotation_becomesClockwise() {
        assertEquals(270, VideoEdit(rotation = -90).normalized(0).rotation)
        assertEquals(0, VideoEdit(rotation = 360).normalized(0).rotation)
    }

    @Test fun normalized_endNotAfterStart_keepsMinimumLength() {
        val n = VideoEdit(startMs = 5_000, endMs = 4_000).normalized(60_000)
        assertEquals(5_000L, n.startMs)
        assertEquals(5_000L + VideoEdit.MIN_LENGTH_MS, n.endMs)
    }

    @Test fun normalized_startAtTheEnd_movesBack() {
        val n = VideoEdit(startMs = 60_000).normalized(60_000)
        assertEquals(60_000L - VideoEdit.MIN_LENGTH_MS, n.startMs)
        assertNull(n.endMs)
    }

    @Test fun normalized_unknownDuration_keepsEnd() {
        assertEquals(99_000L, VideoEdit(endMs = 99_000).normalized(0).endMs)
    }

    @Test fun normalized_tooSlow_isRaisedToMinimumSpeed() {
        assertEquals(VideoEdit.MIN_SPEED, VideoEdit(speed = 0.01f).normalized(0).speed, 0f)
    }

    @Test fun resultSize_rotationSwapsSides() {
        assertEquals(1080 to 1920, VideoEdit(rotation = 90).resultSize(1920, 1080))
        assertEquals(1920 to 1080, VideoEdit(rotation = 180).resultSize(1920, 1080))
    }

    @Test fun resultSize_cropCutsTheLongerSide() {
        assertEquals(1080 to 1080, VideoEdit(crop = CropRatio.SQUARE).resultSize(1920, 1080))
        assertEquals(608 to 1080, VideoEdit(crop = CropRatio.TALL).resultSize(1920, 1080))
        assertEquals(1920 to 1080, VideoEdit(crop = CropRatio.WIDE).resultSize(1920, 1080))
        assertEquals(1080 to 608, VideoEdit(crop = CropRatio.WIDE).resultSize(1080, 1920))
    }

    @Test fun resultSize_shortSideShrinksButNeverEnlarges() {
        assertEquals(1280 to 720, VideoEdit(shortSide = 720).resultSize(1920, 1080))
        assertEquals(720 to 1280, VideoEdit(shortSide = 720).resultSize(1080, 1920))
        assertEquals(640 to 360, VideoEdit(shortSide = 720).resultSize(640, 360))
    }

    @Test fun resultSize_isEven() {
        // 인코더는 홀수 크기를 못 다루는 경우가 많다.
        assertEquals(854 to 480, VideoEdit(shortSide = 480).resultSize(1920, 1080))
        assertEquals(608 to 1080, VideoEdit(crop = CropRatio.TALL).resultSize(1920, 1080))
    }

    @Test fun resolutions_onlySmallerThanTheResult() {
        assertEquals(listOf(720, 480), VideoEdit().resolutions(1920, 1080))
        assertEquals(listOf(1080, 720, 480), VideoEdit().resolutions(3840, 2160))
        assertEquals(emptyList<Int>(), VideoEdit().resolutions(640, 360))
        // 9:16으로 자르면 짧은 변이 608이 되므로 480만 남는다.
        assertEquals(listOf(480), VideoEdit(crop = CropRatio.TALL).resolutions(1920, 1080))
    }

    @Test fun normalized_dropsResolutionThatWouldEnlarge() {
        assertNull(VideoEdit(shortSide = 1080).normalized(0, 1280, 720).shortSide)
        assertEquals(480, VideoEdit(shortSide = 480).normalized(0, 1280, 720).shortSide)
        // 영상 크기를 모르면 그대로 둔다.
        assertEquals(1080, VideoEdit(shortSide = 1080).normalized(0).shortSide)
    }

    @Test fun encode_decode_roundTrip() {
        val edit = VideoEdit(
            startMs = 1_500, endMs = 9_000, crop = CropRatio.CLASSIC, rotation = 270, flip = true, speed = 1.25f,
            mute = true, shortSide = 480, brightness = -10, contrast = 15, saturation = -30, grayscale = true, subtitles = false,
        )
        assertEquals(edit, VideoEdit.decode(edit.encode()))
        assertEquals(VideoEdit(), VideoEdit.decode(VideoEdit().encode()))
        assertEquals(plain, VideoEdit.decode(plain.encode()))
    }

    @Test fun encode_hasNoSpaces() {
        // 대기열 파일에서 한 낱말로 읽을 수 있어야 한다.
        assertFalse(VideoEdit(startMs = 1, endMs = 2, speed = 1.5f).encode().any { it.isWhitespace() })
    }

    @Test fun decode_brokenParts_fallBackToDefaults() {
        assertEquals(VideoEdit(startMs = 2_000), VideoEdit.decode("s=2000;r=abc;c=NOPE;zz=1;;v="))
        assertEquals(VideoEdit(), VideoEdit.decode(""))
    }

    @Test fun summary_listsWhatChanges() {
        val edit = VideoEdit(
            startMs = 10_000, endMs = 85_000, crop = CropRatio.WIDE, rotation = 90, flip = true, speed = 1.5f,
            mute = true, shortSide = 720, brightness = 10, contrast = -5, saturation = 20, subtitles = true,
        )
        assertEquals(
            "구간 0:10~1:25 · 오른쪽으로 90° 회전 · 좌우 뒤집기 · 화면 16:9 · 1.5배속 · 소리 없음 · 720p · 밝기 +10 · 대비 -5 · 채도 +20 · 자막 넣기",
            edit.summary(),
        )
    }

    @Test fun summary_otherWordings() {
        assertEquals("구간 1:00:05~끝", plain.copy(startMs = 3_605_000).summary())
        assertEquals("구간 처음~0:30", plain.copy(endMs = 30_000).summary())
        assertEquals("왼쪽으로 90° 회전 · 0.5배속 · 흑백", plain.copy(rotation = 270, speed = 0.5f, grayscale = true, saturation = 50).summary())
        assertEquals("180° 회전 · 2배속", plain.copy(rotation = 180, speed = 2f).summary())
        assertEquals("바꾼 것 없음", plain.summary())
    }

    @Test fun cropRatio_labelsAndValues() {
        assertNull(CropRatio.ORIGINAL.ratio)
        assertEquals(16f / 9f, CropRatio.WIDE.ratio!!, 1e-6f)
        assertEquals(listOf("원본", "16:9", "9:16", "1:1", "4:3", "3:4"), CropRatio.entries.map { it.label })
    }
}
