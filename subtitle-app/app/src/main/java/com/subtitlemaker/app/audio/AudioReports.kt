package com.subtitlemaker.app.audio

import android.content.Context
import java.io.File

/** 작업마다 소리 추출 진단 기록([AudioReport])을 filesDir/reports/<작업 번호>.audio.txt에 둔다. */
object AudioReports {
    fun file(context: Context, jobId: Long) = File(File(context.filesDir, "reports"), "$jobId.audio.txt")

    /** 실패해도 작업은 계속한다(진단 기록일 뿐이다). */
    fun save(context: Context, jobId: Long, report: AudioReport) {
        try {
            val f = file(context, jobId)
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

    fun load(context: Context, jobId: Long): AudioReport? =
        runCatching { file(context, jobId).takeIf { it.isFile }?.readText()?.let(AudioReport::decode) }.getOrNull()

    fun delete(context: Context, jobId: Long) {
        file(context, jobId).delete()
    }
}
