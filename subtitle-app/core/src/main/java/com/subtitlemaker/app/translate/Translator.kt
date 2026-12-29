package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.TokenUsage

enum class TranslatorId { GEMINI, CLAUDE }

data class TranslationLine(val id: Int, val text: String)

/** 앞서 번역된 줄. 말투·이름을 맞추기 위한 참고용이며 번역 대상이 아니다. */
data class ContextLine(val id: Int, val source: String, val ko: String)

data class TranslationResult(val byId: Map<Int, String>, val usage: TokenUsage)

interface Translator {
    suspend fun translate(lines: List<TranslationLine>, context: List<ContextLine>): TranslationResult
}
