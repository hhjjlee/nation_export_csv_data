package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 이 컴퓨터의 진짜 ffmpeg로 자막 입힌 동영상을 만들어 본다(없으면 건너뛴다). */
class BurnInTest {
    private val tools = Ffmpeg.locate(File("."), System.getenv("PATH") ?: "")
    private val dir: File = Files.createTempDirectory("burn 한글 (1)").toFile()

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(tools!!.ffmpeg.path, "-y", "-v", "error") + args).redirectErrorStream(true).start()
        val log = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { log }
    }

    private fun video(name: String, seconds: Int, size: String = "320x240"): File = File(dir, name).also {
        ffmpeg(
            "-f", "lavfi", "-i", "color=c=0x204060:size=$size:rate=25:duration=$seconds",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=$seconds",
            "-c:v", "mpeg4", "-c:a", "mp3", it.path,
        )
    }

    /** [file]의 [sec]초 화면에서 아래쪽 절반의 흰 점 수. */
    private fun whiteBelow(file: File, sec: Double): Int {
        val png = File(dir, "frame-$sec.png")
        ffmpeg("-ss", sec.toString(), "-i", file.path, "-frames:v", "1", png.path)
        val img = ImageIO.read(png)
        var n = 0
        for (y in img.height / 2 until img.height) for (x in 0 until img.width) if (img.getRGB(x, y) and 0xFFFFFF > 0xF0F0F0) n++
        return n
    }

    @Test
    fun burnsKoreanSubtitles_atTheRightTimes() = runBlocking {
        assumeTrue(tools != null)
        val src = video("원본 영상 (1).avi", 4)
        val out = File(dir, "결과 폴더/원본 영상 (1).sub.mp4")
        var last = 0f
        BurnIn(tools!!, File(dir, "work")).make(
            src,
            listOf(Segment(0, 1000, 2000, "hello", "안녕하세요"), Segment(1, 2600, 3400, "bye", "잘 가요")),
            SubtitleMode.KOREAN,
            out,
        ) { last = it }
        assertTrue(out.isFile)
        assertEquals(1f, last)
        assertEquals(0, whiteBelow(out, 0.5))
        assertTrue(whiteBelow(out, 1.5) > 30)
        assertEquals(0, whiteBelow(out, 2.3))
        assertTrue(whiteBelow(out, 3.0) > 30)
        assertEquals(0, whiteBelow(out, 3.7))
        val info = tools.probe(out).first!!
        assertEquals(1, info.audioStreams)
        assertEquals(4000.0, info.durationMs!!.toDouble(), 150.0)
        assertFalse(File(dir, "work").listFiles().orEmpty().any())
    }

    @Test
    fun oddFrameSize_andSubtitlesPastTheEnd_stillFinish() = runBlocking {
        assumeTrue(tools != null)
        val src = video("홀수.mkv", 2, size = "321x241")
        val out = File(dir, "홀수.sub.mp4")
        BurnIn(tools!!, File(dir, "work")).make(src, listOf(Segment(0, 500, 9000, "끝까지 가는 자막")), SubtitleMode.SOURCE, out) {}
        assertEquals(2000.0, tools.probe(out).first!!.durationMs!!.toDouble(), 150.0)
        assertTrue(whiteBelow(out, 1.5) > 30)
    }

    @Test
    fun cancel_leavesNoHalfFile() = runBlocking(Dispatchers.Default) {
        assumeTrue(tools != null)
        val src = video("긴 영상.mkv", 120, size = "1280x720")
        val out = File(dir, "긴 영상.sub.mp4")
        val job = async { BurnIn(tools!!, File(dir, "work")).make(src, listOf(Segment(0, 0, 100_000, "x")), SubtitleMode.SOURCE, out) {} }
        delay(1500)
        job.cancel()
        try {
            job.await()
            fail("끝까지 만들면 안 된다")
        } catch (_: CancellationException) {
        }
        assertFalse(out.exists())
        assertFalse(dir.listFiles()!!.any { it.name.contains(".part") })
    }
}
