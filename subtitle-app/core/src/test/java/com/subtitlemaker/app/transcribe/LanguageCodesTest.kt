package com.subtitlemaker.app.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageCodesTest {
    @Test fun normalize() {
        assertEquals("en", LanguageCodes.normalize("english"))
        assertEquals("ko", LanguageCodes.normalize("KO"))
        assertEquals("ja", LanguageCodes.normalize("Japanese"))
        assertEquals("zh", LanguageCodes.normalize("zh-CN"))
        assertNull(LanguageCodes.normalize("klingon"))
        assertNull(LanguageCodes.normalize(null))
    }
}
