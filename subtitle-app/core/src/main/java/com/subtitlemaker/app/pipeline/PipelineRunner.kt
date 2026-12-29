package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.audio.AudioAttempts
import com.subtitlemaker.app.audio.Chunker
import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.transcribe.LocalModelMissingException
import com.subtitlemaker.app.transcribe.TimestampMerger
import com.subtitlemaker.app.translate.TranslationBatcher
import com.subtitlemaker.app.usage.Purpose
import com.subtitlemaker.app.usage.UsageTag
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 복사 → 소리 추출 → 받아쓰기(청크 단위) → 번역(묶음 단위)을 차례로 한다.
 * 끝난 단계·청크·묶음은 저장소에 남으므로, 실패하거나 앱이 꺼져도 다시 [run]하면 이어서 한다.
 */
class PipelineRunner(private val store: JobStore, private val env: PipelineEnv) {

    suspend fun run(jobId: Long) {
        val job = store.get(jobId) ?: return
        if (job.stage == Stage.DONE) return
        store.update(jobId) { it.copy(errorKind = null, errorMessage = null) }
        guarded(jobId) { withProgressWriter(jobId) { report -> pipeline(jobId, report) } }
    }

    /**
     * 차례를 기다리는 작업의 동영상만 먼저 복사해 두고 다시 대기 중으로 둔다. 다른 앱에서 공유받은 파일은 임시 권한이라
     * 앞 작업들을 처리하는 동안 못 읽게 될 수 있기 때문이다. 대기 중이 아니거나 이미 복사했으면 아무것도 하지 않는다.
     */
    suspend fun copyAhead(jobId: Long) {
        val job = store.get(jobId) ?: return
        if (job.stage != Stage.QUEUED || job.videoPath != null) return
        guarded(jobId) {
            withProgressWriter(jobId) { report -> copyVideo(jobId, job, report) }
            store.update(jobId) { if (it.stage == Stage.COPYING) it.copy(stage = Stage.QUEUED, progress = 0f) else it }
        }
    }

