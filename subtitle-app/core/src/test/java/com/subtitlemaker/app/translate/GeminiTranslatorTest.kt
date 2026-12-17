package com.subtitlemaker.app.translate

import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.enqueueGeminiText
import com.subtitlemaker.app.model.TokenUsage
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiTranslatorTest {
    private val server = MockWebServer()

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    @Test fun retiredModel_404_withoutSuggestion_usesNewestFlashFromModelList() = runTest {
        server.enqueue(
            mockwebserver3.MockResponse.Builder().code(404)
                .body("""{"error":{"code":404,"message":"This model models/gemini-2.5-flash is no longer available to new users."}}""")
                .build(),
        )
        server.enqueue(
            mockwebserver3.MockResponse.Builder().code(200).body(
                """{"models":[""" +
                    """{"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},""" +
                    """{"name":"models/gemini-3.5-flash","supportedGenerationMethods":["generateContent"]},""" +
                    """{"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},""" +
                    """{"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]}]}""",
            ).build(),
        )
        server.enqueueGeminiText("""{"items":[{"id":1,"ko":"안녕"}]}""")
        val saved = mutableListOf<String>()
        val t = GeminiTranslator(GeminiClient("KEY", baseUrl = server.url("/")), "gemini-2.5-flash") { saved += it }
        val r = t.translate(listOf(TranslationLine(1, "hi")), emptyList())
        assertEquals(mapOf(1 to "안녕"), r.byId)
        server.takeRequest()
        assertEquals("/v1beta/models", server.takeRequest().url.encodedPath)
        assertEquals("/v1beta/models/gemini-3.8-flash:streamGenerateContent", server.takeRequest().url.encodedPath)
        assertEquals(listOf("gemini-3.8-flash"), saved)
    }

    @Test fun translate_parsesItemsAndUsage() = runTest {
        server.enqueueGeminiText("""{"items":[{"id":3,"ko":"안녕"},{"id":4,"ko":"잘 가"}]}""", input = 30, output = 8)
        val t = GeminiTranslator(GeminiClient("KEY", baseUrl = server.url("/")), "gemini-flash-latest")
        val r = t.translate(listOf(TranslationLine(3, "Hi"), TranslationLine(4, "Bye")), emptyList())
        assertEquals(mapOf(3 to "안녕", 4 to "잘 가"), r.byId)
        assertEquals(TokenUsage(30, 8), r.usage)
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("professional subtitle translator"))
        assertTrue(body.contains("responseJsonSchema"))
        assertTrue(body.contains("\\\"lines\\\""))
    }

    @Test fun translate_sendsUserRulesInSystemPrompt() = runTest {
        server.enqueueGeminiText("""{"items":[{"id":1,"ko":"토니"}]}""")
        val rules = com.subtitlemaker.app.rules.TranslationRules(glossary = "Tony = 토니")
        val t = GeminiTranslator(GeminiClient("KEY", baseUrl = server.url("/")), "gemini-flash-latest", rules = rules)
        t.translate(listOf(TranslationLine(1, "Tony")), emptyList())
        assertTrue(server.takeRequest().body!!.utf8().contains("Tony → 토니"))
    }
}
