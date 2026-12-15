package com.photorenamer.app.ai

import com.photorenamer.app.claude.ClaudeClient
import com.photorenamer.app.net.Http
import com.photorenamer.app.net.withRetry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** Claude로 제목을 짓는다(Messages API, 이미지 입력 + 구조화 출력). */
class ClaudeNamer(
    apiKey: String,
    private val model: String,
    baseUrl: String? = null,
    http: OkHttpClient = Http.client,
) : PhotoNamer {
    private val client = ClaudeClient(apiKey, baseUrl, http)

    override suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String>): NamingResult {
        val content = listOf(
            buildJsonObject {
                put("type", "image")
                putJsonObject("source") {
                    put("type", "base64")
                    put("media_type", mediaType(image.mimeType))
                    put("data", image.base64)
                }
            },
            buildJsonObject {
                put("type", "text")
                put("text", NamingPrompt.USER_TEXT)
            },
        )
        val result = withRetry {
            client.generateJson(model, NamingPrompt.system(extraInstruction, titleRules), content, NamingPrompt.SCHEMA, effort = "low")
        }
        return NamingResult(NamingPrompt.parse(result.text), result.usage)
    }

    private fun mediaType(mime: String) = when (mime) {
        "image/png", "image/gif", "image/webp" -> mime
        else -> "image/jpeg"
    }
}
