package com.subtitlemaker.desktop

import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
}
