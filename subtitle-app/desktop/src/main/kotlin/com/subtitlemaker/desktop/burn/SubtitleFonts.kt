package com.subtitlemaker.desktop.burn

import java.awt.Font
import java.awt.GraphicsEnvironment

/** 한 글자 묶음과 그것을 그릴 글꼴. */
data class FontRun(val text: String, val font: Font)

/**
 * 자막 한 줄을 "글자를 그릴 수 있는 글꼴"별로 나눈다. 자막에 한국어·일본어·중국어가 섞여 있어도 글자마다 알맞은 글꼴로
 * 그려서, 한 글꼴에 없는 글자가 빈 네모(□)로 나오지 않게 한다.
 */
object SubtitleFonts {
    /**
     * [text]를 [fonts]로 나눈다. 각 글자는 그릴 수 있는 첫 글꼴로, 아무 글꼴도 못 그리면 첫 글꼴로 맡긴다(자리는 지킨다).
     * 이어지는 같은 글꼴 글자는 한 묶음으로 둔다. 이모지 같은 보충 문자(서로게이트 쌍)는 한 글자로 센다.
     */
    fun runs(text: String, fonts: List<Font>): List<FontRun> {
        require(fonts.isNotEmpty()) { "글꼴이 적어도 하나는 있어야 해요." }
        val out = mutableListOf<FontRun>()
        val sb = StringBuilder()
        var cur: Font? = null
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = Character.charCount(cp)
            val f = fonts.firstOrNull { it.canDisplay(cp) } ?: fonts.first()
            if (cur != null && f !== cur) {
                out += FontRun(sb.toString(), cur)
                sb.setLength(0)
            }
            cur = f
            sb.append(text, i, i + n)
            i += n
        }
        if (cur != null && sb.isNotEmpty()) out += FontRun(sb.toString(), cur)
        return out
    }

    /**
     * 자막에 쓸 글꼴 차례. 한국어 글꼴을 맨 앞에(기본), 그다음 일본어·중국어 글꼴, 마지막으로 거의 모든 글자를 그리는
     * 논리 글꼴(SansSerif)을 둔다. 설치된 것만, 차례는 그대로 유지한다.
     */
    fun preferredFamilies(): List<String> {
        val families = try {
            GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
        } catch (_: Exception) {
            emptySet()
        }
        return WANTED.filter { it in families }
    }

    /** 자막을 그릴 글꼴 목록(가장 앞이 기본). 적어도 논리 글꼴 하나는 들어간다. */
    fun fontsFor(size: Int, families: List<String> = preferredFamilies()): List<Font> =
        (families + Font.SANS_SERIF).distinct().map { Font(it, Font.BOLD, size) }

    /** 한국어 → 일본어 → 중국어 순. 앞쪽일수록 그 언어 자막을 더 자연스러운 글꼴로 그린다. */
    private val WANTED = listOf(
        // 한국어
        "Malgun Gothic", "맑은 고딕", "Noto Sans CJK KR", "Noto Sans KR", "NanumGothic", "나눔고딕", "Apple SD Gothic Neo",
        // 일본어
        "Yu Gothic UI", "Yu Gothic", "Meiryo", "MS Gothic", "Noto Sans CJK JP", "IPAGothic",
        // 중국어(간체·번체)
        "Microsoft YaHei", "Microsoft JhengHei", "SimSun", "Noto Sans CJK SC", "Noto Sans CJK TC",
        // 두루 쓰는 대체
        "WenQuanYi Zen Hei", "Noto Sans CJK", "Segoe UI",
    )
}
