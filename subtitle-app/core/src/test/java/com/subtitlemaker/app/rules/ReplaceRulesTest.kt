package com.subtitlemaker.app.rules

import com.subtitlemaker.app.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplaceRulesTest {
    private fun seg(i: Int, ko: String?, src: String = "src$i") = Segment(i, i * 1000L, i * 1000L + 900, src, ko)

    @Test fun replacesEveryOccurrenceInKorean() {
        val r = ReplaceRules.apply(listOf(seg(0, "헐 진짜 헐")), "헐 = 어머")
        assertEquals("어머 진짜 어머", r.segments[0].korean)
        assertEquals(1, r.changedLines)
    }

    @Test fun sourceTextIsNeverTouched() {
        val r = ReplaceRules.apply(listOf(seg(0, "헐", src = "헐")), "헐 = 어머")
        assertEquals("헐", r.segments[0].source)
    }

    @Test fun untranslatedLinesStayUntranslated() {
        val r = ReplaceRules.apply(listOf(seg(0, null)), "src0 = x")
        assertEquals(null, r.segments[0].korean)
        assertEquals(0, r.changedLines)
    }

    @Test fun rulesRunInOrder() =
        assertEquals("다", ReplaceRules.apply(listOf(seg(0, "가")), "가 = 나\n나 = 다").segments[0].korean)

    @Test fun emptyTargetDeletesAndSpacesAreTidied() =
        assertEquals("그래서 갔어", ReplaceRules.apply(listOf(seg(0, "음 그래서  음 갔어")), "음 =").segments[0].korean)

    @Test fun lineThatBecomesEmptyKeepsOriginal() {
        val r = ReplaceRules.apply(listOf(seg(0, "음")), "음 =")
        assertEquals("음", r.segments[0].korean)
        assertEquals(0, r.changedLines)
    }

    @Test fun countsOnlyChangedLines() {
        val r = ReplaceRules.apply(listOf(seg(0, "헐"), seg(1, "응"), seg(2, "헐헐")), "헐 = 어머")
        assertEquals(2, r.changedLines)
        assertEquals("응", r.segments[1].korean)
    }

    @Test fun noRules_nothingChanges() {
        val list = listOf(seg(0, "헐"))
        val r = ReplaceRules.apply(list, "  \n# 메모")
        assertEquals(list, r.segments)
        assertEquals(0, r.changedLines)
    }

    @Test fun multiLineSubtitlesKeepTheirLineBreak() =
        assertEquals("어머\n진짜", ReplaceRules.apply(listOf(seg(0, "헐\n진짜")), "헐 = 어머").segments[0].korean)
}
