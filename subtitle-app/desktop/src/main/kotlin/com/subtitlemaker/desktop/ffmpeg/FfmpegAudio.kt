package com.subtitlemaker.desktop.ffmpeg

import com.subtitlemaker.app.audio.AudioAttempts
import com.subtitlemaker.app.audio.AudioReport
import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.audio.PcmFile
import com.subtitlemaker.app.audio.TARGET_RATE
import com.subtitlemaker.app.pipeline.BrokenVideoException
import com.subtitlemaker.app.pipeline.InsufficientStorageException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** ffmpeg로 동영상의 소리를 받아쓰기용 16kHz mono 16비트 PCM으로 꺼낸다. 어떤 형식(AVI·MKV·TS…)이든 ffmpeg가 연다. */
class FfmpegAudio(private val tools: FfmpegTools) {
    /**
     * [video]의 첫 소리 트랙을 [out]에 꺼낸다. 끝까지 꺼낸 것만 [PcmCache]에 완성 표시를 한다.
     * 동영상으로 열 수 없으면 [BrokenVideoException], 소리 트랙이 없거나 하나도 꺼내지 못하면 [NoAudioTrackException].
     */
    suspend fun extract(video: File, out: File, onProgress: (Float) -> Unit, onReport: (AudioReport) -> Unit = {}): PcmFile {
        if (!video.isFile) throw FileNotFoundException("동영상 파일을 찾을 수 없어요: ${video.path}")
        val (info, err) = tools.probe(video)
        if (info == null) throw BrokenVideoException(listOf("이 파일을 동영상으로 열 수 없어요.", err.trim()).filter { it.isNotEmpty() }.joinToString("\n"))
        if (info.audioStreams == 0) throw NoAudioTrackException("이 동영상에는 소리 트랙이 없어요.")

        PcmCache.clear(out)
        out.parentFile?.mkdirs()
        val part = File(out.path + ".part")
        var done = false
        try {
            val result = tools.run(
                listOf("-i", video.path, "-map", "0:a:0", "-vn", "-sn", "-dn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", "-f", "s16le", part.path),
            ) { ms -> info.durationMs?.let { d -> onProgress((ms.toFloat() / d).coerceIn(0f, 0.99f)) } }
            val samples = if (part.isFile) part.length() / 2 else 0
            // 디스크가 가득 차서 멈춘 것이면 "소리 없음"이 아니라 "저장 공간 부족"으로 알린다(원인이 전혀 다르다).
            if (isDiskFull(result.errorTail)) throw InsufficientStorageException()
            // 중간이 망가진 파일이면 ffmpeg가 오류로 끝나도 앞부분은 꺼냈을 수 있다: 쓸 만큼 나왔으면 그것을 쓴다.
            if (samples < AudioAttempts.MIN_SAMPLES) {
                throw NoAudioTrackException(listOf("소리를 꺼내지 못했어요.", result.errorTail.trim()).filter { it.isNotEmpty() }.joinToString("\n"))
            }
            if (!part.renameTo(out)) throw IOException("소리 파일을 저장하지 못했어요.")
            PcmCache.markComplete(out)
            done = true
            onProgress(1f)
            report(samples, info.durationMs, result.exitCode, onReport)
            return PcmFile(out)
        } finally {
            if (!done) {
                part.delete()
                PcmCache.clear(out)
            }
        }
    }

    /** 얼마나 꺼냈는지와 기대 길이를 보고서로 남긴다. 편집·목록 화면이 "소리가 영상보다 짧아요"를 알리는 데 쓴다. */
    private fun report(samples: Long, durationMs: Long?, exitCode: Int, onReport: (AudioReport) -> Unit) {
        val audioMs = samples * 1000 / TARGET_RATE
        val notes = mutableListOf("따라간 소리 트랙: 첫 번째(0:a:0)")
        durationMs?.let { notes += "영상 길이: ${it / 1000}초" }
        if (exitCode != 0) notes += "ffmpeg가 오류로 끝나 앞부분만 꺼냈어요(망가졌거나 덜 받아진 파일일 수 있어요)."
        onReport(AudioReport(method = "ffmpeg", audioMs = audioMs, videoMs = durationMs, notes = notes))
    }

    private fun isDiskFull(errorTail: String): Boolean {
        val t = errorTail.lowercase()
        return "no space left on device" in t || "enospc" in t
    }
}
