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
}
