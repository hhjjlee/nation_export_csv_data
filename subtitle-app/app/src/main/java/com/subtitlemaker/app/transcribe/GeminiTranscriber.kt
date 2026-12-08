package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.audio.Wav
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.GeminiPart
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.net.withRetry
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class GeminiTranscriber(private val client: GeminiClient, private val model: String) : Transcriber {
    override val chunkTargetSec = 180
    override val chunkWindowSec = 20

    override suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?): ChunkTranscript {
        val durationMs = pcm.size * 1000L / TARGET_RATE
        val audio = Base64.getEncoder().encodeToString(Wav.wrap(pcm))
        val prompt = buildString {
            append(PROMPT.replace("{DURATION}", formatSeconds(pcm.size.toDouble() / TARGET_RATE)))
            if (languageHint != null) append("\nThe spoken language is ").append(languageHint).append('.')
        }
        val result = withRetry {
            client.generateJson(model, prompt, listOf(GeminiPart.InlineData("audio/wav", audio)), SCHEMA)
        }
        val root = runCatching { Json.parseToJsonElement(result.text).jsonObject }
            .getOrElse { throw ApiError.BadResponse("받아쓰기 결과를 읽지 못했습니다.") }
        val pieces = root["segments"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val start = seconds(o["start"]) ?: return@mapNotNull null
            val end = seconds(o["end"]) ?: start
            TranscriptPiece((start * 1000).toLong(), (end * 1000).toLong(), o["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        return ChunkTranscript(
            TimestampMerger.sanitize(pieces, durationMs),
            LanguageCodes.normalize(root["language"]?.jsonPrimitive?.contentOrNull),
        )
    }

    /** 숫자(초) 또는 "MM:SS(.s)"/"HH:MM:SS" 문자열을 초로 바꾼다. */
    private fun seconds(el: JsonElement?): Double? {
        val p = el as? JsonPrimitive ?: return null
        p.doubleOrNull?.let { return it }
        val parts = p.contentOrNull?.split(':')?.map { it.trim().toDoubleOrNull() ?: return null } ?: return null
        return parts.fold(0.0) { acc, v -> acc * 60 + v }
    }

    private fun formatSeconds(s: Double): String =
        if (s % 1.0 == 0.0) s.toLong().toString() else String.format(Locale.US, "%.1f", s)

    companion object {
        const val PROMPT = """Transcribe the speech in this audio clip verbatim, in the original spoken language. Do not translate.
The clip is {DURATION} seconds long. Split the transcript into subtitle segments of one sentence or at most about 7 seconds each.
For each segment give "start" and "end" in seconds (decimals allowed) measured from the beginning of this clip, and the "text".
Skip silence, instrumental music and non-speech sounds. If there is no speech, return an empty "segments" list.
Return "language" as the ISO 639-1 code of the main spoken language."""

        val SCHEMA: JsonObject = Json.parseToJsonElement(
            """{"type":"object","properties":{"language":{"type":"string"},"segments":{"type":"array","items":{"type":"object","properties":{"start":{"type":"number"},"end":{"type":"number"},"text":{"type":"string"}},"required":["start","end","text"]}}},"required":["language","segments"]}""",
        ).jsonObject
    }
}
