package com.photorenamer.app.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicInvalidDataException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.net.httpError
import com.photorenamer.app.net.withRetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Claude로 제목을 짓는다(beta Messages API, 이미지 입력 + 구조화 출력). 재시도는 [withRetry]가 맡으므로 SDK 재시도는 끈다. */
class ClaudeNamer(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String? = null,
) : PhotoNamer {
    private val client: AnthropicClient by lazy {
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .maxRetries(0)
            .apply { if (baseUrl != null) baseUrl(baseUrl.trimEnd('/')) }
            .build()
    }

    override suspend fun suggest(image: EncodedImage, extraInstruction: String): NamingResult {
        val params = params(image, extraInstruction)
        val message = withRetry { call(params) }
        if (message.stopReason().orElse(null) == BetaStopReason.REFUSAL) throw ApiError.Blocked("refusal")
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        val u = message.usage()
        val input = u.inputTokens() + (u.cacheCreationInputTokens().orElse(null) ?: 0L) + (u.cacheReadInputTokens().orElse(null) ?: 0L)
        return NamingResult(NamingPrompt.parse(text), TokenUsage(input, u.outputTokens()))
    }

    private fun params(image: EncodedImage, extraInstruction: String): MessageCreateParams {
        val schema = BetaJsonOutputFormat.Schema.builder()
            .putAllAdditionalProperties(NamingPrompt.SCHEMA.mapValues { JsonValue.from(it.value.toPlain()) })
            .build()
        val source = BetaBase64ImageSource.builder()
            .mediaType(mediaType(image.mimeType))
            .data(image.base64)
            .build()
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .systemOfBetaTextBlockParams(listOf(BetaTextBlockParam.builder().text(NamingPrompt.system(extraInstruction)).build()))
            .addUserMessageOfContentBlockParams(
                listOf(BetaContentBlockParam.ofImage(source), BetaContentBlockParam.ofText(NamingPrompt.USER_TEXT)),
            )
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.LOW)
                    .format(BetaJsonOutputFormat.builder().schema(schema).build())
                    .build(),
            )
        // 안전 분류기가 사진 처리를 거절했을 때 다른 모델이 이어받게 한다.
        // Haiku 5.5에는 서버 측 fallback이 없다(목록은 400, "default"는 효과 없음).
        if (!model.startsWith("claude-haiku")) {
            builder.fallbacksDefault().addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        }
        return builder.build()
    }

    private fun mediaType(mime: String) = when (mime) {
        "image/png" -> BetaBase64ImageSource.MediaType.IMAGE_PNG
        "image/gif" -> BetaBase64ImageSource.MediaType.IMAGE_GIF
        "image/webp" -> BetaBase64ImageSource.MediaType.IMAGE_WEBP
        else -> BetaBase64ImageSource.MediaType.IMAGE_JPEG
    }

    private suspend fun call(params: MessageCreateParams): BetaMessage = runInterruptible(Dispatchers.IO) {
        try {
            client.beta().messages().create(params)
        } catch (e: AnthropicServiceException) {
            throw httpError(e.statusCode(), e.headers().values("retry-after").firstOrNull(), e.message.orEmpty())
        } catch (e: AnthropicIoException) {
            throw ApiError.Network(e)
        } catch (e: AnthropicInvalidDataException) {
            throw ApiError.BadResponse(e.message.orEmpty())
        }
    }

    private fun JsonElement.toPlain(): Any? = when (this) {
        is JsonObject -> mapValues { it.value.toPlain() }
        is JsonArray -> map { it.toPlain() }
        JsonNull -> null
        is JsonPrimitive -> if (isString) content else booleanOrNull ?: longOrNull ?: doubleOrNull
    }
}
