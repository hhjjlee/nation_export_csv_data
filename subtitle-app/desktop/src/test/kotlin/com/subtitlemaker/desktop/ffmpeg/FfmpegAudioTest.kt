package com.subtitlemaker.desktop.ffmpeg

import com.subtitlemaker.app.audio.AudioReport
import com.subtitlemaker.app.audio.NoAudioTrackException
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.pipeline.BrokenVideoException
import com.subtitlemaker.app.pipeline.InsufficientStorageException
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        val pcm = FfmpegAudio(tools!!).extract(video, out, onProgress = { last = it })
        assertEquals(3.0, pcm.sampleCount / 16000.0, 0.1)
        assertTrue(PcmCache.isValid(out))
        assertEquals(1f, last)
        assertTrue(pcm.read(16000, 1600).any { it != 0.toShort() })
    }

    @Test
    fun shortAudio_isReported_soTheUserCanBeWarned() = runBlocking {
        assumeTrue(tools != null)
        // 영상 10초인데 소리는 2초만 있는 파일: 받아쓰기는 앞 2초만 되므로 "소리가 영상보다 짧다"고 알려야 한다.
        val video = make(
            "짧은 소리 (1).mkv",
            "-f", "lavfi", "-i", "testsrc=size=160x120:rate=10:duration=10",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=2",
            "-map", "0:v", "-map", "1:a", "-c:v", "mpeg4", "-c:a", "mp3", "-ac", "2",
        )
        var report: AudioReport? = null
        val pcm = FfmpegAudio(tools!!).extract(video, File(dir, "short.pcm"), {}) { report = it }
        assertEquals(2.0, pcm.sampleCount / 16000.0, 0.3)
        assertNotNull("보고서가 있어야 한다", report)
        assertEquals(2000.0, report!!.audioMs.toDouble(), 400.0)
        assertEquals(10000.0, report!!.videoMs!!.toDouble(), 400.0)
        assertTrue("영상보다 많이 짧으면 short여야 한다", report!!.short)
    }

    @Test
    fun fullAudio_reportsNotShort() = runBlocking {
        assumeTrue(tools != null)
        val video = make(
            "정상 (1).mkv",
            "-f", "lavfi", "-i", "testsrc=size=160x120:rate=10:duration=3",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=3",
            "-c:v", "mpeg4", "-c:a", "mp3", "-ac", "2",
        )
        var report: AudioReport? = null
        FfmpegAudio(tools!!).extract(video, File(dir, "full.pcm"), {}) { report = it }
        assertNotNull(report)
        assertFalse("끝까지 꺼냈으면 short가 아니다", report!!.short)
    }

    @Test
    fun diskFull_isReportedAsStorage_notAsNoAudio() = runBlocking {
        assumeTrue(File("/bin/sh").canExecute())
        // ffmpeg가 "No space left on device"로 끝나는 상황(가짜). 소리 없음이 아니라 저장 공간 부족으로 알려야 한다.
        val probe = script("ffprobe", """echo '{"streams":[{"codec_type":"audio"}],"format":{"duration":"100"}}'""")
        val ffmpeg = script("ffmpeg", "echo 'av_interleaved_write_frame(): No space left on device' 1>&2\nexit 1")
        val fake = FfmpegTools(ffmpeg, probe)
        val video = File(dir, "big.mkv").apply { writeText("x") }
        try {
            FfmpegAudio(fake).extract(video, File(dir, "ds.pcm"), onProgress = {})
            fail("예외가 나야 한다")
        } catch (e: InsufficientStorageException) {
            assertTrue(e.message!!.contains("저장 공간"))
        }
    }

    private fun script(name: String, body: String): File = File(dir, "bin/$name").apply {
        parentFile.mkdirs()
        writeText("#!/bin/sh\n$body\n")
        setExecutable(true)
    }

    @Test
    fun videoWithoutSound_saysNoAudio() = runBlocking {
        assumeTrue(tools != null)
        val video = make("무음.mp4", "-f", "lavfi", "-i", "testsrc=size=160x120:rate=10:duration=1", "-c:v", "mpeg4")
        try {
            FfmpegAudio(tools!!).extract(video, File(dir, "2.pcm"), onProgress = {})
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
            FfmpegAudio(tools!!).extract(junk, File(dir, "3.pcm"), onProgress = {})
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
        val job = async { FfmpegAudio(tools!!).extract(video, out, onProgress = {}) }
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
