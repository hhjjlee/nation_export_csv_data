package com.subtitlemaker.app.pipeline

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
    var pcmError: Exception? = null
    var transcriberError: Exception? = null
    var pcmDeleted = false
    var translatorCreated = 0

    override suspend fun ensureVideoCopied(job: Job, onProgress: (Float) -> Unit): String {
        copyError?.let { throw it }
        onProgress(1f)
        return "/videos/${job.id}.mp4"
    }

    override suspend fun ensurePcm(job: Job, onProgress: (Float) -> Unit): PcmSource {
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
}
