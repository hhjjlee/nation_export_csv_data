package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.transcribe.Transcriber
import com.subtitlemaker.app.translate.Translator

/** 파이프라인이 쓰는 바깥 세계(파일·설정·엔진). 테스트에서는 가짜로 바꾼다. */
interface PipelineEnv {
    /** 원본을 앱 저장소로 복사하고 경로를 돌려준다. */
    suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String

    /** 16kHz mono PCM을 만들거나(이미 있으면 재사용) 돌려준다. */
    suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource
    fun deletePcm(job: Job)
    suspend fun settings(): AppSettings

    /** 키가 없으면 [MissingKeyException]. */
    suspend fun transcriber(s: AppSettings): Transcriber

    /** 키가 없으면 [MissingKeyException]. */
    suspend fun translator(s: AppSettings): Translator
}

class MissingKeyException(val type: ApiKeyType) : Exception(type.displayName())

class InsufficientStorageException : Exception("저장 공간이 부족해요.")

fun ApiKeyType.displayName(): String = when (this) {
    ApiKeyType.GEMINI -> "Gemini"
    ApiKeyType.CLAUDE -> "Claude"
    ApiKeyType.GROQ -> "Groq"
}
