package com.subtitlemaker.app.settings

/** 화면을 밝게 그릴지 어둡게 그릴지. */
enum class ThemeMode {
    /** 폰의 설정(다크 모드)을 따른다. */
    SYSTEM,
    LIGHT,
    DARK,
    ;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    /** 지금 보이는 것의 반대로 바꾼 모드(빠른 전환 단추). */
    fun toggled(systemDark: Boolean): ThemeMode = if (isDark(systemDark)) LIGHT else DARK
}
