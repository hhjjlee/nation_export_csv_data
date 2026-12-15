package com.photorenamer.app.learn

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

class ClaudeRuleLearnerTest {
    private val server = MockWebServer()
    private val corrections = listOf(
        TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원"),
        TitleCorrection("이마트 영수증", "이마트 영수증 32000원"),
    )

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun learner(model: String = "claude-opus-5-5", key: String = "k") = ClaudeRuleLearner(key, model, server.url("/").toString())

    private fun enqueueMessage(content: String, stopReason: String = "end_turn") = server.enqueue(
        MockResponse.Builder().addHeader("content-type", "application/json")
            .body("""{"id":"m","type":"message","role":"assistant","model":"claude-opus-5-5","content":$content,"stop_reason":"$stopReason","stop_sequence":null,"usage":{"input_tokens":300,"output_tokens":40}}""")
            .build(),
    )

    private fun enqueueRules(vararg rules: String) =
        enqueueMessage("""[{"type":"text","text":"{\"rules\":[${rules.joinToString(",") { "\\\"$it\\\"" }}]}"}]""")

    /** 규칙을 배우려고 사진을 다시 보내면 안 된다. 제목 글자만 보낸다. */
    @Test fun sendsOnlyTheTitles_andReturnsTheRules() = runTest {
        enqueueRules("영수증은 가게 이름 뒤에 금액을 붙인다")

        val rules = learner().learn(corrections, listOf("제목은 영어로 쓴다"))

        assertEquals(listOf("영수증은 가게 이름 뒤에 금액을 붙인다"), rules)
        val req = server.takeRequest()
        assertEquals("/v1/messages", req.url.encodedPath)
        assertEquals("Bearer k", req.headers["Authorization"])
        assertEquals("2026-10-21", req.headers["anthropic-version"])
        val raw = req.body!!.utf8()
        val body = Json.parseToJsonElement(raw).jsonObject
        assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonArray
        assertEquals(1, content.size)
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        val text = content[0].jsonObject["text"]!!.jsonPrimitive.content
        assertEquals(RulePrompt.user(corrections, listOf("제목은 영어로 쓴다")), text)
        assertFalse(raw.contains("\"image\""))
        assertFalse(raw.contains("base64"))
        assertEquals(RulePrompt.SYSTEM, body["system"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        val format = body["output_config"]!!.jsonObject["format"]!!.jsonObject
        assertEquals("json_schema", format["type"]!!.jsonPrimitive.content)
        assertEquals(RulePrompt.SCHEMA, format["schema"])
        assertEquals("default", body["fallbacks"]!!.jsonPrimitive.content)
        assertTrue(req.headers["anthropic-beta"]!!.contains("server-side-fallback-2026-07-01"))
    }

    @Test fun haiku_omitsFallbacks() = runTest {
        enqueueRules()
        assertTrue(learner("claude-haiku-5-5").learn(corrections, emptyList()).isEmpty())
        val req = server.takeRequest()
        assertFalse(req.body!!.utf8().contains("fallbacks"))
        assertFalse(req.headers["anthropic-beta"].orEmpty().contains("server-side-fallback"))
    }

    @Test fun rulesAlreadySaved_areNotProposedAgain() = runTest {
        enqueueRules("제목은 영어로 쓴다", "영수증은 금액을 붙인다")

        assertEquals(listOf("영수증은 금액을 붙인다"), learner().learn(corrections, listOf("제목은 영어로 쓴다")))
    }

    @Test fun refusal_isReportedAsBlocked() = runTest {
        enqueueMessage("[]", "refusal")
        try {
            learner().learn(corrections, emptyList())
            fail("expected Blocked")
        } catch (_: ApiError.Blocked) {
        }
    }

    @Test fun wrongKey_isAuthErrorWithoutRetry() = runTest {
        server.enqueue(
            MockResponse.Builder().code(401).addHeader("content-type", "application/json")
                .body("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""").build(),
        )
        try {
            learner(key = "bad").learn(corrections, emptyList())
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertEquals(401, e.code)
        }
        assertEquals(1, server.requestCount)
    }
}
