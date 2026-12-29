package com.subtitlemaker.desktop.ffmpeg

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FfmpegTest {
    @Test
    fun progressLine_givesMilliseconds() {
        assertEquals(12_345L, FfmpegProgress.outTimeMs("out_time_us=12345678"))
        assertNull(FfmpegProgress.outTimeMs("out_time_us=N/A"))
        assertNull(FfmpegProgress.outTimeMs("frame=12"))
    }

    @Test
    fun locate_prefersBundledFolder_thenPath() {
        val app = Files.createTempDirectory("app").toFile()
        val bundled = File(app, "ffmpeg").apply { mkdirs() }
        val exe = if (Ffmpeg.isWindows) ".exe" else ""
        File(bundled, "ffmpeg$exe").writeText("")
        File(bundled, "ffprobe$exe").writeText("")
        assertEquals(bundled, Ffmpeg.locate(app, path = "")?.ffmpeg?.parentFile)

        val onPath = Files.createTempDirectory("bin").toFile()
        File(onPath, "ffmpeg$exe").writeText("")
        File(onPath, "ffprobe$exe").writeText("")
        val empty = Files.createTempDirectory("none").toFile()
        assertEquals(onPath, Ffmpeg.locate(empty, path = onPath.path)?.ffmpeg?.parentFile)
        assertNull(Ffmpeg.locate(empty, path = ""))
    }

    @Test
    fun tail_keepsLastLines() {
        val t = StderrTail(3)
        (1..5).forEach { t.add("줄 $it") }
        assertEquals("줄 3\n줄 4\n줄 5", t.text())
    }
}
