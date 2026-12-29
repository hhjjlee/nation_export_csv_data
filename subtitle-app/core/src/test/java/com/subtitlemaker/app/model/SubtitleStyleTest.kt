package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleStyleTest {
    @Test fun encode_decode_roundTrip() {
        val s = SubtitleStyle(
            sizePercent = 140, verticalPercent = 6, font = SubtitleFont.CUSTOM, customFontName = "내 글꼴;이름=1.ttf",
            background = SubtitleBackground.SOLID, outline = false,
        )
        val back = SubtitleStyle.decode(s.encode())
        assertEquals(s.copy(customFontName = "내 글꼴_이름_1.ttf"), back)
    }

    @Test fun decode_oldOrBrokenText_givesDefaults() {
        assertEquals(SubtitleStyle(), SubtitleStyle.decode(null))
        assertEquals(SubtitleStyle(), SubtitleStyle.decode(""))
        assertEquals(SubtitleStyle(), SubtitleStyle.decode("size=abc;font=NOPE;bg=?"))
        assertEquals(SubtitleStyle(sizePercent = 200), SubtitleStyle.decode("size=999"))
        assertEquals(SubtitleStyle(sizePercent = 60, verticalPercent = 0), SubtitleStyle.decode("size=1;v=-5"))
    }
}
