package com.photorenamer.app.claude

import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.net.Http
import com.photorenamer.app.net.executeForBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ClaudeResult(val text: String, val usage: TokenUsage)

/**
 * Claude Messages API에 "JSON 형식으로 답하는" 요청 하나를 보낸다.
 *
 * 공식 Java SDK(anthropic-java 3.18.0)가 보내는 요청과 같은 주소·헤더·본문을 직접 만든다.
 * SDK를 그대로 넣으면 앱이 약 90MB 커져서, 이 앱이 쓰는 요청 하나만 옮겨 왔다.
 */
class ClaudeClient(
    private val apiKey: String,
    baseUrl: String? = null,
    private val http: OkHttpClient = Http.client,
) {
    private val endpoint = (baseUrl ?: "https://api.anthropic.com").trimEnd('/') + "/v1/messages"
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [content]는 사용자 메시지의 내용 블록들(글, 이미지)이다. 답은 [jsonSchema] 모양의 JSON 글로 온다.
     * 안전 분류기가 거절하면 [ApiError.Blocked]를 던진다.
     */
    suspend fun generateJson(
        model: String,
        system: String,
        content: List<JsonObject>,
        jsonSchema: JsonObject,
        effort: String,
    ): ClaudeResult {
        // 거절됐을 때 다른 모델이 이어받게 한다. Haiku 5.5에는 서버 측 fallback이 없다(목록은 400, "default"는 효과 없음).
        val useFallback = !model.startsWith("claude-haiku")
        val body = buildJsonObject {
            put("model", model)
            put("max_tokens", MAX_TOKENS)
            putJsonArray("system") {
                addJsonObject {
                    put("type", "text")
                    put("text", system)
                }
            }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", JsonArray(content))
                }
            }
            putJsonObject("output_config") {
                put("effort", effort)
                putJsonObject("format") {
                    put("type", "json_schema")
                    put("schema", jsonSchema)
                }
            }
            if (useFallback) put("fallbacks", "default")
        }
        val request = Request.Builder()
            .url(endpoint)
            .withKey()
            .header("anthropic-version", API_VERSION)
            .apply { if (useFallback) header("anthropic-beta", FALLBACK_BETA) }
            .post(body.toString().toRequestBody(JSON))
            .build()
        return parse(http.executeForBody(request))
    }

    /**
     * 키를 헤더에 싣는다. 키에 헤더로 보낼 수 없는 글자(줄바꿈 등)가 있으면 인증 오류로 알린다.
     * OkHttp의 오류 글에는 키 값이 들어갈 수 있어 그대로 옮기지 않는다.
     */
    private fun Request.Builder.withKey(): Request.Builder = try {
        header("Authorization", "Bearer $apiKey")
    } catch (e: IllegalArgumentException) {
        throw ApiError.Auth(0)
    }

    private fun parse(raw: String): ClaudeResult {
        val root = try {
            json.parseToJsonElement(raw) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw ApiError.BadResponse("응답이 JSON 객체가 아님")
        if (root.string("stop_reason") == "refusal") throw ApiError.Blocked("refusal")
        val text = (root["content"] as? JsonArray).orEmpty()
            .mapNotNull { block -> (block as? JsonObject)?.takeIf { it.string("type") == "text" }?.string("text") }
            .joinToString("")
        val usage = root["usage"] as? JsonObject
        fun count(key: String) = (usage?.get(key) as? JsonPrimitive)?.longOrNull ?: 0L
        val input = count("input_tokens") + count("cache_creation_input_tokens") + count("cache_read_input_tokens")
        return ClaudeResult(text, TokenUsage(input, count("output_tokens")))
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val API_VERSION = "2026-10-21"
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
        const val MAX_TOKENS = 16000
        val JSON = "application/json".toMediaType()
    }
}
