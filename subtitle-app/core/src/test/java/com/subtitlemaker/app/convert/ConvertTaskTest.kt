package com.subtitlemaker.app.convert

import org.junit.Assert.assertEquals
import org.junit.Test

class ConvertTaskTest {
    @Test fun outputNames() {
        fun t(kind: ConvertKind, name: String, c: VideoContainer? = null, a: AudioFormat? = null, up: Int? = null) =
            ConvertTask(1, kind, "content://x", name, container = c, audio = a, upscale = up).outputName()
        assertEquals("여행.mp4", t(ConvertKind.VIDEO, "여행.wmv", c = VideoContainer.MP4))
        assertEquals("여행.mkv", t(ConvertKind.VIDEO, "여행.wmv", c = VideoContainer.MKV))
        // 같은 확장자로 바꾸면 덮어쓴 것처럼 보이지 않게 표시를 붙인다.
        assertEquals("여행_변환.mp4", t(ConvertKind.VIDEO, "여행.mp4", c = VideoContainer.MP4))
        assertEquals("여행.mp3", t(ConvertKind.AUDIO, "여행.wmv", a = AudioFormat.MP3))
        assertEquals("여행_1080p.mp4", t(ConvertKind.UPSCALE, "여행.mp4", up = 1080))
        assertEquals("a_b.m4a", t(ConvertKind.AUDIO, "a/b", a = AudioFormat.M4A))
    }

    @Test fun roundTrip() {
        val t = ConvertTask(5, ConvertKind.UPSCALE, "content://x", "a.mp4", container = VideoContainer.MP4, upscale = 2160, fast = false, jobId = 9)
        assertEquals(t, ConvertTask.decode(t.encode()))
    }
}
