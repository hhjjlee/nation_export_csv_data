package com.subtitlemaker.app.rules

import org.junit.Assert.assertEquals
import org.junit.Test

class RuleLinesTest {
    @Test fun parsesEverySeparator() = assertEquals(
        listOf(RulePair("Tony", "토니"), RulePair("Ann", "앤"), RulePair("Bob", "밥"), RulePair("NYC", "뉴욕")),
        RuleLines.parse("Tony → 토니\nAnn -> 앤\nBob => 밥\nNYC = 뉴욕"),
    )

    @Test fun trimsAndSkipsBlankAndCommentLines() =
        assertEquals(listOf(RulePair("헐", "어머")), RuleLines.parse("\n  # 메모\n   헐   =   어머  \n\n"))

    @Test fun splitsOnFirstSeparatorOnly() = assertEquals(listOf(RulePair("a", "b = c")), RuleLines.parse("a = b = c"))

    @Test fun lineWithoutSeparatorIsIgnored() = assertEquals(emptyList<RulePair>(), RuleLines.parse("그냥 글"))

    @Test fun emptySourceIsIgnored() = assertEquals(emptyList<RulePair>(), RuleLines.parse(" = 어머"))

    @Test fun emptyTarget_onlyWhenAllowed() {
        assertEquals(emptyList<RulePair>(), RuleLines.parse("음 ="))
        assertEquals(listOf(RulePair("음", "")), RuleLines.parse("음 =", allowEmptyTarget = true))
    }

    @Test fun windowsLineEndings() = assertEquals(listOf(RulePair("a", "b"), RulePair("c", "d")), RuleLines.parse("a=b\r\nc=d\r\n"))
}
