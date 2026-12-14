package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputsTest {
    private val dir: File = Files.createTempDirectory("out").toFile()

    @Test
    fun filesGoNextToTheVideo_unlessAFolderIsChosen() {
        val video = File(dir, "영상 (1).mp4")
        val o = Outputs(fallback = File(dir, "docs"))
        assertEquals(File(dir, "영상 (1).ko.srt"), o.srt(video.path, "영상 (1).mp4", SubtitleMode.KOREAN, null))
        assertEquals(File(dir, "영상 (1).sub.mp4"), o.video(video.path, "영상 (1).mp4", null))
        val chosen = File(dir, "자막").path
        assertEquals(File(chosen, "영상 (1).dual.srt"), o.srt(video.path, "영상 (1).mp4", SubtitleMode.DUAL, chosen))
    }

    @Test
    fun unwritableFolder_fallsBackToDocuments() {
        val o = Outputs(fallback = File(dir, "docs"))
        val missingDrive = "Z:\\없는 드라이브\\a.mp4".replace('\\', File.separatorChar)
        assertEquals(File(dir, "docs/a.ko.srt"), o.srt(if (File.separatorChar == '\\') missingDrive else "/proc/없는/a.mp4", "a.mp4", SubtitleMode.KOREAN, null))
    }

    @Test
    fun srt_isUtf8WithBom_andWindowsLineEnds() {
        val out = File(dir, "a.ko.srt")
        Outputs.writeSrt(out, listOf(Segment(0, 1000, 2500, "hi", "안녕")), SubtitleMode.KOREAN)
        val bytes = out.readBytes()
        assertEquals(listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF })
        val text = String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        assertTrue(text, text.startsWith("1\r\n00:00:01,000 --> 00:00:02,500\r\n안녕\r\n"))
    }
}
