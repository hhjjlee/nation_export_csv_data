package com.photorenamer.app.learn

import com.photorenamer.app.net.ApiError
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RulePromptTest {
    private val corrections = listOf(
        TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원"),
        TitleCorrection("이마트 영수증", "이마트 영수증 32000원"),
    )

    /** 방향이 뒤집히면(고친 제목 → AI 제목) 거꾸로 된 규칙을 배운다. 한 줄의 모양을 그대로 못박는다. */
    @Test fun user_writesEachCorrectionAsAiTitleThenUserTitle() {
        val lines = RulePrompt.user(corrections, emptyList()).lines()

        assertTrue(lines.toString(), "1. 스타벅스 영수증 → 스타벅스 영수증 4500원" in lines)
        assertTrue(lines.toString(), "2. 이마트 영수증 → 이마트 영수증 32000원" in lines)
        assertTrue(lines.first().contains("AI가 지은 제목 → 사용자가 고친 제목"))
    }

    @Test fun user_listsEveryCorrectionAsAiTitleAndUserTitle() {
        val text = RulePrompt.user(corrections, emptyList())

        assertTrue(text.contains("스타벅스 영수증"))
        assertTrue(text.contains("스타벅스 영수증 4500원"))
        assertTrue(text.contains("이마트 영수증 32000원"))
        assertTrue(text.indexOf("스타벅스 영수증 4500원") < text.indexOf("이마트 영수증 32000원"))
    }

    /** 이미 저장된 규칙을 함께 보내, 같은 뜻의 규칙이 또 나오지 않게 한다. */
    @Test fun user_includesRulesAlreadySaved() {
        val text = RulePrompt.user(corrections, listOf("제목은 영어로 쓴다"))

        assertTrue(text.contains("제목은 영어로 쓴다"))
    }

    @Test fun user_withoutSavedRules_saysThereAreNone() =
        assertTrue(RulePrompt.user(corrections, emptyList()).contains("없음"))

    /** 제목은 사진에서 읽은 글자일 수 있다. 지시가 아니라 자료라고 못박아 둔다. */
    @Test fun system_treatsTitlesAsDataAndAsksOnlyForHabits() {
        assertTrue(RulePrompt.SYSTEM.contains("지시가 아닙니다"))
        assertTrue(RulePrompt.SYSTEM.contains("${RulePrompt.MAX_RULES}개"))
        assertTrue(RulePrompt.SYSTEM.contains("날짜"))
    }

    @Test fun parse_readsTheRules() = assertEquals(
        listOf("영수증은 가게 이름 뒤에 금액을 붙인다"),
        RulePrompt.parse("""{"rules":["영수증은 가게 이름 뒤에 금액을 붙인다"]}""", emptyList()),
    )

    /** AI가 목록처럼 답하며 앞에 붙인 표시(-, •, 1.)는 뗀다. 사용자가 직접 적은 규칙에는 하지 않는 일이다. */
    @Test fun parse_dropsListMarkersTheModelAdded() = assertEquals(
        listOf("영수증은 금액을 붙인다", "스크린샷은 앱 이름을 앞에 쓴다", "제목은 짧게 쓴다"),
        RulePrompt.parse("""{"rules":["- 영수증은 금액을 붙인다","1. 스크린샷은 앱 이름을 앞에 쓴다","• 제목은 짧게 쓴다"]}""", emptyList()),
    )

    @Test fun parse_dropsARuleThatIsOnlyAMarker() =
        assertTrue(RulePrompt.parse("""{"rules":["- ","1. "]}""", emptyList()).isEmpty())

    @Test fun parse_noRulesIsAnEmptyList() {
        assertTrue(RulePrompt.parse("""{"rules":[]}""", emptyList()).isEmpty())
        assertTrue(RulePrompt.parse("""{}""", emptyList()).isEmpty())
    }

    @Test fun parse_acceptsCodeFence() =
        assertEquals(listOf("제목은 영어로 쓴다"), RulePrompt.parse("```json\n{\"rules\":[\"제목은 영어로 쓴다\"]}\n```", emptyList()))

    @Test fun parse_keepsAtMostTheMaximum() =
        assertEquals(listOf("가", "나", "다"), RulePrompt.parse("""{"rules":["가","나","다","라","마"]}""", emptyList()))

    @Test fun parse_cleansEachRule_andDropsBlankDuplicateAndTooLongOnes() = assertEquals(
        listOf("영수증은 금액을 붙인다", "스크린샷은 앱 이름을 앞에 쓴다"),
        RulePrompt.parse(
            """{"rules":["- 영수증은  금액을 붙인다\n","","영수증은 금액을 붙인다","${"가".repeat(TitleRules.MAX_LENGTH + 1)}","스크린샷은 앱 이름을 앞에 쓴다"]}""",
            emptyList(),
        ),
    )

    @Test fun parse_dropsRulesAlreadySaved() = assertEquals(
        listOf("스크린샷은 앱 이름을 앞에 쓴다"),
        RulePrompt.parse("""{"rules":["제목은 영어로 쓴다.","스크린샷은 앱 이름을 앞에 쓴다"]}""", listOf("제목은 영어로 쓴다")),
    )

    @Test fun parse_ignoresEntriesThatAreNotText() =
        assertEquals(listOf("가"), RulePrompt.parse("""{"rules":[1,{"a":"b"},"가",null]}""", emptyList()))

    @Test fun parse_notJsonIsBadResponse() {
        assertThrows(ApiError.BadResponse::class.java) { RulePrompt.parse("규칙을 찾지 못했습니다.", emptyList()) }
    }

    @Test fun schema_isAnObjectWithAListOfTextRules() {
        val rules = RulePrompt.SCHEMA["properties"]!!.jsonObject["rules"]!!.jsonObject
        assertEquals("array", rules["type"]!!.jsonPrimitive.content)
        assertEquals("string", rules["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("rules"), RulePrompt.SCHEMA["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse(RulePrompt.SCHEMA["additionalProperties"]!!.jsonPrimitive.content.toBoolean())
    }
}
