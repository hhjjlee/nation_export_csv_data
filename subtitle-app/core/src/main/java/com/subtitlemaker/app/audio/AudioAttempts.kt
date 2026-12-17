package com.subtitlemaker.app.audio

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** 소리를 16kHz mono PCM으로 꺼내는 한 가지 방법. [decode]는 꺼낸 샘플을 write로 넘긴다. */
class AudioAttempt(val label: String, val decode: suspend (write: (ShortArray) -> Unit, onProgress: (Float) -> Unit) -> Unit)

/**
 * 소리 꺼내기 결과: 고른 방법, 꺼낸 길이, 기대한 길이(모르면 null), 끝까지 꺼냈는지, 그동안의 진단 기록(찾은 트랙,
 * 방법별 실패·부족 이유).
 */
class AudioPick(val method: String, val samples: Long, val expectedSamples: Long?, val complete: Boolean, val notes: List<String>)

/** 소리 꺼내기를 여러 방법으로 차례로 시도한다. 안드로이드 기본 디코더로는 소리가 안 나오는 동영상이 있다. */
object AudioAttempts {
    /** 0.1초. 이보다 짧으면 소리를 꺼내지 못한 것으로 본다. */
    const val MIN_SAMPLES = TARGET_RATE / 10

    /** 다시 써도 되는 PCM인가. 예전 버전이 남긴 너무 짧은 결과는 버리고 새로 꺼낸다. */
    /** 동영상 트랙 길이(마이크로초) 중 가장 긴 것을 16kHz 샘플 수로. 모르면 null. */
    fun expectedSamples(durationsUs: List<Long>): Long? =
        durationsUs.filter { it > 0 }.maxOrNull()?.let { it * TARGET_RATE / 1_000_000 }

    /**
     * 동영상 길이를 아무도 모를 때 쓰는 "적어도 이만큼은 길다"(16kHz 샘플 수). 초당 25MB(200Mbps)보다 큰 동영상은
     * 없다고 본다. 1.5GB 파일에서 소리가 12초만 나왔다면 잘린 것이다.
     */
    fun samplesForFileSize(bytes: Long): Long = maxOf(0L, bytes) * 8 / MAX_BITRATE * TARGET_RATE

    private const val MAX_BITRATE = 200_000_000L

    /** 기대 길이의 90% 이상이거나 3초 안쪽으로 모자라면 끝까지 꺼낸 것으로 본다(오디오가 영상보다 조금 짧은 파일이 흔하다). */
    private fun isComplete(samples: Long, expected: Long?): Boolean =
        expected == null || samples * 10 >= expected * 9 || expected - samples <= 3L * TARGET_RATE

    private fun seconds(samples: Long) = String.format(Locale.ROOT, "%.1f", samples.toDouble() / TARGET_RATE)

    fun isUsable(pcm: File): Boolean = pcm.isFile && pcm.length() / 2 >= MIN_SAMPLES

    /**
     * [attempts]를 차례로 시도해 소리를 끝까지(동영상 길이 [expectedSamples]만큼) 꺼낸 첫 결과를 [out]에 저장한다.
     * 일부만 꺼낸 결과(예: 디코더가 앞 몇 초만 내놓음)는 다음 방법으로 넘어가고, 끝내 완전한 결과가 없으면 가장 긴 것을 쓴다.
     * 소리를 [MIN_SAMPLES] 이상 얻은 방법이 하나도 없으면 [notes]와 방법별 실패 이유를 담은 [NoAudioTrackException]을 던진다.
     * 취소는 그대로 올려 보낸다.
     */
    suspend fun firstUsable(
        attempts: List<AudioAttempt>,
        out: File,
        notes: List<String> = emptyList(),
        expectedSamples: Long? = null,
        onProgress: (Float) -> Unit = {},
        onPicked: (AudioPick) -> Unit = {},
    ): PcmFile {
        val reasons = notes.toMutableList()
        val part = File(out.parentFile, out.name + ".part")
        val best = File(out.parentFile, out.name + ".best")
        var bestSamples = 0L
        var bestLabel = ""
        try {
            for (attempt in attempts) {
                part.delete()
                try {
                    PcmFile.writer(part).use { w -> attempt.decode(w::write, onProgress) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reasons += "${attempt.label}: ${describeChain(e)}"
                    continue
                }
                val samples = part.length() / 2
                if (samples < MIN_SAMPLES) {
                    reasons += "${attempt.label}: 소리 ${seconds(samples)}초"
                    continue
                }
                if (isComplete(samples, expectedSamples)) {
                    return save(part, out, onProgress).also {
                        onPicked(AudioPick(attempt.label, samples, expectedSamples, true, reasons.toList()))
                    }
                }
                reasons += "${attempt.label}: 소리 ${seconds(samples)}초 / 동영상 ${seconds(expectedSamples!!)}초"
                if (samples > bestSamples) {
                    best.delete()
                    if (!part.renameTo(best)) throw IOException("PCM 파일을 저장하지 못했습니다.")
                    bestSamples = samples
                    bestLabel = attempt.label
                }
            }
            if (bestSamples > 0) {
                return save(best, out, onProgress).also {
                    onPicked(AudioPick(bestLabel, bestSamples, expectedSamples, false, reasons.toList()))
                }
            }
        } finally {
            part.delete()
            best.delete()
        }
        throw NoAudioTrackException(reasons.joinToString("\n"))
    }

    /**
     * 예외 메시지만이 아니라 원인(cause)까지 따라가며 보여 준다. Media3 같은 라이브러리는
     * "Asset loader error"처럼 뭉뚱그린 메시지 뒤에 진짜 이유(예: 탐색 실패, 큰 파일에서 오프셋 초과)를
     * cause로 묻어 두는 일이 많아, 꺼내지 않으면 원인을 알 수 없다. 같은 문구가 되풀이되면 한 번만 보여 준다.
     */
    private fun describeChain(e: Throwable, maxDepth: Int = 4): String {
        val parts = mutableListOf(e.message ?: e.javaClass.simpleName)
        var cause = e.cause
        var depth = 1
        while (cause != null && cause !== e && depth < maxDepth) {
            parts += cause.message ?: cause.javaClass.simpleName
            cause = cause.cause
            depth++
        }
        return parts.distinct().joinToString(" ← ")
    }

    private fun save(from: File, out: File, onProgress: (Float) -> Unit): PcmFile {
        if (!from.renameTo(out)) throw IOException("PCM 파일을 저장하지 못했습니다.")
        onProgress(1f)
        return PcmFile(out)
    }
}
