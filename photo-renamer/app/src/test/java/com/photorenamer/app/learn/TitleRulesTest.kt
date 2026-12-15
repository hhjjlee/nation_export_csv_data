package com.photorenamer.app.learn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleRulesTest {
    @Test fun clean_makesOneTidyLine() =
        assertEquals("영수증은 가게 이름 뒤에 금액을 붙인다", TitleRules.clean("  영수증은 가게 이름 뒤에\n  금액을   붙인다 \t"))

    /** 사용자가 직접 적은 규칙은 맨 앞의 기호도 뜻의 일부다. 멋대로 떼면 뜻이 달라진다. */
    @Test fun clean_keepsLeadingSymbolsTheUserTyped() {
        assertEquals("- 대신 _를 쓴다", TitleRules.clean("- 대신 _를 쓴다"))
        assertEquals("* 표시는 넣지 않는다", TitleRules.clean("* 표시는 넣지 않는다"))
        assertEquals("1. 2. 순서로 번호를 쓴다", TitleRules.clean("1. 2. 순서로 번호를 쓴다"))
    }

    /** 저장할 때와 읽을 때 여러 번 정리해도 글이 더 바뀌지 않아야, 저장했다고 알린 개수와 실제가 어긋나지 않는다. */
    @Test fun clean_appliedAgain_changesNothingMore() {
        for (raw in listOf("- - 금액을 붙인다", "1. 2. 순서", "  영수증은\n금액 ", "• 가게 이름", "제목은 영어로 쓴다.")) {
            val once = TitleRules.clean(raw)
            assertEquals(raw, once, TitleRules.clean(once))
        }
    }

    /** 화면에 보이지 않는 글자는 뺀다. 사용자가 보고 확인한 글과 AI에게 전달되는 글이 같아야 한다. */
    @Test fun clean_dropsCharactersThatCannotBeSeen() {
        assertEquals("영수증은 금액을 붙인다", TitleRules.clean("영수증\u200B은 금액\u202E을 붙인\u2060다\uFEFF"))
        // 태그 문자(U+E0041 등): 화면에는 안 보이지만 글자로 읽힐 수 있다.
        assertEquals("제목은 짧게", TitleRules.clean("제목은 짧게" + String(Character.toChars(0xE0041)) + String(Character.toChars(0xE007F))))
        assertEquals("제목은 짧게", TitleRules.clean("제목은\u0000 짧\u0007게"))
        assertFalse(TitleRules.isValid("\u200B\u200D"))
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
