package com.subtitlemaker.app.convert

import com.subtitlemaker.app.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleFilesTest {
    private val segs = listOf(Segment(0, 1_000, 2_500, "안녕하세요"), Segment(1, 3_000, 4_000, "두 줄\n자막"))

    @Test fun srt_roundTrip_andTolerant() {
        val text = SubtitleFiles.write(segs, SubtitleFormat.SRT)
        assertEquals("1\n00:00:01,000 --> 00:00:02,500\n안녕하세요\n\n2\n00:00:03,000 --> 00:00:04,000\n두 줄\n자막\n\n", text)
        assertEquals(segs, SubtitleFiles.parse(text))
        // BOM, CRLF, 점 밀리초, 번호 없는 블록도 읽는다.
        val messy = "\uFEFF1\r\n00:00:01.000 --> 00:00:02.500\r\n안녕하세요\r\n\r\n00:00:03,000 --> 00:00:04,000 X1:0\r\n두 줄\r\n자막\r\n"
        assertEquals(segs, SubtitleFiles.parse(messy))
    }

    @Test fun vtt_roundTrip() {
        val text = SubtitleFiles.write(segs, SubtitleFormat.VTT)
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:02.500\n안녕하세요\n\n00:00:03.000 --> 00:00:04.000\n두 줄\n자막\n\n", text)
        assertEquals(segs, SubtitleFiles.parse(text))
        val short = "WEBVTT\n\nNOTE 메모\n\ncue1\n00:01.000 --> 00:02.500 align:start\n<b>안녕하세요</b>\n"
        assertEquals(listOf(Segment(0, 1_000, 2_500, "안녕하세요")), SubtitleFiles.parse(short))
    }

    @Test fun ass_roundTrip() {
        val text = SubtitleFiles.write(segs, SubtitleFormat.ASS)
        assert(text.startsWith("[Script Info]")) { text }
        assert("Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,안녕하세요" in text) { text }
        assert("Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,두 줄\\N자막" in text) { text }
        assertEquals(segs, SubtitleFiles.parse(text))
        // 꾸밈 태그와 쉼표가 든 글.
        val other = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:05.10,0:00:06.00,Default,,0,0,0,,{\\i1}음, 그래{\\i0}\\n좋아\n"
        assertEquals(listOf(Segment(0, 5_100, 6_000, "음, 그래\n좋아")), SubtitleFiles.parse(other))
    }

    @Test fun smi_roundTrip_andClosingBySync() {
        val text = SubtitleFiles.write(segs, SubtitleFormat.SMI)
        assert("<SYNC Start=1000><P Class=KRCC>안녕하세요" in text) { text }
        assert("<SYNC Start=2500><P Class=KRCC>&nbsp;" in text) { text }
        assert("두 줄<br>자막" in text) { text }
        assertEquals(segs, SubtitleFiles.parse(text))
        // 끝을 알리지 않으면 다음 SYNC에서 끝난다. 마지막 줄은 3초.
        val smi = "<SAMI><BODY>\n<SYNC Start=1000><P Class=KRCC>하나\n<SYNC Start=2000><P Class=KRCC>둘&amp;셋\n</BODY></SAMI>"
        assertEquals(listOf(Segment(0, 1_000, 2_000, "하나"), Segment(1, 2_000, 5_000, "둘&셋")), SubtitleFiles.parse(smi))
    }

    @Test fun detectsFormatAndExtensions() {
        assertEquals(SubtitleFormat.VTT, SubtitleFiles.detect("WEBVTT\n"))
        assertEquals(SubtitleFormat.SMI, SubtitleFiles.detect("<SAMI>"))
        assertEquals(SubtitleFormat.ASS, SubtitleFiles.detect("[Script Info]\n"))
        assertEquals(SubtitleFormat.SRT, SubtitleFiles.detect("1\n00:00:01,000 --> 00:00:02,000\n"))
        assertEquals("movie.ko.vtt", SubtitleFiles.renamed("movie.ko.srt", SubtitleFormat.VTT))
        assertEquals("movie.smi", SubtitleFiles.renamed("movie", SubtitleFormat.SMI))
        assertEquals(emptyList<Segment>(), SubtitleFiles.parse("아무것도 아님"))
    }
}
