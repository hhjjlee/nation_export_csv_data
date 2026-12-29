package com.subtitlemaker.app.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertDetailTest {
    private fun snap(lines: List<String>, durationUs: Long = 600_000_000L): FfmpegSnap? {
        val s = FfmpegStatus(durationUs)
        lines.forEach(s::onLine)
        return s.snapshot()
    }

    @Test
    fun snapshotReadsProgressLines() {
        val s = snap(listOf("frame=300", "fps=12.5", "total_size=1048576", "out_time_us=10000000", "speed=0.5x", "progress=continue"))!!
        assertEquals(300L, s.frame)
        assertEquals(12.5, s.fps, 0.001)
        assertEquals(0.5, s.speed, 0.001)
        assertEquals(10_000_000L, s.outUs)
        assertEquals(1_048_576L, s.sizeBytes)
    }

    @Test
    fun snapshotIsNullBeforeAnything() {
        assertNull(snap(emptyList()))
    }

    @Test
    fun remainingComesFromSpeed() {
        // 10분짜리의 100초 지점, 0.5배속 → 남은 500초 / 0.5 = 1000초
        val d = ConvertDetail(ConvertStage.CONVERT, durationUs = 600_000_000L, snap = FfmpegSnap(3000, 15.0, 0.5, 100_000_000L, 0), elapsedMs = 200_000)
        assertEquals(1_000_000L, d.remainingMs)
        assertEquals(1_200_000L, d.totalMs)
    }

    @Test
    fun remainingUnknownWithoutSpeed() {
        val d = ConvertDetail(ConvertStage.CONVERT, durationUs = 600_000_000L, snap = FfmpegSnap(0, 0.0, 0.0, 0, 0), elapsedMs = 5_000)
        assertNull(d.remainingMs)
        assertNull(d.totalMs)
    }

    @Test
    fun linesShowPositionSpeedAndTimes() {
        val d = ConvertDetail(
            ConvertStage.CONVERT, encoder = "h264_mediacodec", attempt = 1, attempts = 3,
            durationUs = 600_000_000L, snap = FfmpegSnap(3000, 15.0, 0.5, 100_000_000L, 52_428_800L),
            elapsedMs = 200_000, fps = 30.0, from = "1280×720", to = "3840×2160",
        )
        val lines = d.lines()
        assertEquals("변환 중 · 하드웨어 H.264 (방식 1/3)", lines[0])
        assertEquals("구간 1:40 / 10:00 · 3,000 / 18,000장", lines[1])
        assertEquals("속도 1초에 15.0장 (0.50배속)", lines[2])
        assertEquals("지난 시간 3분 20초 · 남은 시간 약 16분 40초 · 전체 약 20분", lines[3])
        assertEquals("화면 1280×720 → 3840×2160 · 지금까지 50.0MB", lines[4])
    }

    @Test
    fun copyAndSaveStagesAreOneLine() {
        assertEquals(listOf("원본을 앱으로 가져오는 중", "지난 시간 3초"), ConvertDetail(ConvertStage.COPY, elapsedMs = 3_000).lines())
        assertEquals("결과를 저장하는 중", ConvertDetail(ConvertStage.SAVE, elapsedMs = 0).lines().first())
    }

    @Test
    fun shortLineKeepsOldShape() {
        val d = ConvertDetail(ConvertStage.CONVERT, durationUs = 600_000_000L, snap = FfmpegSnap(3000, 3.3, 0.1, 100_000_000L, 0), elapsedMs = 1)
        assertEquals("1초에 3.3장 · 약 1시간 23분 남음", d.short())
        assertNull(ConvertDetail(ConvertStage.COPY).short())
    }

    @Test
    fun encoderLabels() {
        assertEquals("다시 압축 없이 복사", FfmpegArgs.encoderLabel("copy"))
        assertEquals("하드웨어 HEVC", FfmpegArgs.encoderLabel("hevc_mediacodec"))
        assertTrue(FfmpegArgs.encoderLabel("mpeg4").startsWith("소프트웨어 MPEG-4"))
        assertEquals("libfoo", FfmpegArgs.encoderLabel("libfoo"))
    }

    @Test
    fun durations() {
        assertEquals("45초", ConvertText.duration(45_000))
        assertEquals("2분", ConvertText.duration(120_000))
        assertEquals("1시간 2분", ConvertText.duration(3_725_000))
        assertEquals("0:07", ConvertText.clock(7_000_000))
        assertEquals("1:02:05", ConvertText.clock(3_725_000_000))
    }
}
