package com.subtitlemaker.app.audio

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** 소리를 16kHz mono PCM으로 꺼내는 한 가지 방법. [decode]는 꺼낸 샘플을 write로 넘긴다. */
class AudioAttempt(val label: String, val decode: suspend (write: (ShortArray) -> Unit, onProgress: (Float) -> Unit) -> Unit)

/** 소리 꺼내기를 여러 방법으로 차례로 시도한다. 안드로이드 기본 디코더로는 소리가 안 나오는 동영상이 있다. */
object AudioAttempts {
    /** 0.1초. 이보다 짧으면 소리를 꺼내지 못한 것으로 본다. */
    const val MIN_SAMPLES = TARGET_RATE / 10

    /** 다시 써도 되는 PCM인가. 예전 버전이 남긴 너무 짧은 결과는 버리고 새로 꺼낸다. */
    fun isUsable(pcm: File): Boolean = pcm.isFile && pcm.length() / 2 >= MIN_SAMPLES

    /**
     * [attempts]를 차례로 시도해 소리를 [MIN_SAMPLES] 이상 얻은 첫 결과를 [out]에 저장한다.
     * 모두 실패하면 [notes]와 방법별 실패 이유를 담은 [NoAudioTrackException]을 던진다. 취소는 그대로 올려 보낸다.
     */
    suspend fun firstUsable(
        attempts: List<AudioAttempt>,
        out: File,
        notes: List<String> = emptyList(),
        onProgress: (Float) -> Unit = {},
    ): PcmFile {
        val reasons = notes.toMutableList()
        val part = File(out.parentFile, out.name + ".part")
        try {
            for (attempt in attempts) {
                part.delete()
                try {
                    PcmFile.writer(part).use { w -> attempt.decode(w::write, onProgress) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reasons += "${attempt.label}: ${e.message ?: e.javaClass.simpleName}"
                    continue
                }
                val samples = part.length() / 2
                if (samples >= MIN_SAMPLES) {
                    if (!part.renameTo(out)) throw IOException("PCM 파일을 저장하지 못했습니다.")
                    onProgress(1f)
                    return PcmFile(out)
                }
                reasons += "${attempt.label}: 소리 ${String.format(Locale.ROOT, "%.1f", samples.toDouble() / TARGET_RATE)}초"
            }
        } finally {
            part.delete()
        }
        throw NoAudioTrackException(reasons.joinToString("\n"))
    }
}
