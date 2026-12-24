package com.subtitlemaker.app.pipeline

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.subtitlemaker.app.app
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.audio.AudioExtractor
import com.subtitlemaker.app.audio.AudioReports
import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.PcmFile
import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.settings.SettingsRepository
import com.subtitlemaker.app.sync.SpeechEnvelope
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
import com.subtitlemaker.app.video.ChannelByteReader
import com.subtitlemaker.app.video.Mp4Inspector
import com.subtitlemaker.app.video.Mp4Repair
import com.subtitlemaker.app.video.Mp4Report
import com.subtitlemaker.app.video.Mp4Verdict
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
        // 새로 복사할 때는 이 작업의 예전 사본·끊긴 복사 조각을 먼저 지운다(망가진 10GB 사본이 공간을 차지한 채 남지 않게).
        dir.listFiles { f -> f.name.startsWith("${job.id}.") }?.forEach { it.delete() }
        // 영상 정보(moov)가 아예 없는 원본(다운로드 중이거나 저장이 끊긴 파일)은 10GB를 복사해 봐야 쓸모가 없다: 먼저 알린다.
        inspectSource(uri)?.takeIf { it.verdict == Mp4Verdict.NoMoov }?.let { throw BrokenVideoException("원본 " + it.describe()) }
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
            } catch (e: FileNotFoundException) {
                // 원본이 지워졌거나 옮겨졌거나 이름이 바뀌면 "open failed: ENOENT"로 온다.
                throw SourceMissingException(e.message)
            } ?: throw SourceMissingException("원본 동영상을 열 수 없어요.")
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
            // 상자 크기 칸만 틀린 MP4는 사본을 고치고, 영상 정보(moov)가 없는 사본은 남기지 않는다(다시 시도하면 새로 복사).
            checkCopy(part)?.let { broken ->
                part.delete()
                throw BrokenVideoException(broken.describe())
            }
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
        // 전에 만든 사본도 다시 본다. 예전 버전은 다운로드가 끝나기 전에 복사한 사본(영상 정보 없음)도 "다시 시도"할 때마다
        // 그대로 다시 써서 같은 오류만 났다. 그런 사본이면 원본에서 새로 복사하게 한다(복사할 때 이 사본을 지운다).
        val structure = withContext(Dispatchers.IO) { runCatching { Mp4Repair.fixInPlace(video) }.getOrNull() }
        if (structure?.verdict == Mp4Verdict.NoMoov) throw StaleVideoCopyException(structure.describe())
        AudioReports.delete(context, job.id)
        return try {
            AudioExtractor(context).extract(video, out, onProgress) { report -> AudioReports.save(context, job.id, report) }
                .also { PcmCache.markComplete(out) }
        } catch (e: NoAudioTrackException) {
            // 원인을 좁힐 수 있게 파일 구조도 함께 보여 준다.
            if (structure == null) throw e
            throw NoAudioTrackException(listOfNotNull(e.message, structure.describe()).joinToString("\n"))
        }
    }

    /** 사본을 검사해 상자 크기 칸만 틀렸으면 고친다. 고쳐도 영상 정보(moov)가 없으면 그 보고서(쓸 수 없는 사본). */
    private fun checkCopy(file: File): Mp4Report? =
        runCatching { Mp4Repair.fixInPlace(file) }.getOrNull()?.takeIf { it.verdict == Mp4Verdict.NoMoov }

    /**
     * 복사하기 전에 원본의 MP4 구조를 본다(보통 몇 KB만 읽는다). 위치를 지정해 읽을 수 없는 원본(스트림 등)이거나
     * 읽다 실패하면 null: 그때는 복사한 사본으로 판단한다. 원본은 읽기만 한다.
     */
    private fun inspectSource(uri: Uri): Mp4Report? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                val channel = input.channel
                if (channel.size() <= 0L) null else Mp4Inspector.inspect(ChannelByteReader(channel, onClose = {}))
            }
        }
    }.getOrNull()

    override fun deletePcm(job: Job) {
        val pcm = pcmFile(context, job.id)
        // 소리는 커서 지우지만, 나중에 싱크를 다시 맞출 때 쓸 "소리 크기의 흐름"은 남긴다(2시간에 360KB).
        // 이게 없으면 동영상에서 소리를 다시 꺼내야 한다. 남기지 못해도 자막은 이미 완성됐으니 그대로 넘어간다.
        if (PcmCache.isValid(pcm)) {
            try {
                context.app.sync.saveEnvelope(job.id, SpeechEnvelope.of(PcmFile(pcm)))
            } catch (_: Exception) {
            }
        }
        PcmCache.clear(pcm)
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
        TranslatorId.GEMINI -> GeminiTranslator(GeminiClient(key(ApiKeyType.GEMINI)), s.geminiTranslateModel, s.translationRules) { m ->
            settingsRepo.update { it.copy(geminiTranslateModel = m) }
        }
        TranslatorId.CLAUDE -> ClaudeTranslator(key(ApiKeyType.CLAUDE), s.claudeModel, rules = s.translationRules)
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
            AudioReports.delete(context, jobId)
            com.subtitlemaker.app.convert.PlayableCopies.file(context, jobId).delete()
        }

        internal fun extensionFor(mime: String?, displayName: String): String {
            val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            val fromName = displayName.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 && it.all(Char::isLetterOrDigit) }
            return fromMime ?: fromName ?: "mp4"
        }
    }
}
