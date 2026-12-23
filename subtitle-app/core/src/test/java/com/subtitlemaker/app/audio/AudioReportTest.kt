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

    // 파일 뒤쪽이 0으로 비었거나(덜 받은 다운로드) 머리말보다 작으면(뒤가 잘림) 다시 만들어도 소용없다.
    @Test fun incompleteFile_fromZeroTailOrTruncationNotes_withHowMuchIsThere() {
        val zero = AudioReport("AVI 직접 분리", 291_700, 6_167_900, listOf("파일의 4% 지점 뒤로는 AVI 패킷이 없어요(그 뒤는 0으로만 채워져 있어요: 다운로드·복사가 덜 끝난 파일일 수 있어요)"))
        assertTrue(zero.incompleteFile)
        assertEquals(4, zero.presentPercent)
        val cut = AudioReport("AVI 직접 분리", 100_000, 6_167_900, listOf("파일이 머리말에 적힌 크기(1.4 GB)보다 작아요(60.0 MB): 뒤가 잘린 파일일 수 있어요"))
        assertTrue(cut.incompleteFile)
        assertNull(cut.presentPercent)
    }

    // 뒤에 0이 아닌 쓰레기만 있거나 아무 메모도 없으면, 파일이 덜 받아졌다고 단정하지 않는다.
    @Test fun notIncomplete_withoutThoseNotes() {
        assertFalse(AudioReport("m", 12_500, 7_200_000, listOf("파일의 3% 지점 뒤로는 TS 패킷이 없어요")).incompleteFile)
        assertFalse(AudioReport("m", 12_500, 7_200_000, emptyList()).incompleteFile)
    }

    // 소리가 거의 다 나왔으면 끝의 빈 곳은 문제 삼지 않는다.
    @Test fun notIncomplete_whenTheSoundIsNotShort() =
        assertFalse(AudioReport("m", 7_000_000, 7_200_000, listOf("파일의 97% 지점 뒤로는 AVI 패킷이 없어요(그 뒤는 0으로만 채워져 있어요: …)")).incompleteFile)
}
