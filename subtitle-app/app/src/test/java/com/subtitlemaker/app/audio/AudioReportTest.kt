package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioReportTest {
    @Test fun encodeDecode_roundTrip_keepsOneLinePerNote() {
        val r = AudioReport("TS 직접 분리", 12_500, 7_200_000, listOf("찾은 트랙: 없음", "줄\n바꿈\t탭"))
        val back = AudioReport.decode(r.encode())!!
        assertEquals("TS 직접 분리", back.method)
        assertEquals(12_500L, back.audioMs)
        assertEquals(7_200_000L, back.videoMs)
        assertEquals(listOf("찾은 트랙: 없음", "줄 바꿈 탭"), back.notes)
    }

    @Test fun unknownVideoLength_roundTrip() {
        val back = AudioReport.decode(AudioReport("기본", 1000, null, emptyList()).encode())!!
        assertNull(back.videoMs)
        assertFalse(back.short)
    }

    // 편집 화면 경고와 같은 기준: 영상 길이의 90% 미만이고 3초 넘게 모자라면 짧다.
    @Test fun short_usesSameRuleAsLengthWarning() {
        assertTrue(AudioReport("m", 12_500, 7_200_000, emptyList()).short)
        assertFalse(AudioReport("m", 7_000_000, 7_200_000, emptyList()).short)
        assertFalse(AudioReport("m", 8_000, 10_000, emptyList()).short)
    }

    @Test fun decode_garbage_isNull() {
        assertNull(AudioReport.decode(""))
        assertNull(AudioReport.decode("hello\nworld"))
    }
}
