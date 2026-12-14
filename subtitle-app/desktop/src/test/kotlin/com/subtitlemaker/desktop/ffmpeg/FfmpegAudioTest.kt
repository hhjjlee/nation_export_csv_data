package com.subtitlemaker.desktop.ffmpeg

import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.pipeline.BrokenVideoException
import java.io.File
import java.nio.file.Files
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

/** 이 컴퓨터의 진짜 ffmpeg로 확인한다(없으면 건너뛴다). */
class FfmpegAudioTest {
    private val tools = Ffmpeg.locate(File("."), System.getenv("PATH") ?: "")
    private val dir: File = Files.createTempDirectory("aud 한글 (1)").toFile()

    private fun make(name: String, vararg args: String): File {
        val out = File(dir, name)
        val p = ProcessBuilder(listOf(tools!!.ffmpeg.path, "-y", "-v", "error") + args + out.path).redirectErrorStream(true).start()
        val log = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { log }
        return out
    }

    @Test
    fun extracts16kMono_fromVideoWithKoreanPath() = runBlocking {
        assumeTrue(tools != null)
        val video = make(
            "소리 있는 영상 (1).mkv",
            "-f", "lavfi", "-i", "testsrc=size=160x120:rate=10:duration=3",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=3",
            "-c:v", "mpeg4", "-c:a", "mp3", "-ac", "2",
        )
        val out = File(dir, "pcm/1.pcm")
        var last = 0f
        val pcm = FfmpegAudio(tools!!).extract(video, out) { last = it }
        assertEquals(3.0, pcm.sampleCount / 16000.0, 0.1)
        assertTrue(PcmCache.isValid(out))
        assertEquals(1f, last)
        assertTrue(pcm.read(16000, 1600).any { it != 0.toShort() })
    }

    @Test
    fun videoWithoutSound_saysNoAudio() = runBlocking {
        assumeTrue(tools != null)
        val video = make("무음.mp4", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=10:duration=1", "-c:v", "mpeg4")
        try {
            FfmpegAudio(tools!!).extract(video, File(dir, "2.pcm")) {}
            fail()
        } catch (e: NoAudioTrackException) {
            assertTrue(e.message!!, e.message!!.contains("소리 트랙이 없어요"))
        }
    }

    @Test
    fun garbageFile_isBrokenVideo() = runBlocking {
        assumeTrue(tools != null)
        val junk = File(dir, "깨진.mp4").apply { writeBytes(ByteArray(4096) { (it * 31).toByte() }) }
        try {
            FfmpegAudio(tools!!).extract(junk, File(dir, "3.pcm")) {}
            fail()
        } catch (e: BrokenVideoException) {
            assertTrue(e.message!!, e.message!!.contains("열 수 없어요"))
        }
    }

    @Test
    fun cancel_stopsFfmpeg_andLeavesNoPcm() = runBlocking(Dispatchers.Default) {
        assumeTrue(tools != null)
        val video = make("긴 영상.mkv", "-f", "lavfi", "-i", "anoisesrc=d=1200:r=44100", "-c:a", "flac")
        val out = File(dir, "4.pcm")
        val job = async { FfmpegAudio(tools!!).extract(video, out) {} }
        delay(300)
        job.cancel()
        try {
            job.await()
            fail("끝까지 꺼내면 안 된다")
        } catch (_: CancellationException) {
        }
        assertFalse(PcmCache.isValid(out))
        assertFalse(File(out.path + ".part").exists())
    }
}
