package com.subtitlemaker.app.transcribe

enum class TranscriberId { GEMINI, GROQ, LOCAL }

/** 받아쓴 한 구간. 시간은 [ChunkTranscript]에서는 청크 기준, 합친 뒤에는 영상 기준. */
data class TranscriptPiece(val startMs: Long, val endMs: Long, val text: String)

data class ChunkTranscript(val pieces: List<TranscriptPiece>, val language: String?)

interface Transcriber {
    /** 이 엔진에 맞는 청크 목표 길이(초)와 조용한 지점을 찾는 범위(±초). */
    val chunkTargetSec: Int
    val chunkWindowSec: Int

    /** [pcm]은 16kHz mono 16비트. [languageHint]는 ISO 639-1 코드 또는 null(자동). */
    suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?, onProgress: (Float) -> Unit = {}): ChunkTranscript
}
