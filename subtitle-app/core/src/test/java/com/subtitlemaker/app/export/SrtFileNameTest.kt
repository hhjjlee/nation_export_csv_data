package com.subtitlemaker.app.export

import com.subtitlemaker.app.model.SubtitleMode
import org.junit.Assert.assertEquals
import org.junit.Test

class SrtFileNameTest {
    @Test fun names() {
        assertEquals("movie.ko.srt", SrtFileName.of("movie.mp4", SubtitleMode.KOREAN))
        assertEquals("a_b.dual.srt", SrtFileName.of("a:b.mkv", SubtitleMode.DUAL))
        assertEquals("clip.orig.srt", SrtFileName.of("clip", SubtitleMode.SOURCE))
    }

    @Test fun allForbiddenCharsReplaced() =
        assertEquals("a_b_c_d_e_f_g_h_i_j.ko.srt", SrtFileName.of("a\\b/c:d*e?f\"g<h>i|j.mp4", SubtitleMode.KOREAN))

    @Test fun blankName_fallsBack() = assertEquals("subtitle.ko.srt", SrtFileName.of(".mp4", SubtitleMode.KOREAN))

    @Test fun burnInName_startsWithSub() = assertEquals("SUB_movie.mp4", SrtFileName.video("movie.mp4"))

    @Test fun burnInName_legacyFormStillKnown() = assertEquals("movie.sub.mp4", SrtFileName.legacyVideo("movie.mp4"))
}
