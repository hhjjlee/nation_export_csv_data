package com.subtitlemaker.app.transcribe

/** 엔진이 돌려준 타임스탬프를 자막으로 쓸 수 있게 바로잡는다. */
object TimestampMerger {
    private const val MIN_FALLBACK_MS = 1500L

    fun sanitize(pieces: List<TranscriptPiece>, chunkDurationMs: Long): List<TranscriptPiece> {
        val cleaned = pieces.mapNotNull { p ->
            val text = p.text.trim()
            if (text.isEmpty()) return@mapNotNull null
            val start = p.startMs.coerceIn(0, chunkDurationMs)
            var end = p.endMs.coerceIn(0, chunkDurationMs)
            if (end <= start) end = minOf(start + MIN_FALLBACK_MS, chunkDurationMs)
            if (end <= start) null else TranscriptPiece(start, end, text)
        }.sortedBy { it.startMs }

        val result = ArrayList<TranscriptPiece>(cleaned.size)
        for (i in cleaned.indices) {
            val p = cleaned[i]
            val next = cleaned.getOrNull(i + 1)
            val end = if (next != null && p.endMs > next.startMs) next.startMs else p.endMs
            if (end > p.startMs) result += p.copy(endMs = end)
        }
        return result
    }

    fun offset(pieces: List<TranscriptPiece>, chunkStartMs: Long): List<TranscriptPiece> =
        pieces.map { it.copy(startMs = it.startMs + chunkStartMs, endMs = it.endMs + chunkStartMs) }
}
