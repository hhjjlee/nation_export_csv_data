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

    @Test fun generateJson_sendsKeyHeaderAndSchema_parsesTextAndUsage() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"{\"a\":1}"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":2}}""",
            ).build(),
        )
        val r = client.generateJson(
            "gemini-flash-latest", "sys",
            listOf(GeminiPart.Text("hi"), GeminiPart.InlineData("audio/wav", "QUJD")),
            buildJsonObject { put("type", "object") },
        )
        assertEquals("{\"a\":1}", r.text)
        assertEquals(TokenUsage(10, 7), r.usage)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-flash-latest:generateContent", req.url.encodedPath)
        assertEquals("KEY", req.headers["x-goog-api-key"])
        val body = req.body!!.utf8()
        assertTrue(body.contains("\"responseJsonSchema\""))
        assertTrue(body.contains("\"responseMimeType\":\"application/json\""))
        assertTrue(body.contains("\"systemInstruction\""))
        assertTrue(body.contains("\"inlineData\":{\"mimeType\":\"audio/wav\",\"data\":\"QUJD\"}"))
    }

    @Test fun safetyFinish_throwsBlocked() {
        server.enqueue(MockResponse.Builder().body("""{"candidates":[{"finishReason":"SAFETY"}]}""").build())
        assertThrows(ApiError.Blocked::class.java) {
            runBlocking { client.generateJson("m", "s", emptyList(), JsonObject(emptyMap())) }
        }
    }

    @Test fun promptBlocked_throwsBlocked() {
        server.enqueue(MockResponse.Builder().body("""{"promptFeedback":{"blockReason":"PROHIBITED_CONTENT"}}""").build())
        assertThrows(ApiError.Blocked::class.java) {
            runBlocking { client.generateJson("m", "s", emptyList(), JsonObject(emptyMap())) }
        }
    }

    @Test fun http403_throwsAuth() {
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":{"message":"API key not valid"}}""").build())
        assertThrows(ApiError.Auth::class.java) {
            runBlocking { client.generateJson("m", "s", emptyList(), JsonObject(emptyMap())) }
        }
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
