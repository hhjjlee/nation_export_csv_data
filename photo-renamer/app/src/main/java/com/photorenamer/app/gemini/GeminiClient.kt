package com.photorenamer.app.gemini

import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.net.Http
import com.photorenamer.app.net.executeForBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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

    suspend fun generateJson(
        model: String,
        systemInstruction: String,
        parts: List<GeminiPart>,
        jsonSchema: JsonObject,
    ): GeminiResult {
        val body = buildJsonObject {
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
            }
        }
        val url = baseUrl.newBuilder().addPathSegment("v1beta").addPathSegment("models")
            .addPathSegment("$model:generateContent").build()
        val request = Request.Builder().url(url)
            .withKey()
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        return parseGenerate(http.executeForBody(request))
    }

    /**
     * 키를 헤더에 싣는다. 키에 헤더로 보낼 수 없는 글자(줄바꿈 등)가 있으면 인증 오류로 알린다.
     * OkHttp의 오류 글에는 키 값이 들어가므로 그대로 옮기지 않는다.
     */
    private fun Request.Builder.withKey(): Request.Builder = try {
        header("x-goog-api-key", apiKey)
    } catch (e: IllegalArgumentException) {
        throw ApiError.Auth(0)
    }

    private fun parseGenerate(raw: String): GeminiResult {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }
            .getOrElse { throw ApiError.BadResponse("JSON 파싱 실패") }
        root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull?.let {
            throw ApiError.Blocked(it)
        }
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
        val finish = candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull
        if (finish in BLOCK_REASONS) throw ApiError.Blocked(finish!!)
        val text = candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.map { it.jsonObject }
            ?.filter { it["thought"]?.jsonPrimitive?.booleanOrNull != true }
            ?.mapNotNull { it["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")
            .orEmpty()
        if (text.isBlank()) throw ApiError.Blocked(finish ?: "EMPTY")
        val usage = root["usageMetadata"]?.jsonObject
        fun n(key: String) = usage?.get(key)?.jsonPrimitive?.longOrNull ?: 0L
        return GeminiResult(text, TokenUsage(n("promptTokenCount"), n("candidatesTokenCount") + n("thoughtsTokenCount")))
    }

    suspend fun listModels(): List<GeminiModelInfo> {
        val result = mutableListOf<GeminiModelInfo>()
        var pageToken: String? = null
        do {
            val url = baseUrl.newBuilder().addPathSegment("v1beta").addPathSegment("models")
                .addQueryParameter("pageSize", "1000")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val raw = http.executeForBody(Request.Builder().url(url).withKey().get().build())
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

    private companion object {
        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        val BLOCK_REASONS = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")
    }
}
