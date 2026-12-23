package com.subtitlemaker.desktop.player

import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 진짜 ffmpeg로 미리보기를 돌려 본다. 소리 장치가 없는 곳에서는 시계로 재생 위치를 잰다. */
class PreviewPlayerTest {
    private val tools = Ffmpeg.locate(File("."), System.getenv("PATH") ?: "")
    private val dir: File = Files.createTempDirectory("player 한글").toFile()

    private fun video(): File = File(dir, "미리보기 (1).mkv").also {
        val p = ProcessBuilder(
            tools!!.ffmpeg.path, "-y", "-v", "error",
            "-f", "lavfi", "-i", "testsrc=size=640x480:rate=25:duration=6",
            "-f", "lavfi", "-i", "sine=duration=6",
            "-c:v", "mpeg4", "-c:a", "mp3", it.path,
        ).redirectErrorStream(true).start()
        val log = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { log }
    }

    private suspend fun eventually(ok: () -> Boolean) = withTimeout(10_000) { while (!ok()) delay(20) }

    @Test
    fun seek_showsAFrame_ofThePreviewSize() = runBlocking {
        assumeTrue(tools != null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = PreviewPlayer(tools!!, video(), scope)
        player.open()
        eventually { player.frame.value != null }
        assertEquals(6000.0, player.durationMs.value.toDouble(), 200.0)
        player.seek(3000)
        eventually { player.position.value == 3000L && player.frame.value != null }
        val f = player.frame.value!!
        assertEquals(PreviewPlayer.PREVIEW_WIDTH, f.width)
        assertEquals(PreviewPlayer.PREVIEW_WIDTH * 3 / 4, f.height)
        player.close()
        scope.cancel()
    }

    @Test
    fun play_movesForward_andPauseStops() = runBlocking {
        assumeTrue(tools != null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = PreviewPlayer(tools!!, video(), scope)
        player.open()
        player.seek(1000)
        player.play()
        eventually { player.position.value >= 2000 }
        assertTrue(player.playing.value)
        assertNotNull(player.frame.value)
        player.pause()
        val stoppedAt = player.position.value
        delay(500)
        assertFalse(player.playing.value)
        assertEquals(stoppedAt, player.position.value)
        player.close()
        scope.cancel()
    }

    @Test
    fun playingToTheEnd_stopsThere() = runBlocking {
        assumeTrue(tools != null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = PreviewPlayer(tools!!, video(), scope)
        player.open()
        player.seek(5200)
        player.play()
        eventually { !player.playing.value }
        assertTrue(player.position.value >= 5500)
        player.close()
        scope.cancel()
    }
}
