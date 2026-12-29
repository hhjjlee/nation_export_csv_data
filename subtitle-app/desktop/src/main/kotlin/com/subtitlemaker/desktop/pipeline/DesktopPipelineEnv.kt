package com.subtitlemaker.desktop.pipeline

import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.audio.PcmFile
import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.pipeline.MissingKeyException
import com.subtitlemaker.app.pipeline.PipelineEnv
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.sync.SpeechEnvelope
import com.subtitlemaker.app.transcribe.GeminiTranscriber
import com.subtitlemaker.app.transcribe.GroqTranscriber
import com.subtitlemaker.app.transcribe.Transcriber
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.ClaudeTranslator
import com.subtitlemaker.app.translate.GeminiTranslator
import com.subtitlemaker.app.translate.Translator
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.desktop.AppDirs
import com.subtitlemaker.desktop.audio.AudioReports
import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import com.subtitlemaker.desktop.ffmpeg.FfmpegAudio
import com.subtitlemaker.desktop.ffmpeg.FfmpegTools
import com.subtitlemaker.desktop.settings.DesktopSettings
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

/** ffmpeg 파일이 프로그램 폴더에 없다. */
class FfmpegMissingException : Exception(Ffmpeg.missingText())

/**
 * PC판의 바깥 세계. 휴대폰과 달리 원본 동영상을 복사하지 않고 그 자리에서 읽고, 소리는 ffmpeg로 꺼낸다.
 * 받아쓰기·번역 엔진은 휴대폰 앱과 같은 것을 쓴다(PC 안 받아쓰기는 아직 없다).
 */
class DesktopPipelineEnv(
    private val dirs: AppDirs,
    private val settingsStore: DesktopSettings,
    private val tools: () -> FfmpegTools?,
) : PipelineEnv {

    /** 소리 추출 진단 기록(소리가 영상보다 짧을 때 편집·목록 화면에서 알림). */
    val reports = AudioReports(dirs::reportFile)

    override suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String {
        val file = File(job.sourceUri)
        if (!file.isFile) throw FileNotFoundException("원본 동영상을 찾을 수 없어요: ${file.path}\n옮기거나 지웠다면 다시 추가해 주세요.")
        onProgress(1f)
        return file.absolutePath
    }

    override suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource {
        val out = dirs.pcmFile(job.id)
        if (PcmCache.isValid(out)) return PcmFile(out)
        val video = File(job.videoPath ?: job.sourceUri)
        val ffmpeg = tools() ?: throw FfmpegMissingException()
        reports.delete(job.id)
        return FfmpegAudio(ffmpeg).extract(video, out, onProgress) { report -> reports.save(job.id, report) }
    }

    override fun deletePcm(job: Job) {
        val pcm = dirs.pcmFile(job.id)
        // 소리는 크니 지우되, 나중에 싱크를 다시 맞출 때 쓸 "소리 크기의 흐름"은 남긴다(2시간에 360KB).
        if (PcmCache.isValid(pcm)) {
            try {
                dirs.syncFiles.saveEnvelope(job.id, SpeechEnvelope.of(PcmFile(pcm)))
            } catch (_: Exception) {
            }
        }
        PcmCache.clear(pcm)
    }

    override suspend fun settings(): AppSettings = settingsStore.current()

    override suspend fun transcriber(s: AppSettings): Transcriber = when (s.transcriber) {
        TranscriberId.GROQ -> GroqTranscriber(key(ApiKeyType.GROQ), s.groqBaseUrl.trim().let { if (it.endsWith("/")) it else "$it/" }.toHttpUrl(), s.groqModel)
        // PC 안 받아쓰기는 아직 없다: 설정이 그렇게 들어와도 Gemini로 받아쓴다.
        TranscriberId.GEMINI, TranscriberId.LOCAL -> GeminiTranscriber(GeminiClient(key(ApiKeyType.GEMINI)), s.geminiTranscribeModel) { m ->
            // 설정에 남은 모델이 종료돼 자동으로 바꿨다: 다음부터 바로 쓰도록 저장한다.
            settingsStore.update { it.copy(geminiTranscribeModel = m) }
        }
    }

    override suspend fun translator(s: AppSettings): Translator = when (s.translator) {
        TranslatorId.GEMINI -> GeminiTranslator(GeminiClient(key(ApiKeyType.GEMINI)), s.geminiTranslateModel, s.translationRules) { m ->
            settingsStore.update { it.copy(geminiTranslateModel = m) }
        }
        TranslatorId.CLAUDE -> ClaudeTranslator(key(ApiKeyType.CLAUDE), s.claudeModel, rules = s.translationRules)
    }

    private suspend fun key(t: ApiKeyType): String = withContext(Dispatchers.IO) { settingsStore.apiKey(t) } ?: throw MissingKeyException(t)

    /** 작업이 쓰던 소리·싱크 자료를 지운다(작업을 지울 때). */
    fun deleteJobFiles(jobId: Long) {
        PcmCache.clear(dirs.pcmFile(jobId))
        dirs.syncFiles.delete(jobId)
        reports.delete(jobId)
    }
}
