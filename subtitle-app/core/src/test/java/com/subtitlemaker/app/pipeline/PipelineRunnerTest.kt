package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.ui.messageKo
import com.subtitlemaker.app.ui.showsDetail
import com.subtitlemaker.app.audio.ArrayPcmSource
import com.subtitlemaker.app.audio.Chunker
import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.PcmSource
import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.InMemoryJobStore
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.transcribe.ChunkTranscript
import com.subtitlemaker.app.transcribe.Transcriber
import com.subtitlemaker.app.transcribe.TranscriptPiece
import com.subtitlemaker.app.translate.FakeTranslator
import com.subtitlemaker.app.translate.Translator
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** 첫 샘플 값(= 시작 초 × 100)으로 어느 청크인지 기록한다. */
class FakeTranscriber : Transcriber, Closeable {
    override val chunkTargetSec = 10
    override val chunkWindowSec = 2
    var failOnCall: Int? = null
    var failWith: Exception = ApiError.Network(IOException("down"))
    var language: String? = "en"
    val chunkStartSecs = mutableListOf<Int>()
    var calls = 0
    var closed = false
    /** 실패하기 직전에 실행한다(예: 사용자가 취소 버튼을 눌러 저장소에 CANCELLED를 쓰는 상황). */
    var beforeFail: (suspend () -> Unit)? = null

    override suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?, onProgress: (Float) -> Unit): ChunkTranscript {
        calls++
        chunkStartSecs += pcm[0] / 100
        if (calls == failOnCall) {
            beforeFail?.invoke()
            throw failWith
        }
        return ChunkTranscript(listOf(TranscriptPiece(0, 1000, "t$calls"), TranscriptPiece(1000, 2000, "u$calls")), language)
    }

    override fun close() {
        closed = true
    }
}

class FakeEnv(
    val pcm: PcmSource,
    var transcriber: Transcriber,
    var translator: Translator,
    var appSettings: AppSettings = AppSettings(),
) : PipelineEnv {
    var copyError: Exception? = null
    var copyCalls = 0
    var pcmError: Exception? = null
    /** 차례로 한 번씩 던질 소리 추출 오류(다 쓰면 [pcmError]를 본다). */
    val pcmErrorsOnce = ArrayDeque<Exception>()
    var transcriberError: Exception? = null
    var pcmDeleted = false
    var translatorCreated = 0

    override suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String {
        copyCalls++
        copyError?.let { throw it }
        onProgress(1f)
        return "/videos/${job.id}.mp4"
    }

    override suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource {
        pcmErrorsOnce.removeFirstOrNull()?.let { throw it }
        pcmError?.let { throw it }
        return pcm
    }

    override fun deletePcm(job: Job) {
        pcmDeleted = true
    }

    override suspend fun settings() = appSettings
    override suspend fun transcriber(s: AppSettings): Transcriber = transcriberError?.let { throw it } ?: transcriber
    override suspend fun translator(s: AppSettings): Translator {
        translatorCreated++
        return translator
    }
}

class PipelineRunnerTest {
    private val store = InMemoryJobStore()
    private val fakeTranscriber = FakeTranscriber()
    private val fakeTranslator = FakeTranslator()

    /** 26초: 1초마다 값이 (초 × 100)인 신호. Chunker(10±2초)는 8초·16초에서 잘라 3청크를 만든다. */
    private val pcm = ArrayPcmSource(ShortArray(26 * TARGET_RATE) { ((it / TARGET_RATE) * 100).toShort() })
    private val env = FakeEnv(pcm, fakeTranscriber, fakeTranslator)
    private val runner = PipelineRunner(store, env)
    private var id = 0L

    @Before fun setUp() = runTest { id = store.create("movie.mp4", "content://x/1") }

