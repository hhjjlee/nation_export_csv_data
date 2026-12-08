package com.subtitlemaker.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioTrackSelectorTest {
    @Test fun select_firstAudioTrack() =
        assertEquals(1, AudioTrackSelector.select(listOf("video/avc", "audio/mp4a-latm", "audio/opus")))

    @Test fun select_noAudio_null() = assertNull(AudioTrackSelector.select(listOf("video/avc", null)))
}
