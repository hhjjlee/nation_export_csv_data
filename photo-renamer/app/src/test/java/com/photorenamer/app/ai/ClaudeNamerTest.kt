package com.photorenamer.app.ai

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

class ClaudeNamerTest {
    private val server = MockWebServer()
    private val image = EncodedImage("QUJD")

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun namer(model: String = "claude-opus-5-5", key: String = "k") = ClaudeNamer(key, model, server.url("/").toString())

    private fun enqueueMessage(model: String, content: String, stopReason: String) = server.enqueue(
        MockResponse.Builder().addHeader("content-type", "application/json")
            .body("""{"id":"m","type":"message","role":"assistant","model":"$model","content":$content,"stop_reason":"$stopReason","stop_sequence":null,"usage":{"input_tokens":1200,"output_tokens":30}}""")
            .build(),
    )

    @Test fun sendsImageWithSchema_andReturnsSuggestion() = runTest {
        enqueueMessage("claude-opus-5-5", """[{"type":"text","text":"{\"title\":\"스타벅스 영수증\",\"date\":\"2026-12-10\"}"}]""", "end_turn")

        val r = namer().suggest(image, "영수증은 금액도 넣어 줘")

        assertEquals(Suggestion("스타벅스 영수증", "2026-12-10"), r.suggestion)
        assertEquals(TokenUsage(1200, 30), r.usage)
        val req = server.takeRequest()
        val body = Json.parseToJsonElement(req.body!!.utf8()).jsonObject
        assertEquals("claude-opus-5-5", body["model"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        val source = content[0].jsonObject["source"]!!.jsonObject
        assertEquals("image", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("QUJD", source["data"]!!.jsonPrimitive.content)
        assertEquals("text", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(body["system"].toString().contains("영수증은 금액도 넣어 줘"))
        val output = body["output_config"]!!.jsonObject
        assertEquals("low", output["effort"]!!.jsonPrimitive.content)
        assertEquals("json_schema", output["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(NamingPrompt.SCHEMA, output["format"]!!.jsonObject["schema"])
        assertEquals("default", body["fallbacks"]!!.jsonPrimitive.content)
        assertTrue(req.headers["anthropic-beta"]!!.contains("server-side-fallback-2026-07-01"))
    }

    @Test fun titleRules_areSentInTheSystemPrompt() = runTest {
        enqueueMessage("claude-opus-5-5", """[{"type":"text","text":"{\"title\":\"스타벅스 영수증 4500원\",\"date\":\"\"}"}]""", "end_turn")

        namer().suggest(image, "", listOf("영수증은 가게 이름 뒤에 금액을 붙인다"))

        val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals(
            NamingPrompt.system("", listOf("영수증은 가게 이름 뒤에 금액을 붙인다")),
            body["system"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content,
        )
    }

    @Test fun haiku_omitsFallbacks() = runTest {
        enqueueMessage("claude-haiku-5-5", """[{"type":"text","text":"{\"title\":\"제주 일출\",\"date\":\"\"}"}]""", "end_turn")
        namer("claude-haiku-5-5").suggest(image, "")
        val req = server.takeRequest()
        assertFalse(req.body!!.utf8().contains("fallbacks"))
        assertFalse(req.headers["anthropic-beta"].orEmpty().contains("server-side-fallback"))
    }

    @Test fun refusal_isReportedAsBlocked() = runTest {
        enqueueMessage("claude-opus-5-5", "[]", "refusal")
        try {
            namer().suggest(image, "")
            fail("expected Blocked")
        } catch (_: ApiError.Blocked) {
        }
    }

    /**
     * 예전에 저장된 키에 줄바꿈 같은 글자가 섞여 있으면 요청을 만들 수조차 없다.
     * 알 수 없는 오류가 아니라 키 문제로 알리고, 오류 글에 키를 싣지 않는다.
     */
    @Test fun aKeyThatCannotBeSent_isAnAuthError_andIsNotEchoed() = runTest {
        try {
            namer(key = "dummy-value\n-123").suggest(image, "")
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertFalse(e.message.orEmpty().contains("dummy-value"))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun wrongKey_isAuthErrorWithoutRetry() = runTest {
        server.enqueue(
            MockResponse.Builder().code(401).addHeader("content-type", "application/json")
                .body("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""").build(),
        )
        try {
            namer(key = "bad").suggest(image, "")
            fail("expected Auth")
        } catch (e: ApiError.Auth) {
            assertEquals(401, e.code)
        }
        assertEquals(1, server.requestCount)
    }
}
