package com.subtitlemaker.app.data

enum class Stage { QUEUED, COPYING, EXTRACTING, TRANSCRIBING, TRANSLATING, DONE, FAILED, CANCELLED }

enum class ErrorKind { AUTH, MISSING_KEY, QUOTA, NETWORK, NO_AUDIO, STORAGE, MODEL_MISSING, MODEL_UNAVAILABLE, BROKEN_VIDEO, BILLING, SOURCE_MISSING, UNKNOWN }

/** 자막 만들기 작업 하나. 단계별로 끝난 결과는 DB에 남아 있어 앱이 꺼져도 이어서 할 수 있다. */
data class Job(
    val id: Long,
    val displayName: String,
    val sourceUri: String,
    val videoPath: String?,
    val durationMs: Long,
    val stage: Stage,
    val progress: Float,
    val errorKind: ErrorKind?,
    val errorMessage: String?,
    val language: String?,
    val chunkCount: Int,
    val chunksDone: Int,
    val chunkLanguages: List<String>,
    val inputTokens: Long,
    val outputTokens: Long,
    val createdAt: Long,
)
