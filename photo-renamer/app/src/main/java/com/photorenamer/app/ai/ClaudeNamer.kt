package com.photorenamer.app.ai

import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.net.Http
import com.photorenamer.app.net.executeForBody
import com.photorenamer.app.net.withRetry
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

/**
 * Claude로 제목을 짓는다(Messages API, 이미지 입력 + 구조화 출력).
 *
 * 공식 Java SDK(anthropic-java 3.18.0)가 보내는 요청과 같은 주소·헤더·본문을 직접 만든다.
 * SDK를 그대로 넣으면 앱이 약 90MB 커져서, 이 앱이 쓰는 요청 하나만 옮겨 왔다.
 */
class ClaudeNamer(
    private val apiKey: String,
    private val model: String,
    baseUrl: String? = null,
    private val http: OkHttpClient = Http.client,
) : PhotoNamer {
    private val endpoint = (baseUrl ?: "https://api.anthropic.com").trimEnd('/') + "/v1/messages"
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 안전 분류기가 사진 처리를 거절했을 때 다른 모델이 이어받게 한다.
     * Haiku 5.5에는 서버 측 fallback이 없다(목록은 400, "default"는 효과 없음).
     */
    private val useFallback = !model.startsWith("claude-haiku")

    override suspend fun suggest(image: EncodedImage, extraInstruction: String): NamingResult {
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("anthropic-version", API_VERSION)
            .apply { if (useFallback) header("anthropic-beta", FALLBACK_BETA) }
            .post(body(image, extraInstruction).toString().toRequestBody(JSON))
            .build()
        val raw = withRetry { http.executeForBody(request) }
        return parse(raw)
    }

    private fun body(image: EncodedImage, extraInstruction: String): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", MAX_TOKENS)
        putJsonArray("system") {
            addJsonObject {
                put("type", "text")
                put("text", NamingPrompt.system(extraInstruction))
            }
        }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "image")
                        putJsonObject("source") {
                            put("type", "base64")
                            put("media_type", mediaType(image.mimeType))
                            put("data", image.base64)
                        }
                    }
                    addJsonObject {
                        put("type", "text")
                        put("text", NamingPrompt.USER_TEXT)
                    }
                }
            }
        }
        putJsonObject("output_config") {
            put("effort", "low")
            putJsonObject("format") {
                put("type", "json_schema")
                put("schema", NamingPrompt.SCHEMA)
            }
        }
        if (useFallback) put("fallbacks", "default")
    }

    private fun mediaType(mime: String) = when (mime) {
        "image/png", "image/gif", "image/webp" -> mime
        else -> "image/jpeg"
    }

    private fun parse(raw: String): NamingResult {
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
        return NamingResult(NamingPrompt.parse(text), TokenUsage(input, count("output_tokens")))
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val API_VERSION = "2026-10-21"
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
        const val MAX_TOKENS = 16000
        val JSON = "application/json".toMediaType()
    }
}
