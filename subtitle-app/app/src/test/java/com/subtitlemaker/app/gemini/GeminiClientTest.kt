package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.net.ApiError
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiClientTest {
    private val server = MockWebServer()
    private lateinit var client: GeminiClient

    @Before fun setUp() {
        server.start()
        client = GeminiClient("KEY", baseUrl = server.url("/"))
    }

    @After fun tearDown() = server.close()

    private suspend fun call(model: String = "m", onText: (String) -> Unit = {}) =
        client.generateJson(model, "s", emptyList(), JsonObject(emptyMap()), onText)

    @Test fun generateJson_streamsSse_sendsKeyHeaderAndSchema_parsesTextAndUsage() = runTest {
        server.enqueueGeminiSse(
            """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"{\"a\":"}]}}]}""",
            """{"candidates":[{"content":{"parts":[{"text":"1}"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":2}}""",
        )
        val seen = mutableListOf<String>()
        val r = client.generateJson(
            "gemini-flash-latest", "sys",
            listOf(GeminiPart.Text("hi"), GeminiPart.InlineData("audio/wav", "QUJD")),
            buildJsonObject { put("type", "object") },
        ) { seen += it }
        assertEquals("{\"a\":1}", r.text)
        assertEquals(TokenUsage(10, 7), r.usage)
        assertFalse(r.truncated)
        assertEquals(listOf("{\"a\":", "{\"a\":1}"), seen)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-flash-latest:streamGenerateContent", req.url.encodedPath)
        assertEquals("sse", req.url.queryParameter("alt"))
        assertEquals("KEY", req.headers["x-goog-api-key"])
        val body = req.body!!.utf8()
        assertTrue(body.contains("\"responseJsonSchema\""))
        assertTrue(body.contains("\"responseMimeType\":\"application/json\""))
        assertTrue(body.contains("\"systemInstruction\""))
        assertTrue(body.contains("\"inlineData\":{\"mimeType\":\"audio/wav\",\"data\":\"QUJD\"}"))
    }

    // 생각(thinking)을 기본값(높음)으로 두면 응답이 수 분씩 걸린다: 낮게 두고 출력 길이에도 상한을 둔다.
    @Test fun gemini3OrAlias_sendsLowThinkingLevel_andOutputCap() = runTest {
        server.enqueueGeminiText("{}")
        call("gemini-flash-latest")
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body, body.contains("\"thinkingConfig\":{\"thinkingLevel\":\"low\"}"))
        assertTrue(body, body.contains("\"maxOutputTokens\":16384"))
    }

    @Test fun gemini25Flash_sendsThinkingBudgetZero() = runTest {
        server.enqueueGeminiText("{}")
        call("gemini-2.5-flash")
        assertTrue(server.takeRequest().body!!.utf8().contains("\"thinkingConfig\":{\"thinkingBudget\":0}"))
    }

    @Test fun http400AboutThinking_retriesOnceWithoutThinkingConfig() = runTest {
        server.enqueue(
            MockResponse.Builder().code(400)
                .body("""{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name \"thinkingLevel\" at 'generation_config.thinking_config': Cannot find field."}}""")
                .build(),
        )
        server.enqueueGeminiText("{\"ok\":true}")
        assertEquals("{\"ok\":true}", call("gemini-x").text)
        assertTrue(server.takeRequest().body!!.utf8().contains("thinkingConfig"))
        assertFalse(server.takeRequest().body!!.utf8().contains("thinkingConfig"))
    }

    @Test fun http404_throwsModelUnavailable_withGoogleMessage() {
        server.enqueue(
            MockResponse.Builder().code(404).body(
                """{"error":{"code":404,"message":"This model models/gemini-2.5-flash is no longer available to new users. Please update your code to use models/gemini-3.5-flash-lite for the latest features.","status":"NOT_FOUND"}}""",
            ).build(),
        )
        val e = assertThrows(ApiError.ModelUnavailable::class.java) { runBlocking { call("gemini-2.5-flash") } }
        assertTrue(e.detail, e.detail.startsWith("This model models/gemini-2.5-flash is no longer available"))
    }

    @Test fun maxTokensFinish_returnsTruncatedText() = runTest {
        server.enqueueGeminiSse(textEvent("{\"segments\":[{\"start\":1", finish = "MAX_TOKENS"))
        val r = call()
        assertTrue(r.truncated)
        assertEquals("{\"segments\":[{\"start\":1", r.text)
    }

    @Test fun errorEventInsideStream_isMapped() {
        server.enqueueGeminiSse(textEvent("{\"a\""), """{"error":{"code":503,"message":"The model is overloaded."}}""")
        assertThrows(ApiError.Server::class.java) { runBlocking { call() } }
    }

    @Test fun safetyFinish_throwsBlocked() {
        server.enqueueGeminiSse("""{"candidates":[{"finishReason":"SAFETY"}]}""")
        assertThrows(ApiError.Blocked::class.java) { runBlocking { call() } }
    }

    @Test fun promptBlocked_throwsBlocked() {
        server.enqueueGeminiSse("""{"promptFeedback":{"blockReason":"PROHIBITED_CONTENT"}}""")
        assertThrows(ApiError.Blocked::class.java) { runBlocking { call() } }
    }

    @Test fun http403_throwsAuth() {
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":{"message":"API key not valid"}}""").build())
        assertThrows(ApiError.Auth::class.java) { runBlocking { call() } }
    }

    @Test fun listModels_filtersAndStripsPrefix() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"models":[{"name":"models/gemini-x-flash","displayName":"X","supportedGenerationMethods":["generateContent"]},{"name":"models/embedding-1","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"p2"}""",
            ).build(),
        )
        server.enqueue(
            MockResponse.Builder().body(
                """{"models":[{"name":"models/gemini-y-pro","displayName":"Y","supportedGenerationMethods":["generateContent","countTokens"]}]}""",
            ).build(),
        )
        assertEquals(listOf(GeminiModelInfo("gemini-x-flash", "X"), GeminiModelInfo("gemini-y-pro", "Y")), client.listModels())
        server.takeRequest()
        assertEquals("p2", server.takeRequest().url.queryParameter("pageToken"))
    }
}
