package com.subtitlemaker.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
    @Test fun system_followsThePhone() {
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
    }

    @Test fun lightAndDark_ignoreThePhone() {
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
    }

    @Test fun toggled_goesToTheOppositeOfWhatIsShown() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.SYSTEM.toggled(systemDark = true))
        assertEquals(ThemeMode.DARK, ThemeMode.SYSTEM.toggled(systemDark = false))
        assertEquals(ThemeMode.DARK, ThemeMode.LIGHT.toggled(systemDark = true))
        assertEquals(ThemeMode.LIGHT, ThemeMode.DARK.toggled(systemDark = false))
    }
}
