package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.net.ApiError
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ClaudeTranslatorTest {
    private val server = MockWebServer()

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun enqueueMessage(model: String, content: String, stopReason: String) = server.enqueue(
        MockResponse.Builder().addHeader("content-type", "application/json")
            .body("""{"id":"m","type":"message","role":"assistant","model":"$model","content":$content,"stop_reason":"$stopReason","stop_sequence":null,"usage":{"input_tokens":12,"output_tokens":4}}""")
            .build(),
    )

    @Test fun claude_requestHasFallbackEffortAndSchema() = runTest {
        enqueueMessage("claude-opus-5-5", """[{"type":"text","text":"{\"items\":[{\"id\":0,\"ko\":\"안녕\"}]}"}]""", "end_turn")
        val r = ClaudeTranslator("k", "claude-opus-5-5", server.url("/").toString()).translate(listOf(TranslationLine(0, "Hi")), emptyList())
        assertEquals(mapOf(0 to "안녕"), r.byId)
        assertEquals(TokenUsage(12, 4), r.usage)
        val req = server.takeRequest()
        val body = req.body!!.utf8()
        assertTrue(body.contains("\"fallbacks\":\"default\""))
        assertTrue(body.contains("\"effort\":\"low\""))
        assertTrue(body.contains("\"claude-opus-5-5\""))
        assertTrue(body.contains("\"json_schema\""))
        assertTrue(body.contains("\"cache_control\""))
        assertTrue(req.headers["anthropic-beta"]!!.contains("server-side-fallback-2026-07-01"))
        assertEquals("Bearer k", req.headers["Authorization"])
    }

    @Test fun claude_haiku_omitsFallbacks() = runTest {
        enqueueMessage("claude-haiku-5-5", """[{"type":"text","text":"{\"items\":[]}"}]""", "end_turn")
        ClaudeTranslator("k", "claude-haiku-5-5", server.url("/").toString()).translate(listOf(TranslationLine(0, "Hi")), emptyList())
        val req = server.takeRequest()
        assertFalse(req.body!!.utf8().contains("fallbacks"))
        assertFalse(req.headers["anthropic-beta"].orEmpty().contains("server-side-fallback"))
    }

    @Test fun claude_refusal_throwsBlocked() = runTest {
        enqueueMessage("claude-opus-5-5", "[]", "refusal")
        try {
            ClaudeTranslator("k", "claude-opus-5-5", server.url("/").toString()).translate(listOf(TranslationLine(0, "Hi")), emptyList())
            fail("expected Blocked")
        } catch (_: ApiError.Blocked) {
        }
    }

    @Test fun claude_401_throwsAuthWithoutRetry() = runTest {
        server.enqueue(
            MockResponse.Builder().code(401).addHeader("content-type", "application/json")
                .body("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""").build(),
        )
        try {
            ClaudeTranslator("bad", "claude-opus-5-5", server.url("/").toString()).translate(listOf(TranslationLine(0, "Hi")), emptyList())
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertEquals(401, e.code)
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun pricing_opus() = assertEquals(0.024, Pricing.claudeUsd("claude-opus-5-5", TokenUsage(1000, 1000))!!, 1e-9)

    @Test fun pricing_unknownModel_isNull() = assertEquals(null, Pricing.claudeUsd("gemini-flash-latest", TokenUsage(1, 1)))
}
