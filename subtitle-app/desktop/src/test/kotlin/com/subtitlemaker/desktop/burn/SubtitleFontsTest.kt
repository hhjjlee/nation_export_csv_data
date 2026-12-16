package com.subtitlemaker.desktop.burn

import java.awt.Font
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class SubtitleFontsTest {
    private fun family(name: String): Font? =
        Font(name, Font.PLAIN, 20).takeIf { it.family == name }

    private val latin = family("DejaVu Sans") // 한자·가나·한글을 못 그린다
    private val cjk = family("WenQuanYi Zen Hei") // 한자·가나·한글을 그린다

    @Test
    fun splitsALineIntoRuns_eachDrawableByItsFont() {
        assumeTrue(latin != null && cjk != null)
        val runs = SubtitleFonts.runs("A中B", listOf(latin!!, cjk!!))
        assertEquals(listOf("A", "中", "B"), runs.map { it.text })
        assertEquals(latin, runs[0].font)
        assertEquals(cjk, runs[1].font)
        assertEquals(latin, runs[2].font)
    }

    @Test
    fun keepsConsecutiveSameFontCharactersTogether() {
        assumeTrue(latin != null && cjk != null)
        val runs = SubtitleFonts.runs("中中中", listOf(latin!!, cjk!!))
        assertEquals(1, runs.size)
        assertEquals("中中中", runs[0].text)
        assertEquals(cjk, runs[0].font)
    }

    @Test
    fun characterNoFontCanDraw_fallsBackToTheFirstFont() {
        assumeTrue(latin != null && cjk != null)
        // 두 글꼴 모두 못 그리는 글자(여기서는 한자: latin은 못 그리므로 cjk로)와, 정말 아무도 못 그리는 경우의 첫 글꼴 대체.
        val onlyLatin = listOf(latin!!)
        val runs = SubtitleFonts.runs("中", onlyLatin)
        assertEquals(1, runs.size)
        assertEquals(latin, runs[0].font) // 아무도 못 그려도 첫 글꼴로 (빈 네모가 되더라도 자리는 지킨다)
    }

    @Test
    fun handlesSurrogatePairs_asOneCharacter() {
        assumeTrue(latin != null)
        val runs = SubtitleFonts.runs("A😀", listOf(latin!!)) // A + 😀
        assertEquals(1, runs.size)
        assertEquals("A😀", runs[0].text)
    }
}
