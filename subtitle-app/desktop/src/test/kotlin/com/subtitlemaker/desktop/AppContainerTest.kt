package com.subtitlemaker.desktop

import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.desktop.ffmpeg.ChildProcesses
import com.subtitlemaker.desktop.ffmpeg.FfmpegTools
import com.subtitlemaker.desktop.store.JsonJobStore
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AppContainerTest {
    private val root: File = Files.createTempDirectory("container").toFile()
    private val app = AppContainer(AppDirs(File(root, "data")), findTools = { null })

    @After
    fun tearDown() = app.scope.cancel()

    @Test
    fun droppedFolder_addsTheVideosInIt_droppedFilesAlwaysCount() = runBlocking {
        val folder = File(root, "동영상").apply { mkdirs() }
        File(folder, "a.mp4").writeText("x")
        File(folder, "b.txt").writeText("x")
        File(folder, "c.MKV").writeText("x")
        File(folder, "안쪽").mkdirs()
        val odd = File(root, "이상한확장자.xyz").apply { writeText("x") }
        assertEquals(3, app.addFiles(listOf(folder, odd, File(root, "없는.mp4"))))
        assertEquals(setOf("a.mp4", "c.MKV", "이상한확장자.xyz"), app.store.observeAll().first().map { it.displayName }.toSet())
    }

    @Test
    fun finishedJob_savesSrtNextToTheVideo_andQueuesBurnInWhenAsked() = runBlocking {
        val video = File(root, "영상 (1).mp4").apply { writeText("x") }
        app.settings.update { it.copy(autoBurnIn = true, defaultMode = SubtitleMode.DUAL) }
        val id = app.store.create(video.name, video.path)
        app.store.replaceSegments(id, listOf(Segment(0, 0, 1000, "hi", "안녕")))
        app.store.update(id) { it.copy(stage = Stage.DONE) }
        app.onFinished(id)
        assertTrue(File(root, "영상 (1).dual.srt").isFile)
        assertEquals(listOf(id), app.burn.queue.requests.value.map { it.jobId })
    }

    @Test
    fun failedJob_savesNothing() = runBlocking {
        val video = File(root, "b.mp4").apply { writeText("x") }
        app.settings.update { it.copy(autoBurnIn = true) }
        val id = app.store.create(video.name, video.path)
        app.store.update(id) { it.copy(stage = Stage.FAILED) }
        app.onFinished(id)
        assertFalse(File(root, "b.ko.srt").exists())
        assertEquals(emptyList<Long>(), app.burn.queue.requests.value.map { it.jobId })
    }

    @Test
    fun delete_removesTheJobAndItsFiles() = runBlocking {
        val id = app.store.create("a.mp4", "a.mp4")
        app.dirs.syncFiles.saveEnvelope(id, com.subtitlemaker.app.sync.SpeechEnvelope.fromBytes(ByteArray(10)))
        app.delete(id)
        assertEquals(null, app.store.get(id))
        assertEquals(null, app.dirs.syncFiles.envelope(id))
    }

    /** 실행하면 [body]를 하는 가짜 프로그램(Linux에서만). */
    private fun script(name: String, body: String): File = File(root, "bin/$name").apply {
        parentFile.mkdirs()
        writeText("#!/bin/sh\n$body\n")
        setExecutable(true)
    }

    @Test
    fun shutdown_endsFfmpeg_andLeavesTheJobWaitingForNextTime() = runBlocking {
        assumeTrue(File("/bin/sh").canExecute())
        val started = File(root, "started")
        // 길이 100초짜리 소리가 있다고 답하는 ffprobe와, 시작했다고 표시한 뒤 한참 도는 ffmpeg.
        val probe = script("ffprobe", """echo '{"streams":[{"codec_type":"audio"}],"format":{"duration":"100"}}'""")
        val ffmpeg = script("ffmpeg", "touch '${started.path}'\nexec sleep 120")
        val dirs = AppDirs(File(root, "data2"))
        val busy = AppContainer(dirs, findTools = { FfmpegTools(ffmpeg, probe) })
        assertFalse(busy.isWorking())
        busy.start()
        busy.addFiles(listOf(File(root, "long.mp4").apply { writeText("x") }))
        withTimeout(10_000) { while (!started.exists()) delay(20) }
        assertTrue(busy.isWorking())
        assertEquals(1, ChildProcesses.liveCount())

        busy.shutdown()

        assertEquals(0, ChildProcesses.liveCount())
        assertFalse(busy.isWorking())
        // 디스크에도 '대기 중'으로 남아야 다음에 켰을 때 이어서 한다.
        assertEquals(listOf(Stage.QUEUED), JsonJobStore(dirs.jobs).observeAll().first().map { it.stage })
    }
}
