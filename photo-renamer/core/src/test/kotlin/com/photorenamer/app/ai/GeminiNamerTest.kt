package com.photorenamer.app.ai

import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.enqueueGeminiText
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.net.ApiError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GeminiNamerTest {
    private val server = MockWebServer()
    private val image = EncodedImage("QUJD")

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun namer() = GeminiNamer(GeminiClient("k", baseUrl = server.url("/")), "gemini-flash-latest")

    @Test fun sendsImageWithSchema_andReturnsSuggestion() = runTest {
        server.enqueueGeminiText("""{"title":"스타벅스 영수증","date":"2026-12-10"}""", input = 300, output = 12)

        val r = namer().suggest(image, "영수증은 금액도 넣어 줘")

        assertEquals(Suggestion("스타벅스 영수증", "2026-12-10"), r.suggestion)
        assertEquals(TokenUsage(300, 12), r.usage)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-flash-latest:generateContent", req.url.encodedPath)
        assertEquals("k", req.headers["x-goog-api-key"])
        val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
        val parts = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
        val inline = parts[0].jsonObject["inlineData"]!!.jsonObject
        assertEquals("image/jpeg", inline["mimeType"]!!.jsonPrimitive.content)
        assertEquals("QUJD", inline["data"]!!.jsonPrimitive.content)
        assertTrue(parts[1].jsonObject["text"]!!.jsonPrimitive.content.isNotBlank())
        val system = body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(system.contains("영수증은 금액도 넣어 줘"))
        val config = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", config["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals(NamingPrompt.SCHEMA, config["responseJsonSchema"])
    }

    @Test fun titleRules_areSentInTheSystemInstruction() = runTest {
        server.enqueueGeminiText("""{"title":"스타벅스 영수증 4500원","date":""}""")

        namer().suggest(image, "", listOf("영수증은 가게 이름 뒤에 금액을 붙인다"))

        val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals(
            NamingPrompt.system("", listOf("영수증은 가게 이름 뒤에 금액을 붙인다")),
            body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        )
    }

    @Test fun safetyBlock_isReportedAsBlocked() = runTest {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body("""{"promptFeedback":{"blockReason":"SAFETY"}}""").build())
        try {
            namer().suggest(image, "")
            fail("expected Blocked")
        } catch (_: ApiError.Blocked) {
        }
    }

    @Test fun rateLimit_isRetriedAndThenSucceeds() = runTest {
        server.enqueue(MockResponse.Builder().code(429).body("""{"error":{"details":[{"retryDelay":"2s"}]}}""").build())
        server.enqueueGeminiText("""{"title":"제주 일출","date":""}""")

        assertEquals("제주 일출", namer().suggest(image, "").suggestion.title)
        assertEquals(2, server.requestCount)
    }

    /** 요청에 실을 수 없는 글자가 섞인 키: 키 문제로 알리고, 오류 글에 키를 싣지 않는다. */
    @Test fun aKeyThatCannotBeSent_isAnAuthError_andIsNotEchoed() = runTest {
        val broken = GeminiClient("dummy-value\n-123", baseUrl = server.url("/"))
        try {
            GeminiNamer(broken, "gemini-flash-latest").suggest(image, "")
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertFalse(e.message.orEmpty().contains("dummy-value"))
        }
        try {
            broken.listModels()
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertFalse(e.message.orEmpty().contains("dummy-value"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun invalidKey_isAuthErrorWithoutRetry() = runTest {
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":{"message":"API key not valid.","details":[{"reason":"API_KEY_INVALID"}]}}""").build())
        try {
            namer().suggest(image, "")
            fail("expected Auth")
        } catch (_: ApiError.Auth) {
        }
        assertEquals(1, server.requestCount)
    }
}
