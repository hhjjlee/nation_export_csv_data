package com.subtitlemaker.app.model

/** 자막 글꼴. [CUSTOM]은 사용자가 불러온 글꼴 파일. */
enum class SubtitleFont { DEFAULT, BOLD_SANS, SERIF, HANDWRITING, MONO, CUSTOM }

/** 자막 글자 뒤 배경. */
enum class SubtitleBackground { NONE, TRANSLUCENT, SOLID }

/**
 * 자막 모양. 편집 화면 미리보기·전체화면·자막 입힌 동영상이 모두 이 값으로 그린다([SubtitleLayout]).
 * [sizePercent]: 100이면 예전 크기(영상 짧은 변의 5.5%), 60~200. [verticalPercent]: 글자 상자의 세로 위치, 0 맨 위 ~ 100 맨 아래.
 */
data class SubtitleStyle(
    val sizePercent: Int = 100,
    val verticalPercent: Int = BOTTOM,
    val font: SubtitleFont = SubtitleFont.DEFAULT,
    val customFontName: String? = null,
    val background: SubtitleBackground = SubtitleBackground.TRANSLUCENT,
    val outline: Boolean = true,
) {
    /** "이름=값"을 ;로 이은 한 줄(설정에 저장). */
    fun encode(): String = buildList {
        add("size=$sizePercent")
        add("v=$verticalPercent")
        add("font=${font.name}")
        customFontName?.let { add("name=" + it.replace(';', '_').replace('=', '_')) }
        add("bg=${background.name}")
        add("outline=$outline")
    }.joinToString(";")

    companion object {
        const val TOP = 6
        const val MIDDLE = 50
        const val BOTTOM = 96
        const val MIN_SIZE = 60
        const val MAX_SIZE = 200

        /** 예전 버전처럼 값이 없거나 망가졌으면 그 칸만 기본값으로. */
        fun decode(text: String?): SubtitleStyle {
            val d = SubtitleStyle()
            if (text.isNullOrBlank()) return d
            val m = text.split(';').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
            }.toMap()
            return SubtitleStyle(
                sizePercent = m["size"]?.toIntOrNull()?.coerceIn(MIN_SIZE, MAX_SIZE) ?: d.sizePercent,
                verticalPercent = m["v"]?.toIntOrNull()?.coerceIn(0, 100) ?: d.verticalPercent,
                font = SubtitleFont.entries.firstOrNull { it.name == m["font"] } ?: d.font,
                customFontName = m["name"]?.takeIf { it.isNotBlank() },
                background = SubtitleBackground.entries.firstOrNull { it.name == m["bg"] } ?: d.background,
                outline = m["outline"]?.toBooleanStrictOrNull() ?: d.outline,
            )
        }
    }
}
