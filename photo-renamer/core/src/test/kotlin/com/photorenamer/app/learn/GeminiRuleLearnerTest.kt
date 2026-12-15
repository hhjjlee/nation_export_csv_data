package com.photorenamer.app.learn

import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.enqueueGeminiText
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
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class GeminiRuleLearnerTest {
    private val server = MockWebServer()
    private val corrections = listOf(TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원"))

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun learner() = GeminiRuleLearner(GeminiClient("k", baseUrl = server.url("/")), "gemini-flash-latest")

    /** 규칙을 배우려고 사진을 다시 보내면 안 된다. 제목 글자만 보낸다. */
    @Test fun sendsOnlyTheTitles_andReturnsTheRules() = runTest {
        server.enqueueGeminiText("""{"rules":["영수증은 가게 이름 뒤에 금액을 붙인다"]}""")

        val rules = learner().learn(corrections, listOf("제목은 영어로 쓴다"))

        assertEquals(listOf("영수증은 가게 이름 뒤에 금액을 붙인다"), rules)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-flash-latest:generateContent", req.url.encodedPath)
        assertEquals("k", req.headers["x-goog-api-key"])
        val raw = req.body!!.utf8()
        val body = Json.parseToJsonElement(raw).jsonObject
        val parts = body["contents"]!!.jsonArray.single().jsonObject["parts"]!!.jsonArray
        assertEquals(1, parts.size)
        assertEquals(RulePrompt.user(corrections, listOf("제목은 영어로 쓴다")), parts[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertFalse(raw.contains("inlineData"))
        val system = body["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        assertEquals(RulePrompt.SYSTEM, system)
        val config = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", config["responseMimeType"]!!.jsonPrimitive.content)
        assertEquals(RulePrompt.SCHEMA, config["responseJsonSchema"])
    }

    @Test fun rulesAlreadySaved_areNotProposedAgain() = runTest {
        server.enqueueGeminiText("""{"rules":["제목은 영어로 쓴다","영수증은 금액을 붙인다"]}""")

        assertEquals(listOf("영수증은 금액을 붙인다"), learner().learn(corrections, listOf("제목은 영어로 쓴다")))
    }

    @Test fun rateLimit_isRetriedAndThenSucceeds() = runTest {
        server.enqueue(MockResponse.Builder().code(429).body("""{"error":{"details":[{"retryDelay":"2s"}]}}""").build())
        server.enqueueGeminiText("""{"rules":[]}""")

        assertEquals(emptyList<String>(), learner().learn(corrections, emptyList()))
        assertEquals(2, server.requestCount)
    }

    @Test fun invalidKey_isAuthErrorWithoutRetry() = runTest {
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":{"message":"API key not valid.","details":[{"reason":"API_KEY_INVALID"}]}}""").build())
        try {
            learner().learn(corrections, emptyList())
            fail("expected Auth")
        } catch (_: ApiError.Auth) {
        }
        assertEquals(1, server.requestCount)
    }
}
