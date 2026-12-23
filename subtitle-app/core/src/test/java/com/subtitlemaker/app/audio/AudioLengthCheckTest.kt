package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLengthCheckTest {
    // 오디오가 영상의 90% 이상이면(예: 조금 짧게 끝나는 흔한 파일) 경고하지 않는다.
    @Test fun nearlyFullLength_noWarning() = assertNull(AudioLengthCheck.warningFor(audioMs = 95_000, videoMs = 100_000))

    // 3초 안쪽으로 모자라면 비율과 무관하게 경고하지 않는다(아주 짧은 영상에서도 흔한 오차).
    @Test fun within3Seconds_noWarning() = assertNull(AudioLengthCheck.warningFor(audioMs = 7_000, videoMs = 9_000))

    // 영상 길이를 모르면(아직 플레이어가 준비되지 않음) 판단하지 않는다.
    @Test fun unknownVideoLength_noWarning() = assertNull(AudioLengthCheck.warningFor(audioMs = 6_000, videoMs = 0))

    // 실제로 겪은 상황: 10분 2초 영상에서 소리가 6초만 꺼내졌다.
    @Test fun audioMuchShorterThanVideo_warns() {
        val w = AudioLengthCheck.warningFor(audioMs = 6_000, videoMs = 602_000)!!
        assertTrue(w, "6초" in w)
        assertTrue(w, "602초" in w)
        assertTrue(w, "처음부터 다시 만들기" in w)
    }

    @Test fun exactlyAtNinetyPercentBoundary_noWarning() = assertEquals(null, AudioLengthCheck.warningFor(90_000, 100_000))
}
