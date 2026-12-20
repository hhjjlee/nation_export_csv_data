package com.subtitlemaker.app.rules

import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.SubtitleMode
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameRuleTest {
    private val day = LocalDate.of(2026, 12, 17)

    @Test fun defaultRule_keepsOldNames() {
        val r = FileNameRule()
        assertEquals("SUB_movie.mp4", SrtFileName.video("movie.mp4", r, day))
        assertEquals("CAP_movie_0-00-54.320.png", SrtFileName.capture("movie.mp4", 54_320, r, day))
        assertEquals("GIF_movie_0-00-54.320.gif", SrtFileName.gif("movie.mp4", 54_320, r, day))
        assertEquals("EDIT_movie.mp4", SrtFileName.edited("movie.mp4", r, day))
        assertEquals("movie.ko.srt", SrtFileName.of("movie.mp4", SubtitleMode.KOREAN, r, day))
    }

    @Test fun customPrefixes() {
        val r = FileNameRule(srt = "자막_", sub = "한글_", capture = "", gif = "움짤-", edit = "E_")
        assertEquals("자막_movie.ko.srt", SrtFileName.of("movie.mp4", SubtitleMode.KOREAN, r, day))
        assertEquals("한글_movie.mp4", SrtFileName.video("movie.mp4", r, day))
        assertEquals("movie_0-00-01.000.png", SrtFileName.capture("movie.mp4", 1000, r, day))
        assertEquals("움짤-movie_0-00-01.000.gif", SrtFileName.gif("movie.mp4", 1000, r, day))
        assertEquals("E_movie.mp4", SrtFileName.edited("movie.mp4", r, day))
    }

    @Test fun dateGoesRightAfterTheName() {
        val r = FileNameRule(addDate = true)
        assertEquals("SUB_movie_20261217.mp4", SrtFileName.video("movie.mp4", r, day))
        assertEquals("CAP_movie_20261217_0-00-54.320.png", SrtFileName.capture("movie.mp4", 54_320, r, day))
        assertEquals("GIF_movie_20261217_0-00-54.320.gif", SrtFileName.gif("movie.mp4", 54_320, r, day))
        assertEquals("EDIT_movie_20261217.mp4", SrtFileName.edited("movie.mp4", r, day))
        assertEquals("movie_20261217.dual.srt", SrtFileName.of("movie.mp4", SubtitleMode.DUAL, r, day))
    }

    @Test fun forbiddenCharsInPrefixAreReplaced() = assertEquals("a_b_", FileNameRule(sub = "a/b:").clean().sub)

    @Test fun prefixIsTrimmedAndLimited() {
        val r = FileNameRule(sub = "  " + "x".repeat(50) + "  ").clean()
        assertEquals(FileNameRule.MAX_PREFIX, r.sub.length)
        assertTrue(r.sub.all { it == 'x' })
    }

    @Test fun example_showsWhatANameLooksLike() =
        assertEquals("SUB_동영상_20261217.mp4", FileNameRule(addDate = true).example(day))

    @Test fun cutNames() {
        assertEquals("CUT_movie.mp4", SrtFileName.cut("movie.mp4", null, FileNameRule(), day))
        assertEquals("CUT_movie_02.mp4", SrtFileName.cut("movie.mp4", 2, FileNameRule(), day))
        assertEquals("C-movie_20261217_10.mp4", SrtFileName.cut("movie.avi", 10, FileNameRule(cut = "C-", addDate = true), day))
    }
}
