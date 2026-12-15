package com.photorenamer.app.ai

import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun createNamer(engine: Engine, apiKey: String, model: String): PhotoNamer = when (engine) {
    Engine.GEMINI -> GeminiNamer(GeminiClient(apiKey), model)
    Engine.CLAUDE -> ClaudeNamer(apiKey, model)
}

/**
 * 요청할 때마다 지금 설정(엔진·모델·키)을 읽어 그 엔진으로 보낸다.
 * 미리보기 도중 설정에서 키를 고치면 다시 시도할 때 바로 반영된다. 설정이 그대로면 같은 엔진 객체를 다시 쓴다.
 */
class SettingsNamer(
    private val settings: SettingsRepository,
    private val create: (engine: Engine, apiKey: String, model: String) -> PhotoNamer = ::createNamer,
) : PhotoNamer {
    private val lock = Mutex()
    private var cached: Pair<Triple<Engine, String, String>, PhotoNamer>? = null

    override suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String>): NamingResult =
        current().suggest(image, extraInstruction, titleRules)

    private suspend fun current(): PhotoNamer {
        val s = settings.settings.first()
        val model = when (s.engine) {
            Engine.GEMINI -> s.geminiModel
            Engine.CLAUDE -> s.claudeModel
        }
        // 키가 없는 것도 "키를 확인해 달라"는 같은 안내로 이어지게 한다.
        val key = settings.apiKey(s.engine.keyType) ?: throw ApiError.Auth(0)
        val id = Triple(s.engine, key, model)
        return lock.withLock {
            cached?.takeIf { it.first == id }?.second ?: create(s.engine, key, model).also { cached = id to it }
        }
    }
}
