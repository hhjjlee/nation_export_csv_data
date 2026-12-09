package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.enqueueGeminiSse
import com.subtitlemaker.app.gemini.enqueueGeminiText
import com.subtitlemaker.app.gemini.textEvent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiTranscriberTest {
    private val server = MockWebServer()
    private lateinit var client: GeminiClient

    @Before fun setUp() {
        server.start()
        client = GeminiClient("KEY", baseUrl = server.url("/"))
    }

    @After fun tearDown() = server.close()

    @Test fun parsesSecondsToMs_andSanitizes() = runTest {
        server.enqueueGeminiText("""{"language":"en","segments":[{"start":1.25,"end":3.5,"text":"Hi"},{"start":4,"end":3,"text":"x"}]}""")
        val t = GeminiTranscriber(client, "gemini-flash-latest").transcribeChunk(ShortArray(16_000 * 10), null)
        assertEquals("en", t.language)
        assertEquals(TranscriptPiece(1250, 3500, "Hi"), t.pieces[0])
        assertEquals(TranscriptPiece(4000, 5500, "x"), t.pieces[1])
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("audio/wav"))
        assertTrue(body.contains("The clip is 10 seconds long"))
    }

    @Test fun languageHint_isAddedToPrompt() = runTest {
        server.enqueueGeminiText("""{"language":"ja","segments":[]}""")
        val t = GeminiTranscriber(client, "m").transcribeChunk(ShortArray(16_000), "ja")
        assertTrue(t.pieces.isEmpty())
        assertTrue(server.takeRequest().body!!.utf8().contains("The spoken language is ja."))
    }

    // 스트리밍으로 받은 마지막 "end" 값으로 청크 안 진행률을 알린다(긴 청크에서 화면이 멈춘 것처럼 보이지 않게).
    @Test fun reportsProgressFromLatestEnd() = runTest {
        server.enqueueGeminiSse(
            textEvent("""{"language":"en","segments":[{"start":0,"end":2.5,"text":"a"},"""),
            textEvent("""{"start":3,"end":5,"text":"b"}]}""", finish = "STOP"),
        )
        val seen = mutableListOf<Float>()
        val t = GeminiTranscriber(client, "m").transcribeChunk(ShortArray(16_000 * 10), null) { seen += it }
        assertEquals(2, t.pieces.size)
        assertEquals(listOf(0.25f, 0.5f), seen)
    }

    // 출력 상한에 걸려 JSON이 잘리면 온전한 줄만 살린다.
    @Test fun truncatedJson_salvagesCompleteSegments() = runTest {
        server.enqueueGeminiSse(
            textEvent("""{"language":"en","segments":[{"start":0,"end":1,"text":"a"},{"start":1,"end":2,"text":"b"},{"start":2,"en""", finish = "MAX_TOKENS"),
        )
        val t = GeminiTranscriber(client, "m").transcribeChunk(ShortArray(16_000 * 10), null)
        assertEquals("en", t.language)
        assertEquals(listOf("a", "b"), t.pieces.map { it.text })
    }

    // 같은 줄이 끝없이 반복되는 응답(반복 루프)은 연속 2줄까지만 남긴다.
    @Test fun collapsesRunsOfRepeatedLines() = runTest {
        val segs = (0 until 5).joinToString(",") { """{"start":$it,"end":${it + 1},"text":"ah"}""" } + """,{"start":5,"end":6,"text":"ok"}"""
        server.enqueueGeminiText("""{"language":"en","segments":[$segs]}""")
        val t = GeminiTranscriber(client, "m").transcribeChunk(ShortArray(16_000 * 10), null)
        assertEquals(listOf("ah", "ah", "ok"), t.pieces.map { it.text })
    }

    @Test fun retiredModel_404_retriesWithSuggestedModel_andReportsIt() = runTest {
        server.enqueue(
            mockwebserver3.MockResponse.Builder().code(404)
                .body(
                    """{"error":{"code":404,"message":"This model models/gemini-2.5-flash is no longer available to new users. """ +
                        """Please update your code to use models/gemini-3.5-flash-lite for the latest features and improvements.","status":"NOT_FOUND"}}""",
                )
                .build(),
        )
        server.enqueueGeminiText("""{"language":"en","segments":[{"start":0,"end":1,"text":"hi"}]}""")
        val saved = mutableListOf<String>()
        val t = GeminiTranscriber(client, "gemini-2.5-flash") { saved += it }.transcribeChunk(ShortArray(16_000 * 2), null)
        assertEquals(listOf("hi"), t.pieces.map { it.text })
        assertEquals("/v1beta/models/gemini-2.5-flash:streamGenerateContent", server.takeRequest().url.encodedPath)
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:streamGenerateContent", server.takeRequest().url.encodedPath)
        assertEquals(listOf("gemini-3.5-flash-lite"), saved)
    }

    @Test fun usesChunkSizesFromPlan() {
        val g = GeminiTranscriber(client, "m")
        assertEquals(180, g.chunkTargetSec)
        assertEquals(20, g.chunkWindowSec)
    }
}
