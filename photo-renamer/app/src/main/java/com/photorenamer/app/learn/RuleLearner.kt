package com.photorenamer.app.learn

import com.photorenamer.app.claude.ClaudeClient
import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.GeminiPart
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.net.Http
import com.photorenamer.app.net.withRetry
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * 사용자가 고친 제목에서 되풀이되는 습관을 찾아 이름 규칙으로 제안한다.
 * 제목 글자만 받는다. 사진은 받지도 보내지도 않는다.
 */
fun interface RuleLearner {
    /** [existingRules]는 이미 저장된 규칙이다. 같은 규칙은 다시 제안하지 않는다. 찾은 것이 없으면 빈 목록. */
    suspend fun learn(corrections: List<TitleCorrection>, existingRules: List<String>): List<String>
}

class GeminiRuleLearner(private val client: GeminiClient, private val model: String) : RuleLearner {
    override suspend fun learn(corrections: List<TitleCorrection>, existingRules: List<String>): List<String> {
        val result = withRetry {
            client.generateJson(
                model = model,
                systemInstruction = RulePrompt.SYSTEM,
                parts = listOf(GeminiPart.Text(RulePrompt.user(corrections, existingRules))),
                jsonSchema = RulePrompt.SCHEMA,
            )
        }
        return RulePrompt.parse(result.text, existingRules)
    }
}

class ClaudeRuleLearner(
    apiKey: String,
    private val model: String,
    baseUrl: String? = null,
    http: OkHttpClient = Http.client,
) : RuleLearner {
    private val client = ClaudeClient(apiKey, baseUrl, http)

    override suspend fun learn(corrections: List<TitleCorrection>, existingRules: List<String>): List<String> {
        val content = listOf(
            buildJsonObject {
                put("type", "text")
                put("text", RulePrompt.user(corrections, existingRules))
            },
        )
        // 무엇이 습관이고 무엇이 한 장만의 내용인지 가려야 해서, 제목 짓기(low)보다 한 단계 더 생각하게 한다.
        val result = withRetry { client.generateJson(model, RulePrompt.SYSTEM, content, RulePrompt.SCHEMA, effort = "medium") }
        return RulePrompt.parse(result.text, existingRules)
    }
}

fun createRuleLearner(engine: Engine, apiKey: String, model: String): RuleLearner = when (engine) {
    Engine.GEMINI -> GeminiRuleLearner(GeminiClient(apiKey), model)
    Engine.CLAUDE -> ClaudeRuleLearner(apiKey, model)
}

/** 요청할 때의 설정(엔진·모델·키)을 읽어, 제목을 짓는 것과 같은 엔진으로 보낸다. */
class SettingsRuleLearner(
    private val settings: SettingsRepository,
    private val create: (engine: Engine, apiKey: String, model: String) -> RuleLearner = ::createRuleLearner,
) : RuleLearner {
    override suspend fun learn(corrections: List<TitleCorrection>, existingRules: List<String>): List<String> {
        val s = settings.settings.first()
        val model = when (s.engine) {
            Engine.GEMINI -> s.geminiModel
            Engine.CLAUDE -> s.claudeModel
        }
        val key = settings.apiKey(s.engine.keyType) ?: throw ApiError.Auth(0)
        return create(s.engine, key, model).learn(corrections, existingRules)
    }
}
