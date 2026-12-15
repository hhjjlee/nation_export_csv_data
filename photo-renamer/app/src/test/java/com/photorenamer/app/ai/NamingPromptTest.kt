package com.photorenamer.app.ai

import com.photorenamer.app.net.ApiError
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NamingPromptTest {
    @Test fun parse_readsTitleAndDate() = assertEquals(
        Suggestion("스타벅스 영수증", "2026-12-10"),
        NamingPrompt.parse("""{"title":"스타벅스 영수증","date":"2026-12-10"}"""),
    )

    @Test fun parse_emptyDateBecomesNull() =
        assertEquals(Suggestion("제주 일출", null), NamingPrompt.parse("""{"title":"제주 일출","date":""}"""))

    @Test fun parse_missingDateBecomesNull() = assertEquals(Suggestion("제주 일출", null), NamingPrompt.parse("""{"title":"제주 일출"}"""))

    @Test fun parse_acceptsCodeFence() =
        assertEquals(Suggestion("제주 일출", null), NamingPrompt.parse("```json\n{\"title\":\"제주 일출\",\"date\":\"\"}\n```"))

    @Test fun parse_cleansTitleForUseInFileName() = assertEquals(
        "영수증 스타벅스강남",
        NamingPrompt.parse("""{"title":" \"영수증: 스타벅스/강남\"\n","date":""}""").title,
    )

    @Test fun parse_dropsImageExtensionTheModelAdded() =
        assertEquals("회의록 화이트보드", NamingPrompt.parse("""{"title":"회의록 화이트보드.JPG","date":""}""").title)

    @Test fun parse_keepsDotsThatAreNotImageExtensions() =
        assertEquals("앱 버전 2.5 안내", NamingPrompt.parse("""{"title":"앱 버전 2.5 안내","date":""}""").title)

    @Test fun parse_blankTitleIsBadResponse() {
        assertThrows(ApiError.BadResponse::class.java) { NamingPrompt.parse("""{"title":"  ","date":""}""") }
        assertThrows(ApiError.BadResponse::class.java) { NamingPrompt.parse("""{"date":"2026-12-10"}""") }
    }

    @Test fun parse_notJsonIsBadResponse() {
        assertThrows(ApiError.BadResponse::class.java) { NamingPrompt.parse("죄송하지만 도와드릴 수 없습니다.") }
    }

    @Test fun system_appendsExtraInstruction() {
        val s = NamingPrompt.system("  영수증은 금액도 넣어 줘 ")
        assertTrue(s.startsWith(NamingPrompt.SYSTEM))
        assertTrue(s.endsWith("영수증은 금액도 넣어 줘"))
    }

    @Test fun system_blankExtraAddsNothing() = assertEquals(NamingPrompt.SYSTEM, NamingPrompt.system("   "))

    @Test fun schema_requiresTitleAndDate() {
        val required = NamingPrompt.SCHEMA["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("title", "date"), required)
        assertEquals(setOf("title", "date"), NamingPrompt.SCHEMA["properties"]!!.jsonObject.keys)
    }
}
