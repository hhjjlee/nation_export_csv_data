package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.usage.Engine
import com.subtitlemaker.app.usage.Purpose
import com.subtitlemaker.app.usage.Usage
import com.subtitlemaker.app.usage.UsageRecord
import com.subtitlemaker.app.usage.UsageTag
import kotlinx.coroutines.currentCoroutineContext
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.net.Http
import com.subtitlemaker.app.net.executeForBody
import com.subtitlemaker.app.net.httpError
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Gemini Developer API(v1beta) REST 클라이언트. */
class GeminiClient(
    private val apiKey: String,
    private val http: OkHttpClient = Http.client,
    private val baseUrl: HttpUrl = "https://generativelanguage.googleapis.com/".toHttpUrl(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 응답을 스트리밍(SSE)으로 받는다. 긴 오디오도 바이트가 계속 들어오므로 읽기 시간 초과에 걸리지 않고,
     * 받은 만큼의 텍스트를 [onText]로 알려 진행률을 보여 줄 수 있다.
     * 생각(thinking)은 낮게 두고 출력에 상한을 둔다. 상한에 걸리면 [GeminiResult.truncated]가 true다.
     */
    suspend fun generateJson(
        model: String,
        systemInstruction: String,
        parts: List<GeminiPart>,
        jsonSchema: JsonObject,
        onText: (String) -> Unit = {},
    ): GeminiResult {
        val thinking = thinkingConfigFor(model)
        return try {
            stream(model, requestBody(systemInstruction, parts, jsonSchema, thinking), onText)
        } catch (e: ApiError.BadResponse) {
            // 생각 설정을 모르는 모델이면 400이 온다: 생각 설정 없이 한 번 더 보낸다.
            if (thinking == null || !e.detail.contains("thinking", ignoreCase = true)) throw e
            stream(model, requestBody(systemInstruction, parts, jsonSchema, null), onText)
        }
    }

    private fun requestBody(systemInstruction: String, parts: List<GeminiPart>, jsonSchema: JsonObject, thinking: JsonObject?) =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", systemInstruction) } }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        parts.forEach { p ->
                            addJsonObject {
                                when (p) {
                                    is GeminiPart.Text -> put("text", p.text)
                                    is GeminiPart.InlineData -> putJsonObject("inlineData") {
                                        put("mimeType", p.mimeType)
                                        put("data", p.base64)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseJsonSchema", jsonSchema)
                put("maxOutputTokens", MAX_OUTPUT_TOKENS)
                if (thinking != null) put("thinkingConfig", thinking)
            }
        }

    private suspend fun stream(model: String, body: JsonObject, onText: (String) -> Unit): GeminiResult {
        val tag = currentCoroutineContext()[UsageTag]
        return runInterruptible(Dispatchers.IO) {
            val url = baseUrl.newBuilder().addPathSegment("v1beta").addPathSegment("models")
                .addPathSegment("$model:streamGenerateContent").addQueryParameter("alt", "sse").build()
            val request = Request.Builder().url(url)
                .header("x-goog-api-key", apiKey)
                .post(body.toString().toRequestBody(JSON_TYPE))
                .build()
            try {
                http.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) throw httpError(resp.code, resp.header("Retry-After"), resp.body.string())
                    val acc = StreamAccumulator()
                    val source = resp.body.source()
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.substring(5).trim()
                        if (payload.isEmpty()) continue
                        if (acc.add(payload)) onText(acc.text.toString())
                    }
                    // 막힌 응답도 요금은 든다: 결과를 보기 전에 센다.
                    val u = acc.usage
                    Usage.record(UsageRecord(System.currentTimeMillis(), Engine.GEMINI, model, tag?.purpose ?: Purpose.TRANSCRIBE, u.input, u.output, 0, tag?.jobId))
                    acc.result()
                }
            } catch (e: ApiError) {
                throw e
            } catch (e: IOException) {
                throw ApiError.Network(e)
            }
        }
    }

    /** SSE 이벤트(각각 GenerateContentResponse 조각)를 모은다. */
    private inner class StreamAccumulator {
        val text = StringBuilder()
        private var finish: String? = null
        var usage = TokenUsage.ZERO
            private set

        /** 이벤트 하나를 반영한다. 텍스트가 늘었으면 true. */
        fun add(payload: String): Boolean {
            val root = runCatching { json.parseToJsonElement(payload).jsonObject }
                .getOrElse { throw ApiError.BadResponse("JSON 파싱 실패") }
            root["error"]?.jsonObject?.let { err ->
                throw httpError(err["code"]?.jsonPrimitive?.intOrNull ?: 500, null, payload)
            }
            root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull?.let {
                throw ApiError.Blocked(it)
            }
            val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull?.let { finish = it }
            val before = text.length
            candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?.map { it.jsonObject }
                ?.filter { it["thought"]?.jsonPrimitive?.booleanOrNull != true }
                ?.forEach { part -> part["text"]?.jsonPrimitive?.contentOrNull?.let { text.append(it) } }
            root["usageMetadata"]?.jsonObject?.let { u ->
                fun n(key: String) = u[key]?.jsonPrimitive?.longOrNull ?: 0L
                usage = TokenUsage(n("promptTokenCount"), n("candidatesTokenCount") + n("thoughtsTokenCount"))
            }
            return text.length > before
        }

        fun result(): GeminiResult {
            val f = finish
            if (f in BLOCK_REASONS) throw ApiError.Blocked(f!!)
            if (text.isBlank()) throw ApiError.Blocked(f ?: "EMPTY")
            return GeminiResult(text.toString(), usage, truncated = f == "MAX_TOKENS")
        }
    }

    suspend fun listModels(): List<GeminiModelInfo> {
        val result = mutableListOf<GeminiModelInfo>()
        var pageToken: String? = null
        do {
            val url = baseUrl.newBuilder().addPathSegment("v1beta").addPathSegment("models")
                .addQueryParameter("pageSize", "1000")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val raw = http.executeForBody(Request.Builder().url(url).header("x-goog-api-key", apiKey).get().build())
            val root = json.parseToJsonElement(raw).jsonObject
            root["models"]?.jsonArray?.forEach { m ->
                val o = m.jsonObject
                val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val methods = o["supportedGenerationMethods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                if (name.startsWith("models/gemini") && "generateContent" in methods) {
                    val id = name.removePrefix("models/")
                    result += GeminiModelInfo(id, o["displayName"]?.jsonPrimitive?.contentOrNull ?: id)
                }
            }
            pageToken = root["nextPageToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
        } while (pageToken != null)
        return result
    }

    internal companion object {
        /** 3분 남짓한 청크의 자막 JSON은 수천 토큰이면 된다. 반복 루프에 빠져도 여기서 멈춘다. */
        const val MAX_OUTPUT_TOKENS = 16384

        /**
         * 모델별 생각 설정. Gemini 3 이후(와 -latest 별칭)는 thinkingLevel "low", 2.5 Flash 계열은 thinkingBudget 0.
         * 2.5 Pro는 생각을 끌 수 없고 2.0 이하는 생각 기능이 없어 보내지 않는다.
         */
        fun thinkingConfigFor(model: String): JsonObject? {
            val m = model.lowercase()
            return when {
                m.startsWith("gemini-2.5-pro") -> null
                m.startsWith("gemini-2.5") -> buildJsonObject { put("thinkingBudget", 0) }
                m.startsWith("gemini-2") || m.startsWith("gemini-1") -> null
                else -> buildJsonObject { put("thinkingLevel", "low") }
            }
        }

        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        val BLOCK_REASONS = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")
    }
}
