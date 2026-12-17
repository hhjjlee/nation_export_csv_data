package com.subtitlemaker.desktop.store

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonJobStoreTest {
    private val dir: File = Files.createTempDirectory("jobs").toFile()

    @Test
    fun createdJob_survivesReopening() = runTest {
        val a = JsonJobStore(dir)
        val id = a.create("영상 (1).mp4", "C:\\동영상\\영상 (1).mp4")
        a.update(id) { it.copy(stage = Stage.FAILED, errorKind = ErrorKind.NETWORK, errorMessage = "끊김", progress = 0.5f) }

        val job = JsonJobStore(dir).get(id)!!
        assertEquals("영상 (1).mp4", job.displayName)
        assertEquals("C:\\동영상\\영상 (1).mp4", job.sourceUri)
        assertEquals(Stage.FAILED, job.stage)
        assertEquals(ErrorKind.NETWORK, job.errorKind)
        assertEquals("끊김", job.errorMessage)
        assertEquals(0.5f, job.progress)
    }

    @Test
    fun ids_keepIncreasing_afterReopen() = runTest {
        val first = JsonJobStore(dir).create("a", "a")
        val second = JsonJobStore(dir).create("b", "b")
        assertTrue(second > first)
    }

    @Test
    fun deletingTheNewestJob_thenCreating_doesNotReuseTheId() = runTest {
        val s = JsonJobStore(dir)
        val a = s.create("a", "a")
        val b = s.create("b", "b")
        s.delete(b)
        val c = s.create("c", "c")
        // b를 지웠다고 c가 b와 같은 번호를 받으면, 그 번호로 만든 "자막 입힌 동영상"이 엉뚱한 작업에 붙을 수 있다.
        assertTrue("새 번호는 지운 번호를 다시 쓰지 않는다", c > b)
        assertTrue(b > a)
    }

    @Test
    fun appendChunk_addsSegmentsAndCountsChunks() = runTest {
        val s = JsonJobStore(dir)
        val id = s.create("a", "a")
        s.appendChunk(id, listOf(Segment(0, 0, 1000, "hello")), 1, "en")
        s.appendChunk(id, listOf(Segment(1, 1000, 2000, "world")), 2, "en")
        s.setKorean(id, mapOf(0 to "안녕"))

        val again = JsonJobStore(dir)
        assertEquals(listOf("hello", "world"), again.segments(id).map { it.source })
        assertEquals("안녕", again.segments(id)[0].korean)
        assertEquals(2, again.get(id)!!.chunksDone)
        assertEquals(listOf("en", "en"), again.get(id)!!.chunkLanguages)
        assertEquals(mapOf(id to SegmentCount(2, 1)), again.observeSegmentCounts().first())
    }

    @Test
    fun replaceAndDelete() = runTest {
        val s = JsonJobStore(dir)
        val id = s.create("a", "a")
        s.appendChunk(id, listOf(Segment(0, 0, 1000, "x")), 1, null)
        s.replaceSegments(id, emptyList())
        assertEquals(emptyList<Segment>(), s.segments(id))
        s.delete(id)
        assertNull(s.get(id))
        assertNull(JsonJobStore(dir).get(id))
        assertEquals(emptyList<File>(), dir.listFiles()!!.filter { it.name.startsWith("$id.") })
    }

    @Test
    fun brokenFile_isSkipped_andOthersLoad() = runTest {
        val s = JsonJobStore(dir)
        val id = s.create("a", "a")
        File(dir, "999.job.json").writeText("{ 깨진")
        assertEquals(listOf(id), JsonJobStore(dir).observeAll().first().map { it.id })
    }

    @Test
    fun observeAll_isNewestFirst() = runTest {
        val s = JsonJobStore(dir)
        val a = s.create("a", "a")
        val b = s.create("b", "b")
        assertEquals(listOf(b, a), s.observeAll().first().map { it.id })
    }
}
