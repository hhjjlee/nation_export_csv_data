package com.subtitlemaker.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolTextTest {
    @Test fun clock_showsTenthsOfASecond() {
        assertEquals("0:54.3", ToolText.clock(54_320))
        assertEquals("12:05.0", ToolText.clock(725_000))
        assertEquals("1:02:54.0", ToolText.clock(3_774_000))
    }

    @Test fun clock_roundsDown_soItNeverShowsALaterTime() = assertEquals("0:59.9", ToolText.clock(59_999))

    @Test fun clock_negative_isZero() = assertEquals("0:00.0", ToolText.clock(-5))

    @Test fun length_underAMinute_inSeconds() {
        assertEquals("3초", ToolText.length(3_000))
        assertEquals("2.4초", ToolText.length(2_400))
        assertEquals("0.3초", ToolText.length(300))
        assertEquals("2.5초", ToolText.length(2_450))
    }

    @Test fun length_aMinuteOrMore_inMinutesAndSeconds() {
        assertEquals("1분", ToolText.length(60_000))
        assertEquals("1분 15초", ToolText.length(75_400))
        assertEquals("1시간 2분 5초", ToolText.length(3_725_000))
        assertEquals("2시간", ToolText.length(7_200_000))
    }

    @Test fun length_justUnderAMinute_doesNotShowSixtySeconds() = assertEquals("1분", ToolText.length(59_980))

    @Test fun length_negative_isZero() = assertEquals("0초", ToolText.length(-100))

    @Test fun bytes_pickAReadableUnit() {
        assertEquals("900B", ToolText.bytes(900))
        assertEquals("340KB", ToolText.bytes(348_160))
        assertEquals("2.1MB", ToolText.bytes(2_202_010))
        assertEquals("15MB", ToolText.bytes(15_728_640))
        assertEquals("1.5GB", ToolText.bytes(1_610_612_736))
    }

    @Test fun captureSaved_saysSizeAndWhetherSubtitlesAreIn() {
        assertEquals("캡처를 저장했어요 · 3840×2160", ToolText.captureSaved(3840, 2160, asked = false, drawn = false))
        assertEquals("캡처를 저장했어요 · 1920×1080 · 자막 포함", ToolText.captureSaved(1920, 1080, asked = true, drawn = true))
    }

    @Test fun captureSaved_noLineAtThatMoment_saysSo() =
        assertEquals("캡처를 저장했어요 · 1920×1080 · 이 장면에는 자막이 없어요", ToolText.captureSaved(1920, 1080, asked = true, drawn = false))

    @Test fun gifSaved_saysSizeFramesAndBytes() =
        assertEquals("GIF를 저장했어요 · 480×270 · 30장 · 2.1MB", ToolText.gifSaved(480, 270, 30, 2_202_010))

    @Test fun gifPlan_summarisesWhatWillBeMade() =
        assertEquals("3초 · 30장 · 480×270", ToolText.gifPlan(54_000, 57_000, 10, 480, 270))

    @Test fun editResult_saysSizeAndLength() {
        assertEquals("1280×720 · 1분 15초", ToolText.editResult(1280 to 720, 75_000))
        // 영상 크기를 아직 모를 때
        assertEquals("1분 15초", ToolText.editResult(null, 75_000))
    }
}
