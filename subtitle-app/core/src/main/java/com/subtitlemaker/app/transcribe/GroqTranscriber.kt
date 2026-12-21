package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.audio.Wav
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.net.Http
import com.subtitlemaker.app.net.executeForBody
import com.subtitlemaker.app.net.withRetry
import com.subtitlemaker.app.usage.Engine
import com.subtitlemaker.app.usage.Usage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** OpenAI 호환 /audio/transcriptions(기본: Groq whisper-large-v3-turbo). */
class GroqTranscriber(
    private val apiKey: String,
    private val baseUrl: HttpUrl,
    private val model: String,
    private val http: OkHttpClient = Http.client,
) : Transcriber {
    override val chunkTargetSec = 600
    override val chunkWindowSec = 30

    override suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?, onProgress: (Float) -> Unit): ChunkTranscript {
        val wav = Wav.wrap(pcm)
        val raw = withRetry {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "chunk.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .addFormDataPart("model", model)
                .addFormDataPart("response_format", "verbose_json")
                .addFormDataPart("timestamp_granularities[]", "segment")
                .apply { if (languageHint != null) addFormDataPart("language", languageHint) }
                .build()
            val url = baseUrl.newBuilder().addPathSegments("audio/transcriptions").build()
            http.executeForBody(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").post(body).build())
        }
        Usage.record(Engine.GROQ, model, audioMs = pcm.size * 1000L / TARGET_RATE)
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }
            .getOrElse { throw ApiError.BadResponse("받아쓰기 결과를 읽지 못했습니다.") }
        val pieces = root["segments"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            fun d(k: String) = o[k]?.jsonPrimitive?.doubleOrNull
            val noSpeech = d("no_speech_prob") ?: 0.0
            val logprob = d("avg_logprob") ?: 0.0
            if (noSpeech > 0.6 && logprob < -1.0) return@mapNotNull null
            val start = d("start") ?: return@mapNotNull null
            val end = d("end") ?: start
            TranscriptPiece((start * 1000).toLong(), (end * 1000).toLong(), o["text"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        return ChunkTranscript(
            TimestampMerger.sanitize(pieces, pcm.size * 1000L / TARGET_RATE),
            LanguageCodes.normalize(root["language"]?.jsonPrimitive?.contentOrNull),
        )
    }
}
