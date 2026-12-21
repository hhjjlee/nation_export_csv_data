package com.ireum.renamer;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

/** Light and dark screen colors, and the user's choice between them. */
final class Palette {
    static final String SYSTEM = "system";
    static final String LIGHT = "light";
    static final String DARK = "dark";
    static final String[] MODES = {SYSTEM, LIGHT, DARK};
    static final String[] LABELS = {"시스템 설정 따르기", "밝게", "어둡게"};

    static final class Colors {
        final int page, card, ink, muted, accent, onAccent, pale, soft, before, line;
        final int red, green, track, disabled, disabledText, thumb, marked, badgeLine, ripple;
        final boolean dark;

        Colors(boolean dark, int page, int card, int ink, int muted, int accent, int onAccent, int pale,
               int soft, int before, int line, int red, int green, int track, int disabled,
               int disabledText, int thumb, int marked, int badgeLine, int ripple) {
            this.dark = dark;
            this.page = page;
            this.card = card;
            this.ink = ink;
            this.muted = muted;
            this.accent = accent;
            this.onAccent = onAccent;
            this.pale = pale;
            this.soft = soft;
            this.before = before;
            this.line = line;
            this.red = red;
            this.green = green;
            this.track = track;
            this.disabled = disabled;
            this.disabledText = disabledText;
            this.thumb = thumb;
            this.marked = marked;
            this.badgeLine = badgeLine;
            this.ripple = ripple;
        }
    }

    static final Colors DAY = new Colors(false,
            0xfff5f4ef, 0xffffffff, 0xff182334, 0xff535d70, 0xff334ddb, 0xffffffff, 0xffe6eaff,
            0xffeef1ff, 0xfff5f4ef, 0xffe1e3de, 0xffa43b31, 0xff247051, 0xffe6e6e3, 0xffe5e7ec,
            0xff989cab, 0xffe5e7ed, 0xffe2e8ff, 0xffbfc5d4, 0x22334ddb);
    static final Colors NIGHT = new Colors(true,
            0xff121418, 0xff1e222b, 0xffe7e9ef, 0xffa4abbb, 0xff8c9eff, 0xff0e1433, 0xff262d47,
            0xff232a42, 0xff191c22, 0xff2f343f, 0xffff8a80, 0xff6fd3a3, 0xff262a33, 0xff2a2e37,
            0xff6b7180, 0xff2a2e37, 0xff26305a, 0xff5a6172, 0x338c9eff);

    private static final String PREFS = "display";
    private static final String KEY = "theme";

    private Palette() { }

    static String normalize(String mode) {
        return LIGHT.equals(mode) || DARK.equals(mode) ? mode : SYSTEM;
    }

    static boolean isDark(String mode, boolean systemNight) {
        String chosen = normalize(mode);
        return DARK.equals(chosen) || (SYSTEM.equals(chosen) && systemNight);
    }

    static Colors colors(boolean dark) {
        return dark ? NIGHT : DAY;
    }

    static String mode(Context context) {
        return normalize(prefs(context).getString(KEY, SYSTEM));
    }

    static void setMode(Context context, String mode) {
        prefs(context).edit().putString(KEY, normalize(mode)).apply();
    }

    static Colors of(Context context) {
        int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return colors(isDark(mode(context), night == Configuration.UI_MODE_NIGHT_YES));
    }

    /** Call before super.onCreate so the window and dialogs use the chosen theme. */
    static Colors apply(Activity activity) {
        Colors colors = of(activity);
        activity.setTheme(colors.dark ? R.style.AppTheme_Night : R.style.AppTheme);
        return colors;
    }

    /** WCAG contrast ratio between two opaque colors. */
    static double contrast(int first, int second) {
        double a = luminance(first) + 0.05;
        double b = luminance(second) + 0.05;
        return Math.max(a, b) / Math.min(a, b);
    }

    private static double luminance(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8) + 0.0722 * channel(color);
    }

    private static double channel(int value) {
        double c = (value & 0xff) / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
