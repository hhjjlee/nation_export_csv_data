package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PaletteTest {
    @Test public void systemModeFollowsTheDevice() {
        assertTrue(Palette.isDark(Palette.SYSTEM, true));
        assertFalse(Palette.isDark(Palette.SYSTEM, false));
    }

    @Test public void chosenModeIgnoresTheDevice() {
        assertTrue(Palette.isDark(Palette.DARK, false));
        assertFalse(Palette.isDark(Palette.LIGHT, true));
    }

    @Test public void unknownStoredModeFollowsTheDevice() {
        assertTrue(Palette.isDark("purple", true));
        assertFalse(Palette.isDark(null, false));
        assertEquals(Palette.SYSTEM, Palette.normalize("purple"));
        assertEquals(Palette.DARK, Palette.normalize(Palette.DARK));
    }

    @Test public void colorsMatchTheMode() {
        assertSame(Palette.NIGHT, Palette.colors(true));
        assertSame(Palette.DAY, Palette.colors(false));
        assertEquals(0xfff5f4ef, Palette.DAY.page);
        assertTrue(luminance(Palette.NIGHT.page) < 0.02);
    }

    @Test public void lightColorsKeepTheirLook() {
        assertEquals(0xff334ddb, Palette.DAY.accent);
        assertEquals(0xff182334, Palette.DAY.ink);
        assertEquals(0xffffffff, Palette.DAY.card);
    }

    @Test public void textIsReadableInBothModes() {
        for (Palette.Colors c : new Palette.Colors[]{Palette.DAY, Palette.NIGHT}) {
            readable(c.ink, c.page, 7);
            readable(c.ink, c.card, 7);
            readable(c.muted, c.page, 4.5);
            readable(c.muted, c.card, 4.5);
            readable(c.accent, c.page, 4.5);
            readable(c.accent, c.card, 4.5);
            readable(c.accent, c.pale, 4.5);
            readable(c.accent, c.soft, 4.5);
            readable(c.onAccent, c.accent, 4.5);
            readable(c.ink, c.soft, 7);
            readable(c.ink, c.before, 7);
            readable(c.red, c.card, 4.5);
            readable(c.green, c.card, 4.5);
            readable(c.muted, c.disabled, 3);
        }
    }

    private static void readable(int text, int back, double minimum) {
        double ratio = Palette.contrast(text, back);
        assertTrue(String.format("%08x on %08x = %.2f", text, back, ratio), ratio >= minimum);
    }

    private static double luminance(int color) {
        return (Palette.contrast(color, 0xff000000) - 1) * 0.05;
    }
}
