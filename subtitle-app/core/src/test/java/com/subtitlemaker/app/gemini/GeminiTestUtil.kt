package com.subtitlemaker.app.gemini

import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** streamGenerateContent?alt=sse 응답을 흉내 낸다. 각 [events]는 data: 한 줄에 담길 JSON이다. */
fun MockWebServer.enqueueGeminiSse(vararg events: String) {
    enqueue(
        MockResponse.Builder()
            .addHeader("Content-Type", "text/event-stream")
            .body(events.joinToString("") { "data: $it\r\n\r\n" })
            .build(),
    )
}

/** 모델이 [text](JSON 문자열)를 한 번에 돌려준 성공 응답. */
fun MockWebServer.enqueueGeminiText(text: String, input: Int = 10, output: Int = 5) =
    enqueueGeminiSse(textEvent(text, finish = "STOP", usage = """{"promptTokenCount":$input,"candidatesTokenCount":$output}"""))

/** SSE 이벤트 하나. [finish]와 [usage]는 마지막 이벤트에만 붙인다. */
fun textEvent(text: String, finish: String? = null, usage: String? = null): String = buildString {
    append("""{"candidates":[{"content":{"role":"model","parts":[{"text":${JsonPrimitive(text)}}]}""")
    if (finish != null) append(""","finishReason":"$finish"""")
    append("}]")
    if (usage != null) append(""","usageMetadata":$usage""")
    append("}")
}
