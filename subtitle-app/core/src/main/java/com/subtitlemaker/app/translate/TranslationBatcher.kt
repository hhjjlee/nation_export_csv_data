package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.net.ApiError

object TranslationBatcher {
    /**
     * 아직 번역되지 않은(korean == null) 세그먼트를 [batchSize]줄씩 번역한다.
     * 묶음마다 바로 앞에서 번역된 마지막 [contextLines]줄을 맥락으로 보내고, 결과를 [onBatch]로 넘긴다.
     */
    suspend fun translateAll(
        segments: List<Segment>,
        translator: Translator,
        batchSize: Int = 80,
        contextLines: Int = 5,
        onBatch: suspend (Map<Int, String>, TokenUsage) -> Unit,
    ) {
        val ordered = segments.sortedBy { it.index }
        val known = HashMap<Int, String>()
        ordered.forEach { s -> s.korean?.let { known[s.index] = it } }
        val pending = ordered.filter { it.korean == null && it.source.isNotBlank() }
        for (batch in pending.chunked(batchSize)) {
            val first = batch.first().index
            val context = ordered.asSequence()
                .filter { it.index < first && it.index in known }
                .toList()
                .takeLast(contextLines)
                .map { ContextLine(it.index, it.source, known.getValue(it.index)) }
            val (byId, usage) = translateLines(batch.map { TranslationLine(it.index, it.source) }, context, translator, retryMissing = true)
            known += byId
            onBatch(byId, usage)
        }
    }

    /** 누락된 id는 한 번 다시 요청한다. 차단되면 반으로 나눠 재귀하고, 한 줄짜리가 막히면 건너뛴다. */
    private suspend fun translateLines(
        lines: List<TranslationLine>,
        context: List<ContextLine>,
        translator: Translator,
        retryMissing: Boolean,
    ): Pair<Map<Int, String>, TokenUsage> {
        val result = try {
            translator.translate(lines, context)
        } catch (e: ApiError.Blocked) {
            if (lines.size == 1) return emptyMap<Int, String>() to TokenUsage.ZERO
            val half = lines.size / 2
            val (a, ua) = translateLines(lines.subList(0, half), context, translator, retryMissing)
            val (b, ub) = translateLines(lines.subList(half, lines.size), context, translator, retryMissing)
            return (a + b) to (ua + ub)
        }
        val ids = lines.mapTo(HashSet()) { it.id }
        var got = result.byId.filterKeys { it in ids }
        var usage = result.usage
        val missing = lines.filter { it.id !in got }
        if (missing.isNotEmpty() && retryMissing) {
            val (more, u) = translateLines(missing, context, translator, retryMissing = false)
            got = got + more
            usage += u
        }
        return got to usage
    }
}
