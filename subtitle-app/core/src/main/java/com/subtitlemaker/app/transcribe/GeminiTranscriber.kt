package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.audio.Wav
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.GeminiModelChooser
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

class GeminiTranscriber(
    private val client: GeminiClient,
    model: String,
    onModelReplaced: suspend (String) -> Unit = {},
) : Transcriber {
    private val chooser = GeminiModelChooser(model, listModels = { client.listModels().map { it.id } }) { _, new -> onModelReplaced(new) }
    override val chunkTargetSec = 180
    override val chunkWindowSec = 20

    override suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?, onProgress: (Float) -> Unit): ChunkTranscript {
        val durationMs = pcm.size * 1000L / TARGET_RATE
        val durationSec = pcm.size.toDouble() / TARGET_RATE
        val audio = Base64.getEncoder().encodeToString(Wav.wrap(pcm))
        val prompt = buildString {
            append(PROMPT.replace("{DURATION}", formatSeconds(durationSec)))
            if (languageHint != null) append("\nThe spoken language is ").append(languageHint).append('.')
        }
        var reported = 0f
        val result = chooser.run { model -> withRetry {
            client.generateJson(model, prompt, listOf(GeminiPart.InlineData("audio/wav", audio)), SCHEMA) { partial ->
                // 지금까지 받은 마지막 "end"(초)를 청크 길이로 나눠 진행률로 쓴다. 늘어날 때만 알린다.
                val end = LAST_END.findAll(partial).lastOrNull()?.groupValues?.get(1)?.let(::secondsOf) ?: return@generateJson
                val p = (end / durationSec).coerceIn(0.0, 1.0).toFloat()
                if (p > reported) {
                    reported = p
                    onProgress(p)
                }
            }
        } }
        val (language, raw) = parse(result.text)
        val pieces = raw.mapNotNull { o ->
            val start = seconds(o["start"]) ?: return@mapNotNull null
            val end = seconds(o["end"]) ?: start
            TranscriptPiece((start * 1000).toLong(), (end * 1000).toLong(), o["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        return ChunkTranscript(
            TimestampMerger.sanitize(collapseRepeats(pieces), durationMs),
            LanguageCodes.normalize(language),
        )
    }

    /** 온전한 JSON이면 그대로, 출력 상한 등으로 잘렸으면 끝까지 온전한 segment 객체만 살린다. */
    private fun parse(text: String): Pair<String?, List<JsonObject>> {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (root != null) {
            return root["language"]?.jsonPrimitive?.contentOrNull to
                root["segments"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        }
        val salvaged = SEGMENT_OBJECT.findAll(text).mapNotNull { m ->
            runCatching { Json.parseToJsonElement(m.value).jsonObject }.getOrNull()?.takeIf { "text" in it }
        }.toList()
        if (salvaged.isEmpty()) throw ApiError.BadResponse("받아쓰기 결과를 읽지 못했습니다.")
        return LANGUAGE.find(text)?.groupValues?.get(1) to salvaged
    }

    /** 같은 문장이 연달아 나오면(모델이 반복 루프에 빠진 경우) [maxRun]줄까지만 남긴다. */
    private fun collapseRepeats(pieces: List<TranscriptPiece>, maxRun: Int = 2): List<TranscriptPiece> {
        val out = ArrayList<TranscriptPiece>(pieces.size)
        var run = 0
        for (p in pieces) {
            val same = out.isNotEmpty() && out.last().text.trim() == p.text.trim()
            run = if (same) run + 1 else 1
            if (run <= maxRun) out += p
        }
        return out
    }

    /** 숫자(초) 또는 "MM:SS(.s)"/"HH:MM:SS" 문자열을 초로 바꾼다. */
    private fun seconds(el: JsonElement?): Double? {
        val p = el as? JsonPrimitive ?: return null
        return p.doubleOrNull ?: p.contentOrNull?.let(::secondsOf)
    }

    private fun secondsOf(s: String): Double? {
        val parts = s.split(':').map { it.trim().toDoubleOrNull() ?: return null }
        return parts.fold(0.0) { acc, v -> acc * 60 + v }
    }

    private fun formatSeconds(s: Double): String =
        if (s % 1.0 == 0.0) s.toLong().toString() else String.format(Locale.US, "%.1f", s)

    companion object {
        private val LAST_END = Regex(""""end"\s*:\s*"?([0-9][0-9:.]*)""")
        private val SEGMENT_OBJECT = Regex("""\{[^{}]*\}""")
        private val LANGUAGE = Regex(""""language"\s*:\s*"([^"]*)"""")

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
