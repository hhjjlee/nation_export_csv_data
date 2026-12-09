package com.subtitlemaker.app.pipeline

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.audio.AudioExtractor
import com.subtitlemaker.app.audio.PcmFile
import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.settings.SettingsRepository
import com.subtitlemaker.app.transcribe.GeminiTranscriber
import com.subtitlemaker.app.transcribe.GroqTranscriber
import com.subtitlemaker.app.transcribe.LocalWhisperTranscriber
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.Transcriber
import com.subtitlemaker.app.transcribe.WhisperModelManager
import com.subtitlemaker.app.translate.ClaudeTranslator
import com.subtitlemaker.app.translate.GeminiTranslator
import com.subtitlemaker.app.translate.Translator
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

class AndroidPipelineEnv(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
    private val models: WhisperModelManager,
) : PipelineEnv {

    override suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(job.sourceUri)
        val resolver = context.contentResolver
        val dir = videoDir(context).apply { mkdirs() }
        val out = File(dir, "${job.id}.${extensionFor(resolver.getType(uri), job.displayName)}")
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull() ?: -1L
        if (size > 0 && StatFs(dir.path).availableBytes < size + SPACE_MARGIN) throw InsufficientStorageException()

        val part = File(dir, out.name + ".part")
        var copied = 0L
        try {
            val input = try {
                resolver.openInputStream(uri)
            } catch (e: SecurityException) {
                throw IOException("원본 동영상에 더 이상 접근할 수 없어요. 동영상을 다시 공유하거나 선택해 주세요.", e)
            } ?: throw FileNotFoundException("원본 동영상을 열 수 없어요.")
            try {
                input.use { src ->
                    part.outputStream().use { dst ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            ensureActive()
                            val n = src.read(buf)
                            if (n < 0) break
                            dst.write(buf, 0, n)
                            copied += n
                            if (size > 0) onProgress(copied.toFloat() / size)
                        }
                    }
                }
            } catch (e: SecurityException) {
                // 파일이 커서 복사가 오래 걸리면, 공유해 준 앱이 그사이 접근 권한을 거둬 가기도 한다.
                throw IOException("동영상을 복사하는 중 접근 권한이 끊겼어요(${CopyCheck.describe(copied, size)}). 동영상을 다시 공유하거나 선택해 주세요.", e)
            }
            // 연결이 끊겨 일부만 복사돼도 읽기 자체는 예외 없이(조용히) 끝날 수 있다: 여기서 걸러 낸다.
            CopyCheck.require(copied, size)?.let { throw IOException(it) }
            if (!part.renameTo(out)) throw IOException("동영상 사본을 저장하지 못했어요.")
        } catch (e: IOException) {
            part.delete()
            if (e.message.orEmpty().contains("ENOSPC") || e.message.orEmpty().contains("No space left")) throw InsufficientStorageException()
            throw e
        }
        out.absolutePath
    }

    override suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource {
        val out = pcmFile(context, job.id)
        if (PcmCache.isValid(out)) return PcmFile(out)
        PcmCache.clear(out)
        out.parentFile?.mkdirs()
        val video = File(job.videoPath ?: throw FileNotFoundException("동영상 사본이 없어요."))
        if (!video.isFile) throw FileNotFoundException("동영상 사본이 없어요. 작업을 지우고 다시 만들어 주세요.")
        return AudioExtractor(context).extract(video, out, onProgress).also { PcmCache.markComplete(out) }
    }

    override fun deletePcm(job: Job) {
        PcmCache.clear(pcmFile(context, job.id))
    }

    override suspend fun settings(): AppSettings = settingsRepo.settings.first()

    override suspend fun transcriber(s: AppSettings): Transcriber = when (s.transcriber) {
        TranscriberId.GEMINI -> GeminiTranscriber(GeminiClient(key(ApiKeyType.GEMINI)), s.geminiTranscribeModel) { m ->
            // 설정에 남은 모델이 종료돼 자동으로 바꿨다: 다음부터 바로 쓰도록 저장한다.
            settingsRepo.update { it.copy(geminiTranscribeModel = m) }
        }
        TranscriberId.GROQ -> GroqTranscriber(key(ApiKeyType.GROQ), s.groqBaseUrl.trim().let { if (it.endsWith("/")) it else "$it/" }.toHttpUrl(), s.groqModel)
        TranscriberId.LOCAL -> withContext(Dispatchers.Default) { LocalWhisperTranscriber(models.file(s.localModel)) }
    }

    override suspend fun translator(s: AppSettings): Translator = when (s.translator) {
        TranslatorId.GEMINI -> GeminiTranslator(GeminiClient(key(ApiKeyType.GEMINI)), s.geminiTranslateModel) { m ->
            settingsRepo.update { it.copy(geminiTranslateModel = m) }
        }
        TranslatorId.CLAUDE -> ClaudeTranslator(key(ApiKeyType.CLAUDE), s.claudeModel)
    }

    private suspend fun key(t: ApiKeyType): String = settingsRepo.apiKey(t) ?: throw MissingKeyException(t)

    companion object {
        private const val SPACE_MARGIN = 200L * 1024 * 1024

        fun videoDir(context: Context) = File(context.filesDir, "videos")
        fun pcmFile(context: Context, jobId: Long) = File(File(context.filesDir, "pcm"), "$jobId.pcm")

        /** 작업의 동영상 사본과 PCM을 지운다. */
        fun deleteJobFiles(context: Context, jobId: Long) {
            videoDir(context).listFiles { f -> f.name.startsWith("$jobId.") }?.forEach { it.delete() }
            PcmCache.clear(pcmFile(context, jobId))
        }

        internal fun extensionFor(mime: String?, displayName: String): String {
            val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            val fromName = displayName.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) }
            return fromMime ?: fromName ?: "mp4"
        }
    }
}
