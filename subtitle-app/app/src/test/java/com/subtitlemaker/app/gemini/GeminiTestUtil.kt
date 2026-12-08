package com.subtitlemaker.app.gemini

import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** Gemini generateContent 성공 응답을 흉내 낸다. [text]는 모델이 돌려준 JSON 문자열. */
fun MockWebServer.enqueueGeminiText(text: String, input: Int = 10, output: Int = 5) {
    enqueue(
        MockResponse.Builder()
            .addHeader("Content-Type", "application/json")
            .body("""{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(text)}}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":$input,"candidatesTokenCount":$output}}""")
            .build(),
    )
}
