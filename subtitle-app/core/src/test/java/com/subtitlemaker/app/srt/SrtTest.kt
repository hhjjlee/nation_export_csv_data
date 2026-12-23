package com.subtitlemaker.app.srt

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtTest {
    @Test fun timestamp_formats() {
        assertEquals("00:00:00,000", Srt.timestamp(0))
        assertEquals("01:02:03,045", Srt.timestamp(3_723_045))
    }

    @Test fun format_korean_dual_source() {
        val s = listOf(Segment(0, 1000, 2500, "Hello", "안녕"), Segment(1, 3000, 4000, "Bye", null))
        assertEquals(
            "1\n00:00:01,000 --> 00:00:02,500\n안녕\n\n2\n00:00:03,000 --> 00:00:04,000\nBye\n\n",
            Srt.format(s, SubtitleMode.KOREAN),
        )
        assertTrue(Srt.format(s, SubtitleMode.DUAL).contains("Hello\n안녕\n"))
        assertTrue(Srt.format(s, SubtitleMode.SOURCE).contains("\nHello\n"))
    }
}
