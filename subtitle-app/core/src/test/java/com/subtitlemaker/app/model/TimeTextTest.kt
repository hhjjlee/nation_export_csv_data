package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeTextTest {
    @Test fun parsesSrtStyle() = assertEquals(3_723_500L, TimeText.parse("01:02:03,500"))
    @Test fun parsesMinutesSeconds() = assertEquals(62_500L, TimeText.parse("1:02.5"))
    @Test fun parsesSecondsOnly() = assertEquals(7_250L, TimeText.parse("7.25"))
    @Test fun rejectsGarbage() {
        assertNull(TimeText.parse("abc"))
        assertNull(TimeText.parse("1:75"))
        assertNull(TimeText.parse(""))
        assertNull(TimeText.parse("-3"))
    }
}
