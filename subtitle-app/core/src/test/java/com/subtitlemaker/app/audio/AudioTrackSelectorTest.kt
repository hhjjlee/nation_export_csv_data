package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioTrackSelectorTest {
    @Test fun select_firstAudioTrack() =
        assertEquals(1, AudioTrackSelector.select(listOf("video/avc", "audio/mp4a-latm", "audio/opus")))

    // 첫 오디오 트랙이 비어 있거나 못 읽는 파일이 있어 모든 오디오 트랙을 차례로 시도한다.
    @Test fun candidates_allAudioTracksInOrder() =
        assertEquals(listOf(1, 3), AudioTrackSelector.candidates(listOf("video/avc", "audio/mp4a-latm", null, "audio/ac3")))

    @Test fun select_noAudio_null() = assertNull(AudioTrackSelector.select(listOf("video/avc", null)))
}
