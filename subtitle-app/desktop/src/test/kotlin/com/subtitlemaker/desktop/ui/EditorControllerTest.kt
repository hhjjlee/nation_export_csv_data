package com.subtitlemaker.desktop.ui

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.sync.AnchorScope
import com.subtitlemaker.app.sync.SpeechEnvelope
import com.subtitlemaker.app.sync.SyncFiles
import com.subtitlemaker.desktop.store.JsonJobStore
import java.io.File
import java.io.FileNotFoundException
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
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorControllerTest {
    private val dir: File = Files.createTempDirectory("editor").toFile()
    private val store = JsonJobStore(File(dir, "jobs"))
    private val sync = SyncFiles(File(dir, "sync"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun eventually(ok: suspend () -> Boolean) = withTimeout(5000) { while (!ok()) delay(10) }

    private suspend fun setUp(): Long {
        val id = store.create("a.mp4", "a.mp4")
        store.replaceSegments(id, listOf(Segment(0, 1000, 2000, "a", "가"), Segment(1, 3000, 4000, "b", "나")))
        return id
    }

    @Test
    fun shift_movesEverything_andUndoBringsItBack() = runBlocking {
        val id = setUp()
        val c = EditorController(id, store, sync, scope) { error("쓰지 않음") }
        assertFalse(c.canUndo.value)
        c.shift(500)
        eventually { c.canUndo.value }
        assertEquals(listOf(1500L, 3500L), store.segments(id).map { it.startMs })
        c.undo()
        eventually { store.segments(id).first().startMs == 1000L }
        assertEquals("싱크를 맞추기 전 시간으로 되돌렸어요.", c.message.value)
        scope.cancel()
    }

    @Test
    fun anchor_andTextEdit() = runBlocking {
        val id = setUp()
        val c = EditorController(id, store, sync, scope) { error("쓰지 않음") }
        c.anchor(1, 3500, AnchorScope.ONLY_THIS)
        eventually { store.segments(id)[1].startMs == 3500L }
        assertEquals(1000L, store.segments(id)[0].startMs)
        c.updateText(0, "a2", "가2")
        eventually { store.segments(id)[0].korean == "가2" }
        assertEquals("a2", store.segments(id)[0].source)
        c.delete(0)
        eventually { store.segments(id).size == 1 }
        scope.cancel()
    }

    @Test
    fun autoSync_withNoVideo_explainsWhatToDoInstead() = runBlocking {
        val id = setUp()
        val c = EditorController(id, store, sync, scope) { throw FileNotFoundException("없음") }
        c.autoSync()
        eventually { c.message.value != null && c.syncProgress.value == null }
        assertTrue(c.message.value!!, c.message.value!!.contains("직접 맞춰"))
        scope.cancel()
    }

    @Test
    fun autoSync_usesTheSavedEnvelope_whenThere() = runBlocking {
        val id = setUp()
        sync.saveEnvelope(id, SpeechEnvelope.fromBytes(ByteArray(200)))
        var extracted = false
        val c = EditorController(id, store, sync, scope) { extracted = true; error("다시 꺼내면 안 됨") }
        c.autoSync()
        eventually { c.message.value != null && c.syncProgress.value == null }
        assertFalse(extracted)
        scope.cancel()
    }
}
