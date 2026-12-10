package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 편집 화면의 "소리가 일부만 나왔어요" 경고와 추출 정보 카드. */
class AudioNoticeTest {
    private val notes = listOf("찾은 트랙: 없음", "MPEG-TS 소리 PID 0x101(AAC)", "파일의 3% 지점 뒤로는 TS 패킷이 없어요")

    // 플레이어가 길이를 못 읽어 00:00으로 보여도(목차 없는 TS), 소리 추출 때 잰 길이로 경고한다.
    @Test fun playerDoesNotKnowLength_usesReportLength() {
        val n = AudioNotice.of(audioMs = 12_500, playerMs = 0, report = AudioReport("TS 직접 분리", 12_500, 7_200_000, notes))
        assertNotNull(n!!.warning)
        assertTrue(n.warning!!, n.warning!!.contains("13초") && n.warning!!.contains("7200초"))
        assertEquals(notes, n.details)
    }

    @Test fun noReport_andPlayerDoesNotKnowLength_saysNothing() =
        assertNull(AudioNotice.of(audioMs = 12_500, playerMs = 0, report = null))

    @Test fun playerLength_winsOverReport() =
        assertNull(AudioNotice.of(audioMs = 7_100_000, playerMs = 7_200_000, report = AudioReport("m", 7_100_000, 1_000, notes))!!.warning)

    // 끝까지 꺼냈어도 건너뛴 구간·무음으로 채운 구간·바뀐 스트림이 있으면 알려 준다(그 부분엔 자막이 없을 수 있다).
    @Test fun complete_butSalvaged_showsOnlyNoteworthyDetails() {
        val r = AudioReport("TS 직접 분리", 600_000, 600_000, listOf("찾은 트랙: 없음", "깨진 구간 1곳(17.0 MB)을 건너뛰었어요", "재생 시각이 빈 구간 1곳(모두 0:10:00)은 무음으로 채워요"))
        val n = AudioNotice.of(audioMs = 600_000, playerMs = 0, report = r)!!
        assertNull(n.warning)
        assertEquals(r.notes.drop(1), n.details)
    }

    @Test fun complete_withoutAnythingNoteworthy_saysNothing() =
        assertNull(AudioNotice.of(audioMs = 600_000, playerMs = 600_000, report = AudioReport("기본 디코더(audio/mp4a-latm)", 600_000, 600_000, listOf("찾은 트랙: video/avc, audio/mp4a-latm"))))
}
