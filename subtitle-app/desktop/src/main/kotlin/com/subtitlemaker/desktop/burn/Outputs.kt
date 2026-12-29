package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.srt.Srt
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 만든 파일(SRT·자막 입힌 동영상)을 둘 곳. 설정에서 고른 폴더가 있으면 거기, 없으면 원본 동영상 옆.
 * 그곳에 쓸 수 없으면(읽기 전용 드라이브, 없는 폴더) [fallback](문서\자막 만들기)에 둔다.
 */
class Outputs(private val fallback: File = defaultFallback()) {
    fun srt(sourcePath: String, displayName: String, mode: SubtitleMode, outputDir: String?): File =
        File(dirFor(sourcePath, outputDir), SrtFileName.of(displayName, mode))

    fun video(sourcePath: String, displayName: String, outputDir: String?): File =
        File(dirFor(sourcePath, outputDir), SrtFileName.video(displayName))

    private fun dirFor(sourcePath: String, outputDir: String?): File {
        val wanted = outputDir?.takeIf { it.isNotBlank() }?.let(::File) ?: File(sourcePath).absoluteFile.parentFile
        return if (wanted != null && writable(wanted)) wanted else fallback.apply { mkdirs() }
    }

    private fun writable(dir: File): Boolean = try {
        dir.mkdirs()
        if (!dir.isDirectory) {
            false
        } else {
            val probe = File.createTempFile(".write-check", ".tmp", dir)
            probe.delete()
            true
        }
    } catch (_: Exception) {
        false
    }

    companion object {
        fun defaultFallback(): File = File(File(System.getProperty("user.home"), "Documents"), "자막 만들기")

        /**
         * SRT를 쓴다. Windows 플레이어(특히 오래된 것)가 한글을 바르게 읽도록 UTF-8 BOM과 CRLF 줄바꿈을 쓴다.
         * 다 쓴 뒤 이름을 바꿔, 실패해도 반쯤 쓴 파일이 남지 않게 한다.
         */
        fun writeSrt(out: File, segments: List<Segment>, mode: SubtitleMode) {
            out.parentFile?.mkdirs()
            val text = Srt.format(segments, mode).replace("\r\n", "\n").replace("\n", "\r\n")
            val tmp = File(out.parentFile, out.name + ".tmp")
            try {
                tmp.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8))
                Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: IOException) {
                tmp.delete()
                throw e
            }
        }
    }
}
