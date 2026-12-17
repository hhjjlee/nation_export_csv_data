package com.subtitlemaker.desktop.pipeline

import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.audio.PcmFile
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.pipeline.MissingKeyException
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.desktop.AppDirs
import com.subtitlemaker.desktop.settings.AesSecretBox
import com.subtitlemaker.desktop.settings.DesktopSettings
import com.subtitlemaker.desktop.store.JsonJobStore
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DesktopPipelineEnvTest {
    private val dirs = AppDirs(Files.createTempDirectory("app").toFile())
    private val settings = DesktopSettings(dirs.settingsFile, AesSecretBox(File(dirs.root, "key.bin")))
    private val store = JsonJobStore(dirs.jobs)
    private val env = DesktopPipelineEnv(dirs, settings) { null }

    @Test
    fun originalIsUsedInPlace_notCopied() = runTest {
        val video = File(dirs.root, "영상 1.mp4").apply { writeText("x") }
        val id = store.create(video.name, video.path)
        assertEquals(video.absolutePath, env.ensureVideoCopied(store.get(id)!!) {})
    }

    @Test
    fun missingOriginal_saysWhere() = runTest {
        val id = store.create("없는.mp4", File(dirs.root, "없는.mp4").path)
        try {
            env.ensureVideoCopied(store.get(id)!!) {}
            fail()
        } catch (e: FileNotFoundException) {
            assertTrue(e.message!!, e.message!!.contains("없는.mp4"))
        }
    }

    @Test
    fun validPcm_isReused_withoutFfmpeg() = runTest {
        val id = store.create("a.mp4", "a.mp4")
        val pcm = dirs.pcmFile(id).apply { parentFile.mkdirs() }
        PcmFile.writer(pcm).use { it.write(ShortArray(16000) { 100 }) }
        PcmCache.markComplete(pcm)
        assertEquals(16000L, env.ensurePcm(store.get(id)!!) {}.sampleCount)
    }

    @Test
    fun deletePcm_keepsTheSpeechEnvelopeForSync() = runTest {
        val id = store.create("a.mp4", "a.mp4")
        val pcm = dirs.pcmFile(id).apply { parentFile.mkdirs() }
        PcmFile.writer(pcm).use { it.write(ShortArray(16000 * 3) { if (it % 2 == 0) 3000 else -3000 }) }
        PcmCache.markComplete(pcm)
        env.deletePcm(store.get(id)!!)
        assertFalse(pcm.exists())
        assertNotNull(dirs.syncFiles.envelope(id))
    }

    @Test
    fun missingKey_isReported() = runTest {
        settings.update { it.copy(translator = TranslatorId.CLAUDE) }
        try {
            env.translator(settings.current())
            fail()
        } catch (e: MissingKeyException) {
            assertEquals(ApiKeyType.CLAUDE, e.type)
        }
    }

    @Test
    fun noFfmpeg_givesAClearMessage() = runTest {
        val video = File(dirs.root, "b.mp4").apply { writeText("x") }
        val id = store.create(video.name, video.path)
        store.update(id) { it.copy(videoPath = video.path) }
        try {
            env.ensurePcm(store.get(id)!!) {}
            fail()
        } catch (e: FfmpegMissingException) {
            assertTrue(e.message!!, e.message!!.contains("ffmpeg"))
        }
    }
}