    /** 실패는 작업에 기록하고, 취소는 기록한 뒤 다시 던진다. */
    private suspend fun guarded(jobId: Long, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            markStopped(jobId)
            throw e
        } catch (e: Exception) {
            if (!currentCoroutineContext().isActive) {
                // 취소 중에 끊긴 입출력이 다른 예외로 올라온 경우: 실패가 아니라 취소다.
                markStopped(jobId)
                throw CancellationException("cancelled").apply { initCause(e) }
            }
            store.update(jobId) { it.copy(stage = Stage.FAILED, errorKind = errorKindOf(e), errorMessage = e.message) }
        }
    }

    private suspend fun pipeline(id: Long, report: Progress) {
        var job = current(id)
        if (job.videoPath == null) job = copyVideo(id, job, report)

        enter(id, Stage.EXTRACTING, report)
        val pcm = try {
            env.ensurePcm(job, report::set)
        } catch (stale: StaleVideoCopyException) {
            // 전에 만든 사본이 망가져 있었다(예: 다운로드가 끝나기 전에 복사함). 원본에서 한 번만 다시 복사한다.
            // 다시 복사한 사본도 망가졌으면 그대로 실패로 알린다(원본 자체가 불완전).
            store.update(id) { it.copy(videoPath = null) }
            job = try {
                copyVideo(id, current(id), report)
            } catch (e: IOException) {
                throw BrokenVideoException("${stale.message}\n원본에서 다시 복사하지 못했어요: ${e.message}")
            }
            enter(id, Stage.EXTRACTING, report)
            env.ensurePcm(job, report::set)
        }
        if (pcm.sampleCount < AudioAttempts.MIN_SAMPLES) throw NoAudioTrackException("꺼낸 소리가 0.1초보다 짧아요.")
        store.update(id) { it.copy(durationMs = pcm.sampleCount * 1000 / TARGET_RATE) }
        val settings = env.settings()

        job = current(id)
        if (job.chunkCount == 0 || job.chunksDone < job.chunkCount) {
            val transcriber = env.transcriber(settings)
            try {
                enter(id, Stage.TRANSCRIBING, report)
                val chunks = Chunker.plan(pcm, transcriber.chunkTargetSec, transcriber.chunkWindowSec)
                job = current(id)
                if (job.chunkCount != 0 && job.chunkCount != chunks.size) {
                    // 받아쓰기 엔진이 바뀌어 청크 경계가 달라졌다: 겹치거나 빠지지 않게 처음부터 다시 받아쓴다.
                    store.replaceSegments(id, emptyList())
                    store.update(id) { it.copy(chunksDone = 0, chunkLanguages = emptyList()) }
                }
                store.update(id) { it.copy(chunkCount = chunks.size) }
                val start = current(id).chunksDone
                var nextIndex = store.segments(id).size
                report.set(start.toFloat() / chunks.size)
                for (i in start until chunks.size) {
                    val c = chunks[i]
                    val samples = pcm.read(c.startSample, c.sampleCount)
                    if (samples.all { it == 0.toShort() }) {
                        // 재생 시각이 빈 구간을 채운 무음: 받아쓸 게 없다(보내면 요금만 들고, 모델이 헛말을 지어내기도 한다).
                        store.appendChunk(id, emptyList(), i + 1, null)
                        report.set((i + 1).toFloat() / chunks.size)
                        continue
                    }
                    val result = withContext(UsageTag(id, Purpose.TRANSCRIBE)) {
                        transcriber.transcribeChunk(samples, settings.sourceLanguage) { p -> report.set((i + p) / chunks.size) }
                    }
                    val segments = TimestampMerger.offset(result.pieces, c.startMs).mapIndexed { k, p ->
                        Segment(nextIndex + k, p.startMs, p.endMs, p.text)
                    }
                    store.appendChunk(id, segments, i + 1, result.language)
                    nextIndex += segments.size
                    report.set((i + 1).toFloat() / chunks.size)
                }
            } finally {
                (transcriber as? Closeable)?.close()
            }
        }

        job = current(id)
        val language = settings.sourceLanguage ?: job.chunkLanguages.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        store.update(id) { it.copy(language = language) }
        val segments = store.segments(id)
        val untranslated = segments.count { it.korean == null }
        if (language != "ko" && untranslated > 0) {
            val translator = env.translator(settings)
            enter(id, Stage.TRANSLATING, report)
            var done = 0
            withContext(UsageTag(id, Purpose.TRANSLATE)) { TranslationBatcher.translateAll(segments, translator) { byId, usage ->
                store.setKorean(id, byId)
                store.update(id) { it.copy(inputTokens = it.inputTokens + usage.input, outputTokens = it.outputTokens + usage.output) }
                done += byId.size
                report.set(done.toFloat() / untranslated)
            } }
        }

        store.update(id) { it.copy(stage = Stage.DONE, progress = 1f) }
        env.deletePcm(current(id))
    }

    private suspend fun copyVideo(id: Long, job: Job, report: Progress): Job {
        enter(id, Stage.COPYING, report)
        val path = env.ensureVideoCopied(job, report::set)
        store.update(id) { it.copy(videoPath = path) }
        return current(id)
    }

    /**
     * 멈춘 작업을 기록한다. 사용자가 취소했다면 화면 쪽이 이미 CANCELLED를 써 두었으니 그대로 둔다.
     * 그 밖의 경우(네트워크 끊김 등으로 WorkManager가 멈춤)는 WorkManager가 나중에 다시 실행하므로 대기 중으로 둔다.
     */
    private suspend fun markStopped(id: Long) = withContext(NonCancellable) {
        store.update(id) { if (it.stage == Stage.CANCELLED) it else it.copy(stage = Stage.QUEUED) }
    }

    private suspend fun current(id: Long): Job = store.get(id) ?: throw CancellationException("작업이 삭제되었어요.")

    private suspend fun enter(id: Long, stage: Stage, report: Progress) {
        report.reset()
        store.update(id) { it.copy(stage = stage, progress = 0f) }
    }

    /** 진행률 콜백은 suspend가 아니어서, 최신 값만 모아 두었다가 따로 저장한다. */
    private class Progress {
        val flow = MutableStateFlow(-1f)
        fun set(p: Float) {
            flow.value = p.coerceIn(0f, 1f)
        }
        fun reset() {
            flow.value = -1f
        }
    }

    private suspend fun withProgressWriter(id: Long, block: suspend (Progress) -> Unit) = coroutineScope {
        val progress = Progress()
        val writer = launch {
            progress.flow.collect { p ->
                if (p >= 0f) store.update(id) { j -> if (j.stage == Stage.DONE) j else j.copy(progress = p) }
                delay(500)
            }
        }
        try {
            block(progress)
        } finally {
            writer.cancel()
        }
    }

    companion object {
        fun errorKindOf(e: Throwable): ErrorKind = when (e) {
            is ApiError.Auth -> ErrorKind.AUTH
            is MissingKeyException -> ErrorKind.MISSING_KEY
            is ApiError.RateLimited -> ErrorKind.QUOTA
            is ApiError.Network, is ApiError.Server -> ErrorKind.NETWORK
            is NoAudioTrackException -> ErrorKind.NO_AUDIO
            is InsufficientStorageException -> ErrorKind.STORAGE
            is BrokenVideoException -> ErrorKind.BROKEN_VIDEO
            is SourceMissingException -> ErrorKind.SOURCE_MISSING
            is LocalModelMissingException -> ErrorKind.MODEL_MISSING
            is ApiError.ModelUnavailable -> ErrorKind.MODEL_UNAVAILABLE
            is ApiError.Billing -> ErrorKind.BILLING
            else -> ErrorKind.UNKNOWN
        }
    }
}
