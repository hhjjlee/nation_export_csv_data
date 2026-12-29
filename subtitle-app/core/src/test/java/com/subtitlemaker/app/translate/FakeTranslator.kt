package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.net.ApiError

/** 스크립트된 응답을 돌려주고 호출을 기록한다. responses가 없거나 다 쓰면 모든 줄을 "ko{id}"로 번역한다. */
class FakeTranslator(
    private val responses: List<Map<Int, String>>? = null,
    private val blockWhenContains: Int? = null,
) : Translator {
    val calls = mutableListOf<List<TranslationLine>>()
    val contexts = mutableListOf<List<ContextLine>>()

    override suspend fun translate(lines: List<TranslationLine>, context: List<ContextLine>): TranslationResult {
        calls += lines
        contexts += context
        if (blockWhenContains != null && lines.any { it.id == blockWhenContains }) throw ApiError.Blocked("test")
        val byId = responses?.getOrNull(calls.size - 1) ?: lines.associate { it.id to "ko${it.id}" }
        return TranslationResult(byId, TokenUsage(1, 1))
    }
}

fun segs(n: Int, translated: Set<Int> = emptySet()): List<Segment> =
    List(n) { Segment(it, it * 1000L, it * 1000L + 900, "s$it", if (it in translated) "k$it" else null) }
