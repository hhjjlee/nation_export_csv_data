package com.photorenamer.app.learn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleRulesTest {
    @Test fun clean_makesOneTidyLine() =
        assertEquals("영수증은 가게 이름 뒤에 금액을 붙인다", TitleRules.clean("  영수증은 가게 이름 뒤에\n  금액을   붙인다 \t"))

    @Test fun clean_dropsListMarkersTheModelAdded() {
        assertEquals("영수증은 금액을 붙인다", TitleRules.clean("- 영수증은 금액을 붙인다"))
        assertEquals("영수증은 금액을 붙인다", TitleRules.clean("1. 영수증은 금액을 붙인다"))
        assertEquals("영수증은 금액을 붙인다", TitleRules.clean("• 영수증은 금액을 붙인다"))
    }

    @Test fun isValid_needsTextWithinTheLimit() {
        assertTrue(TitleRules.isValid("가".repeat(TitleRules.MAX_LENGTH)))
        assertFalse(TitleRules.isValid("가".repeat(TitleRules.MAX_LENGTH + 1)))
        assertFalse(TitleRules.isValid("   \n "))
    }

    @Test fun add_appendsCleanedRules() = assertEquals(
        listOf("제목은 영어로 쓴다", "영수증은 금액을 붙인다"),
        TitleRules.add(listOf("제목은 영어로 쓴다"), listOf("  영수증은   금액을 붙인다 ")),
    )

    @Test fun add_skipsRulesAlreadySaved_ignoringSpacingAndCase() = assertEquals(
        listOf("스크린샷은 App 이름을 앞에 쓴다"),
        TitleRules.add(listOf("스크린샷은 App 이름을 앞에 쓴다"), listOf("스크린샷은  app 이름을 앞에 쓴다", "스크린샷은 App 이름을 앞에 쓴다.")),
    )

    @Test fun add_skipsBlankAndTooLongRules() = assertEquals(
        listOf("짧은 규칙"),
        TitleRules.add(emptyList(), listOf("  ", "가".repeat(TitleRules.MAX_LENGTH + 1), "짧은 규칙")),
    )

    @Test fun add_stopsAtTheMaximumCount() {
        val full = (1..TitleRules.MAX_COUNT - 1).map { "규칙 $it" }

        val result = TitleRules.add(full, listOf("새 규칙 가", "새 규칙 나"))

        assertEquals(TitleRules.MAX_COUNT, result.size)
        assertEquals("새 규칙 가", result.last())
    }

    @Test fun replace_changesOneRule() =
        assertEquals(listOf("가", "고친 규칙", "다"), TitleRules.replace(listOf("가", "나", "다"), 1, " 고친  규칙 "))

    @Test fun replace_withBlankOrTooLongOrDuplicateText_changesNothing() {
        val rules = listOf("가", "나", "다")
        assertEquals(rules, TitleRules.replace(rules, 1, "  "))
        assertEquals(rules, TitleRules.replace(rules, 1, "가".repeat(TitleRules.MAX_LENGTH + 1)))
        assertEquals(rules, TitleRules.replace(rules, 1, "다"))
        assertEquals(rules, TitleRules.replace(rules, 7, "라"))
    }

    @Test fun replace_withTheSameRuleInDifferentSpacing_isAllowed() =
        assertEquals(listOf("가", "나 나", "다"), TitleRules.replace(listOf("가", "나  나", "다"), 1, "나 나"))

    @Test fun remove_dropsOneRule() {
        assertEquals(listOf("가", "다"), TitleRules.remove(listOf("가", "나", "다"), 1))
        assertEquals(listOf("가"), TitleRules.remove(listOf("가"), 3))
    }

    @Test fun sanitize_cleansWhatWasStored() = assertEquals(
        listOf("가", "나"),
        TitleRules.sanitize(listOf(" 가 ", "", "가", "나") + List(30) { "가".repeat(TitleRules.MAX_LENGTH + 1) }),
    )

    @Test fun sanitize_keepsAtMostTheMaximumCount() =
        assertEquals(TitleRules.MAX_COUNT, TitleRules.sanitize((1..40).map { "규칙 $it" }).size)
}
