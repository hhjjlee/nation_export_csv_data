package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.enqueueGeminiText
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

    @Test fun usesChunkSizesFromPlan() {
        val g = GeminiTranscriber(client, "m")
        assertEquals(180, g.chunkTargetSec)
        assertEquals(20, g.chunkWindowSec)
    }
}
