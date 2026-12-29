package com.subtitlemaker.desktop.audio

import com.subtitlemaker.app.audio.AudioReport
import java.io.File

/**
 * 작업마다 소리 추출 진단 기록([AudioReport])을 파일 하나에 둔다(휴대폰 앱과 같은 형식). 편집·목록 화면에서
 * "소리가 영상보다 짧아요"를 알리고 이유를 보여 주는 데 쓴다. 기록일 뿐이라, 쓰거나 읽다 실패해도 작업은 계속한다.
 */
class AudioReports(private val file: (Long) -> File) {
    fun save(jobId: Long, report: AudioReport) {
        try {
            val f = file(jobId)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(report.encode())
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (_: Exception) {
        }
    }

    fun load(jobId: Long): AudioReport? =
        runCatching { file(jobId).takeIf { it.isFile }?.readText()?.let(AudioReport::decode) }.getOrNull()

    fun delete(jobId: Long) {
        try {
            file(jobId).delete()
        } catch (_: Exception) {
        }
    }
}
