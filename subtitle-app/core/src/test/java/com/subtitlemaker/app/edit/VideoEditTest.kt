package com.subtitlemaker.app.edit

import org.junit.Assert.assertArrayEquals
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

    @Test fun withShortSideAtMost_capsAndFillsIn() {
        assertEquals(720, VideoEdit().withShortSideAtMost(720).shortSide)
        assertEquals(720, VideoEdit(shortSide = 1080).withShortSideAtMost(720).shortSide)
        assertEquals(480, VideoEdit(shortSide = 480).withShortSideAtMost(720).shortSide)
    }

    @Test fun withStart_keepsEndWhenItIsStillAfterTheStart() =
        assertEquals(VideoEdit(startMs = 5_000, endMs = 20_000), VideoEdit(endMs = 20_000).withStart(5_000, 60_000))

    @Test fun withStart_pastTheEnd_runsToTheVideoEnd() =
        assertEquals(VideoEdit(startMs = 30_000), VideoEdit(startMs = 1_000, endMs = 20_000).withStart(30_000, 60_000))

    @Test fun withStart_staysInsideTheVideo() {
        assertEquals(VideoEdit(startMs = 59_500), VideoEdit().withStart(70_000, 60_000))
        assertEquals(VideoEdit(), VideoEdit(startMs = 3_000).withStart(-5, 60_000))
    }

    @Test fun withEnd_keepsStartWhenItIsStillBeforeTheEnd() =
        assertEquals(VideoEdit(startMs = 5_000, endMs = 20_000), VideoEdit(startMs = 5_000).withEnd(20_000, 60_000))

    @Test fun withEnd_beforeTheStart_startsFromTheBeginning() =
        assertEquals(VideoEdit(endMs = 3_000), VideoEdit(startMs = 5_000, endMs = 20_000).withEnd(3_000, 60_000))

    @Test fun withEnd_atOrPastTheVideoEnd_meansToTheEnd() {
        assertNull(VideoEdit(endMs = 20_000).withEnd(60_000, 60_000).endMs)
        assertNull(VideoEdit(endMs = 20_000).withEnd(99_000, 60_000).endMs)
    }

    @Test fun withEnd_tooCloseToTheBeginning_getsMinimumLength() =
        assertEquals(VideoEdit(endMs = VideoEdit.MIN_LENGTH_MS), VideoEdit().withEnd(100, 60_000))

    private val identity = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

    @Test fun colorMatrix_nothingChanged_isIdentity() {
        assertArrayEquals(identity, VideoEdit().colorMatrix(), 1e-4f)
        // 색과 상관없는 설정은 색을 바꾸지 않는다.
        assertArrayEquals(identity, VideoEdit(rotation = 90, flip = true, speed = 2f, crop = CropRatio.SQUARE).colorMatrix(), 1e-4f)
    }

    @Test fun colorMatrix_brightness_addsTheSameToEveryChannel() {
        val m = VideoEdit(brightness = 100).colorMatrix()
        // 100은 밝기 범위의 끝(0.5) → 0~255 단위로 127.5.
        for (row in 0..2) {
            assertEquals(127.5f, m[row * 5 + 4], 0.01f)
            assertEquals(1f, m[row * 5 + row], 1e-4f)
        }
        assertEquals(-63.75f, VideoEdit(brightness = -50).colorMatrix()[4], 0.01f)
    }

    @Test fun colorMatrix_contrast_scalesAroundMiddleGray() {
        val m = VideoEdit(contrast = 50).colorMatrix()
        // 50 → 세기 0.4 → (1 + 0.4) / (1.0001 - 0.4)
        assertEquals(1.4f / 0.6001f, m[0], 1e-3f)
        // 중간 회색은 그대로 남는다.
        for (row in 0..2) assertEquals(127.5f, m[row * 5 + row] * 127.5f + m[row * 5 + 4], 0.05f)
        // 대비를 낮추면 1보다 작게 곱한다.
        assertTrue(VideoEdit(contrast = -50).colorMatrix()[0] < 1f)
    }

    @Test fun colorMatrix_grayscale_usesLuminanceWeights_andIgnoresSaturation() {
        val m = VideoEdit(grayscale = true, saturation = 80).colorMatrix()
        for (row in 0..2) {
            assertEquals(0.2126f, m[row * 5], 1e-3f)
            assertEquals(0.7152f, m[row * 5 + 1], 1e-3f)
            assertEquals(0.0722f, m[row * 5 + 2], 1e-3f)
            assertEquals(0f, m[row * 5 + 4], 1e-4f)
        }
    }

    @Test fun colorMatrix_noSaturation_looksLikeGrayscale() =
        assertArrayEquals(VideoEdit(grayscale = true).colorMatrix(), VideoEdit(saturation = -100).colorMatrix(), 1e-4f)

    @Test fun colorMatrix_moreSaturation_keepsGrayAsItIs() {
        val m = VideoEdit(saturation = 100).colorMatrix()
        // 세 채널이 같은 색(회색)은 그대로: 각 줄의 합이 1.
        for (row in 0..2) assertEquals(1f, m[row * 5] + m[row * 5 + 1] + m[row * 5 + 2], 1e-3f)
        assertTrue(m[0] > 1f)
        assertTrue(m[1] < 0f)
    }

    @Test fun colorMatrix_brightnessThenContrast_likeTheExport() {
        // 편집한 동영상은 밝기를 먼저, 대비를 그다음에 적용한다: f * (c + b) + 0.5 * (1 - f)
        val m = VideoEdit(brightness = 20, contrast = 50).colorMatrix()
        val f = 1.4f / 0.6001f
        assertEquals((f * 0.1f + 0.5f * (1 - f)) * 255f, m[4], 0.05f)
    }

    @Test fun colorMatrix_neverTouchesAlpha() =
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 1f, 0f), VideoEdit(brightness = 30, contrast = -40, saturation = 60).colorMatrix().copyOfRange(15, 20), 1e-6f)
}
