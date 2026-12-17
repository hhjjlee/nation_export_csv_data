package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.audio.Pcm
import com.subtitlemaker.app.audio.TARGET_RATE
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive

/** 받아쓰기 모델 파일이 없을 때. */
class LocalModelMissingException : Exception("폰 내 받아쓰기 모델이 없어요.")

/** 이 폰의 CPU가 폰 내 받아쓰기 라이브러리(ARMv8.2 FP16)를 돌릴 수 없을 때. */
class UnsupportedCpuException : IOException("이 폰의 CPU는 폰 내 받아쓰기를 지원하지 않아요. 다른 받아쓰기 엔진을 골라 주세요.")

object CpuFeatures {
    /** /proc/cpuinfo의 Features에 half-precision(fphp·asimdhp)이 있는지. */
    fun supportsFp16(cpuinfo: String): Boolean {
        val features = cpuinfo.lineSequence()
            .filter { it.startsWith("Features") }
            .flatMap { it.substringAfter(':').trim().split(Regex("\\s+")) }
            .toSet()
        return "fphp" in features && "asimdhp" in features
    }

    fun deviceSupportsFp16(): Boolean =
        runCatching { supportsFp16(File("/proc/cpuinfo").readText()) }.getOrDefault(false)
}

/** whisper.cpp로 폰 안에서 받아쓴다. 다 쓰면 [close]해서 네이티브 메모리를 돌려준다. */
class LocalWhisperTranscriber(modelFile: File) : Transcriber, Closeable {
    override val chunkTargetSec = 300
    override val chunkWindowSec = 30

    private val threads = minOf(4, Runtime.getRuntime().availableProcessors())
    private var ctx: Long

    init {
        if (!modelFile.isFile) throw LocalModelMissingException()
        if (!CpuFeatures.deviceSupportsFp16()) throw UnsupportedCpuException()
        ctx = WhisperNative.init(modelFile.absolutePath)
        if (ctx == 0L) throw IOException("받아쓰기 모델을 불러오지 못했어요. 설정에서 모델을 지우고 다시 받아 주세요.")
    }

    override suspend fun transcribeChunk(pcm: ShortArray, languageHint: String?, onProgress: (Float) -> Unit): ChunkTranscript = coroutineScope {
        val handle = ctx
        check(handle != 0L) { "closed" }
        val samples = Pcm.shortToFloat(pcm)
        val durationMs = pcm.size * 1000L / TARGET_RATE
        val work = async(Dispatchers.Default) {
            val rc = WhisperNative.full(handle, samples, languageHint ?: "auto", threads)
            if (rc != 0) {
                ensureActive()
                throw IOException("폰 내 받아쓰기에 실패했어요. (코드 $rc)")
            }
            val pieces = (0 until WhisperNative.segmentCount(handle)).map { i ->
                TranscriptPiece(
                    WhisperNative.segmentT0(handle, i) * 10,
                    WhisperNative.segmentT1(handle, i) * 10,
                    WhisperNative.segmentText(handle, i),
                )
            }
            ChunkTranscript(
                TimestampMerger.sanitize(pieces, durationMs),
                LanguageCodes.normalize(WhisperNative.detectedLanguage(handle)),
            )
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            WhisperNative.abort(handle)
            throw e
        }
    }

    override fun close() {
        if (ctx != 0L) {
            WhisperNative.free(ctx)
            ctx = 0L
        }
    }
}