    @Test fun happyPath_transcribesAllChunks_translates_done() = runTest {
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.DONE, j.stage)
        assertEquals(3, j.chunkCount)
        assertEquals(j.chunkCount, j.chunksDone)
        assertEquals("/videos/$id.mp4", j.videoPath)
        assertEquals(26_000L, j.durationMs)
        assertEquals("en", j.language)
        assertEquals(6, store.segments(id).size)
        assertTrue(store.segments(id).all { it.korean != null })
        assertTrue(env.pcmDeleted)
        assertTrue(fakeTranscriber.closed)
        assertTrue(j.inputTokens > 0)
    }

    // 재생 시각이 빈 구간(0으로 채워진 다운로드 등)은 무음으로 채운다. 완전히 무음인 청크는 받아쓰기 요청을 보내지 않는다
    // (요금·시간 낭비이고, 모델이 무음에서 헛말을 지어내기도 한다).
    @Test fun allSilentChunk_isNotSentToTranscriber() = runTest {
        val gapped = ArrayPcmSource(ShortArray(26 * TARGET_RATE) { i -> val sec = i / TARGET_RATE; if (sec in 8..15) 0 else (sec * 100).toShort() })
        val r = PipelineRunner(store, FakeEnv(gapped, fakeTranscriber, fakeTranslator))
        r.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.DONE, j.stage)
        assertEquals(3, j.chunkCount)
        assertEquals(3, j.chunksDone)
        assertEquals(listOf(0, 16), fakeTranscriber.chunkStartSecs)
        assertEquals(4, store.segments(id).size)
    }

    @Test fun failureMidway_keepsFinishedChunks_andResumes() = runTest {
        fakeTranscriber.failOnCall = 2
        runner.run(id)
        val failed = store.get(id)!!
        assertEquals(Stage.FAILED, failed.stage)
        assertEquals(ErrorKind.NETWORK, failed.errorKind)
        assertEquals(1, failed.chunksDone)
        assertEquals(2, store.segments(id).size)
        assertFalse(env.pcmDeleted)

        fakeTranscriber.failOnCall = null
        runner.run(id)
        assertEquals(Stage.DONE, store.get(id)!!.stage)
        assertEquals(null, store.get(id)!!.errorKind)
        assertEquals(listOf(0, 8, 8, 16), fakeTranscriber.chunkStartSecs) // 청크 0은 다시 부르지 않음
        assertEquals((0 until store.segments(id).size).toList(), store.segments(id).map { it.index })
        assertEquals(6, store.segments(id).size)
    }

    @Test fun authError_setsAuthKind() = runTest {
        fakeTranscriber.failOnCall = 1
        fakeTranscriber.failWith = ApiError.Auth(401)
        runner.run(id)
        assertEquals(Stage.FAILED, store.get(id)!!.stage)
        assertEquals(ErrorKind.AUTH, store.get(id)!!.errorKind)
    }

    @Test fun quota_setsQuotaKind() = runTest {
        fakeTranscriber.failOnCall = 1
        fakeTranscriber.failWith = ApiError.RateLimited(null)
        runner.run(id)
        assertEquals(ErrorKind.QUOTA, store.get(id)!!.errorKind)
    }

    @Test fun missingKey_setsMissingKeyKind() = runTest {
        env.transcriberError = MissingKeyException(ApiKeyType.GEMINI)
        runner.run(id)
        assertEquals(Stage.FAILED, store.get(id)!!.stage)
        assertEquals(ErrorKind.MISSING_KEY, store.get(id)!!.errorKind)
        assertEquals("Gemini", store.get(id)!!.errorMessage)
    }

    @Test fun koreanSource_skipsTranslation() = runTest {
        fakeTranscriber.language = "ko"
        runner.run(id)
        assertEquals(Stage.DONE, store.get(id)!!.stage)
        assertEquals(0, fakeTranslator.calls.size)
        assertEquals(0, env.translatorCreated)
    }

    @Test fun koreanSourceSetting_skipsTranslation() = runTest {
        env.appSettings = AppSettings(sourceLanguage = "ko")
        runner.run(id)
        assertEquals(Stage.DONE, store.get(id)!!.stage)
        assertEquals(0, fakeTranslator.calls.size)
    }

    @Test fun segmentsAreOffsetByChunkStart() = runTest {
        runner.run(id)
        val chunks = Chunker.plan(pcm, 10, 2)
        val segs = store.segments(id)
        assertEquals(chunks[1].startMs, segs[2].startMs)
        assertEquals(chunks[2].startMs + 1000, segs[5].startMs)
    }

    @Test fun noAudio_setsNoAudioKind() = runTest {
        env.pcmError = NoAudioTrackException()
        runner.run(id)
        assertEquals(ErrorKind.NO_AUDIO, store.get(id)!!.errorKind)
    }

    // 영상 정보(moov)가 없는 동영상(다운로드가 덜 된 파일 등)은 따로 알려 준다.
    @Test fun brokenVideo_setsBrokenVideoKind_withStructureDetail() = runTest {
        env.copyError = BrokenVideoException("파일 구조: ftyp · mdat. 영상 정보(moov)가 없어요.")
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.FAILED, j.stage)
        assertEquals(ErrorKind.BROKEN_VIDEO, j.errorKind)
        assertEquals("파일 구조: ftyp · mdat. 영상 정보(moov)가 없어요.", j.errorMessage)
        assertEquals(null, j.videoPath)
    }

    // 원본이 지워졌거나 옮겨져 열 수 없으면 "알 수 없는 오류: open failed: ENOENT"가 아니라 무슨 일인지 알려 준다.
    @Test fun missingSource_setsSourceMissingKind() = runTest {
        env.copyError = SourceMissingException("open failed: ENOENT (No such file or directory)")
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.FAILED, j.stage)
        assertEquals(ErrorKind.SOURCE_MISSING, j.errorKind)
        assertEquals("open failed: ENOENT (No such file or directory)", j.errorMessage)
        assertEquals(true, ErrorKind.SOURCE_MISSING.showsDetail())
        assertEquals(true, "원본 동영상을 찾을 수 없어요" in ErrorKind.SOURCE_MISSING.messageKo())
    }

    // 예전 버전이 만든 사본이 망가져 있으면(예: 다운로드가 끝나기 전에 복사) "다시 시도"가 그 사본만 계속 쓰던 문제.
    @Test fun staleCopy_isCopiedAgainOnce_andFinishes() = runTest {
        store.update(id) { it.copy(videoPath = "/videos/old.mp4") }
        env.pcmErrorsOnce += StaleVideoCopyException("영상 정보(moov)가 없어요.")
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.DONE, j.stage)
        assertEquals(1, env.copyCalls)
        assertEquals("/videos/$id.mp4", j.videoPath)
    }

    @Test fun staleCopyAgain_afterRecopy_failsAsBrokenVideo_withoutLooping() = runTest {
        store.update(id) { it.copy(videoPath = "/videos/old.mp4") }
        env.pcmError = StaleVideoCopyException("영상 정보(moov)가 없어요.")
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(Stage.FAILED, j.stage)
        assertEquals(ErrorKind.BROKEN_VIDEO, j.errorKind)
        assertEquals(1, env.copyCalls)
    }

    @Test fun staleCopy_recopyFails_saysBothWhy() = runTest {
        store.update(id) { it.copy(videoPath = "/videos/old.mp4") }
        env.pcmErrorsOnce += StaleVideoCopyException("영상 정보(moov)가 없어요.")
        env.copyError = IOException("원본 동영상에 더 이상 접근할 수 없어요.")
        runner.run(id)
        val j = store.get(id)!!
        assertEquals(ErrorKind.BROKEN_VIDEO, j.errorKind)
        assertTrue(j.errorMessage!!, j.errorMessage!!.contains("영상 정보(moov)가 없어요.") && j.errorMessage!!.contains("원본 동영상에 더 이상 접근할 수 없어요."))
        assertEquals(null, j.videoPath)
    }

    @Test fun insufficientStorage_setsStorageKind() = runTest {
        env.copyError = InsufficientStorageException()
        runner.run(id)
        assertEquals(Stage.FAILED, store.get(id)!!.stage)
        assertEquals(ErrorKind.STORAGE, store.get(id)!!.errorKind)
    }

    @Test fun translationFailure_resumesWithoutRetranscribing() = runTest {
        val blocked = object : Translator {
            override suspend fun translate(lines: List<com.subtitlemaker.app.translate.TranslationLine>, context: List<com.subtitlemaker.app.translate.ContextLine>) =
                throw ApiError.Server(503)
        }
        env.translator = blocked
        runner.run(id)
        assertEquals(Stage.FAILED, store.get(id)!!.stage)
        assertEquals(ErrorKind.NETWORK, store.get(id)!!.errorKind)
        env.translator = fakeTranslator
        runner.run(id)
        assertEquals(Stage.DONE, store.get(id)!!.stage)
        assertEquals(3, fakeTranscriber.calls)
    }

    @Test fun modelUnavailable_isItsOwnErrorKind() =
        assertEquals(ErrorKind.MODEL_UNAVAILABLE, PipelineRunner.errorKindOf(ApiError.ModelUnavailable("gone")))

    @Test fun cancellationBySystem_marksQueued_andRethrows() = runTest {
        // 네트워크 끊김 등으로 WorkManager가 멈춘 경우: 사용자가 취소한 게 아니고 나중에 자동으로 이어서 한다.
        fakeTranscriber.failOnCall = 1
        fakeTranscriber.failWith = CancellationException("stop")
        try {
            runner.run(id)
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
        assertEquals(Stage.QUEUED, store.get(id)!!.stage)
    }

    @Test fun cancellationByUser_keepsCancelled() = runTest {
        fakeTranscriber.failOnCall = 1
        fakeTranscriber.failWith = CancellationException("stop")
        fakeTranscriber.beforeFail = { store.update(id) { it.copy(stage = Stage.CANCELLED) } }
        try {
            runner.run(id)
            fail("expected CancellationException")
        } catch (_: CancellationException) {
        }
        assertEquals(Stage.CANCELLED, store.get(id)!!.stage)
    }

    // ---- 차례를 기다리는 작업의 동영상을 미리 복사해 두기(공유받은 파일은 임시 권한이라 나중엔 못 읽을 수 있다) ----

    @Test fun copyAhead_copiesVideo_andStaysQueued_thenRunDoesNotCopyAgain() = runTest {
        runner.copyAhead(id)
        val j = store.get(id)!!
        assertEquals(Stage.QUEUED, j.stage)
        assertEquals(0f, j.progress)
        assertEquals("/videos/$id.mp4", j.videoPath)
        assertEquals(0, fakeTranscriber.calls)
        runner.run(id)
        assertEquals(1, env.copyCalls)
        assertEquals(Stage.DONE, store.get(id)!!.stage)
    }

    @Test fun copyAhead_failure_marksFailedWithReason() = runTest {
        env.copyError = InsufficientStorageException()
        runner.copyAhead(id)
        assertEquals(Stage.FAILED, store.get(id)!!.stage)
        assertEquals(ErrorKind.STORAGE, store.get(id)!!.errorKind)
    }

    @Test fun copyAhead_leavesCopiedOrNotWaitingJobsAlone() = runTest {
        store.update(id) { it.copy(videoPath = "/videos/x.mp4") }
        runner.copyAhead(id)
        store.update(id) { it.copy(videoPath = null, stage = Stage.CANCELLED) }
        runner.copyAhead(id)
        assertEquals(0, env.copyCalls)
        assertEquals(Stage.CANCELLED, store.get(id)!!.stage)
    }

    @Test fun errorKind_billing() =
        assertEquals(ErrorKind.BILLING, PipelineRunner.errorKindOf(ApiError.Billing(402, "depleted")))
}
