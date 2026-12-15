package com.photorenamer.app.ai

import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.GeminiPart
import com.photorenamer.app.net.withRetry

/** Gemini로 제목을 짓는다. 이미지는 요청 안에 직접 넣는다. */
class GeminiNamer(private val client: GeminiClient, private val model: String) : PhotoNamer {
    override suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String>): NamingResult {
        val result = withRetry {
            client.generateJson(
                model = model,
                systemInstruction = NamingPrompt.system(extraInstruction, titleRules),
                parts = listOf(GeminiPart.InlineData(image.mimeType, image.base64), GeminiPart.Text(NamingPrompt.USER_TEXT)),
                jsonSchema = NamingPrompt.SCHEMA,
            )
        }
        return NamingResult(NamingPrompt.parse(result.text), result.usage)
    }
}
