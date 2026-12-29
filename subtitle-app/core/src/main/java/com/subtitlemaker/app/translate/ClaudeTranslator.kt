package com.subtitlemaker.app.translate

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicInvalidDataException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.usage.Engine
import com.subtitlemaker.app.usage.Usage
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.net.httpError
import com.subtitlemaker.app.net.withRetry
import com.subtitlemaker.app.rules.TranslationRules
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

/** Claude 번역기(beta Messages API). 재시도는 [withRetry]가 맡으므로 SDK 재시도는 끈다. */
class ClaudeTranslator(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String? = null,
    rules: TranslationRules = TranslationRules(),
) : Translator {
    private val system = TranslationPrompt.system(rules)

    private val client: AnthropicClient by lazy {
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .maxRetries(0)
            .apply { if (baseUrl != null) baseUrl(baseUrl.trimEnd('/')) }
            .build()
    }

    override suspend fun translate(lines: List<TranslationLine>, context: List<ContextLine>): TranslationResult {
        val params = params(lines, context)
        val message = withRetry { call(params) }
        if (message.stopReason().orElse(null) == BetaStopReason.REFUSAL) throw ApiError.Blocked("refusal")
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        val u = message.usage()
        val input = u.inputTokens() + (u.cacheCreationInputTokens().orElse(null) ?: 0L) + (u.cacheReadInputTokens().orElse(null) ?: 0L)
        Usage.record(Engine.CLAUDE, model, input = input, output = u.outputTokens())
        return TranslationResult(TranslationPrompt.parse(text, lines.mapTo(HashSet()) { it.id }), TokenUsage(input, u.outputTokens()))
    }

    private fun params(lines: List<TranslationLine>, context: List<ContextLine>): MessageCreateParams {
        val schema = BetaJsonOutputFormat.Schema.builder()
            .putAllAdditionalProperties(TranslationPrompt.SCHEMA.mapValues { JsonValue.from(it.value.toPlain()) })
            .build()
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .systemOfBetaTextBlockParams(
                listOf(
                    BetaTextBlockParam.builder()
                        .text(system)
                        .cacheControl(BetaCacheControlEphemeral.builder().build())
                        .build(),
                ),
            )
            .addUserMessage(TranslationPrompt.userMessage(lines, context))
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.LOW)
                    .format(BetaJsonOutputFormat.builder().schema(schema).build())
                    .build(),
            )
        // Haiku 5.5에는 서버 측 fallback이 없다(목록은 400, "default"는 효과 없음).
        if (!model.startsWith("claude-haiku")) {
            builder.fallbacksDefault().addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        }
        return builder.build()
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
