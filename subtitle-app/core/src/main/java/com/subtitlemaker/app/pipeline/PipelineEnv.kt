package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.transcribe.Transcriber
import com.subtitlemaker.app.translate.Translator

/** 파이프라인이 쓰는 바깥 세계(파일·설정·엔진). 테스트에서는 가짜로 바꾼다. */
interface PipelineEnv {
    /** 원본을 앱 저장소로 복사하고 경로를 돌려준다. 이 작업의 예전 사본이 남아 있으면 먼저 지운다. */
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

/**
 * 동영상 파일에 영상 정보(moov)가 없어 소리를 꺼낼 수 없다: 다운로드가 덜 됐거나(빈 자리가 0으로 채워짐)
 * 녹화·저장이 중간에 끊긴 파일. 메시지는 파일 구조 설명이다.
 */
open class BrokenVideoException(detail: String) : Exception(detail)

/** 원본 동영상을 열 수 없다: 지워졌거나, 옮겨졌거나, 이름이 바뀌었다. 메시지는 시스템이 알려 준 이유. */
class SourceMissingException(detail: String?) : Exception(detail)

/**
 * 앱이 전에 만들어 둔 사본이 망가져 있다(예: 다운로드가 끝나기 전에 복사함). 원본에서 다시 복사하면 나을 수 있다.
 * 망가진 사본은 다시 복사할 때 [PipelineEnv.ensureVideoCopied]가 지운다.
 */
class StaleVideoCopyException(detail: String) : BrokenVideoException(detail)

fun ApiKeyType.displayName(): String = when (this) {
    ApiKeyType.GEMINI -> "Gemini"
    ApiKeyType.CLAUDE -> "Claude"
    ApiKeyType.GROQ -> "Groq"
}
