package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.net.ApiError
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GroqTranscriberTest {
    private val server = MockWebServer()
    private lateinit var groq: GroqTranscriber

    @Before fun setUp() {
        server.start()
        groq = GroqTranscriber("gsk_test", server.url("/openai/v1/"), "whisper-large-v3-turbo")
    }

    @After fun tearDown() = server.close()

    @Test fun dropsHallucinatedSilence_andNormalizesLanguage() = runTest {
        server.enqueue(
            MockResponse.Builder().body(
                """{"language":"english","segments":[{"start":0.0,"end":2.0,"text":" Hello","no_speech_prob":0.1,"avg_logprob":-0.2},{"start":2.0,"end":5.0,"text":" Thank you for watching","no_speech_prob":0.9,"avg_logprob":-1.4}]}""",
            ).build(),
        )
        val t = groq.transcribeChunk(ShortArray(16_000 * 6), null)
        assertEquals(listOf(TranscriptPiece(0, 2000, "Hello")), t.pieces)
        assertEquals("en", t.language)
        val req = server.takeRequest()
        assertEquals("/openai/v1/audio/transcriptions", req.url.encodedPath)
        assertEquals("Bearer gsk_test", req.headers["Authorization"])
        val body = req.body!!.utf8()
        assertTrue(body.contains("verbose_json"))
        assertTrue(body.contains("whisper-large-v3-turbo"))
        assertTrue(body.contains("timestamp_granularities[]"))
    }

    @Test fun groq401_throwsAuth_withoutRetry() {
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":{"message":"Invalid API Key"}}""").build())
        assertThrows(ApiError.Auth::class.java) { runBlocking { groq.transcribeChunk(ShortArray(16_000), null) } }
        assertEquals(1, server.requestCount)
    }

    @Test fun languageHint_sent() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"language":"japanese","segments":[]}""").build())
        groq.transcribeChunk(ShortArray(16_000), "ja")
        assertTrue(server.takeRequest().body!!.utf8().contains("name=\"language\"\r\n\r\nja"))
    }
}
