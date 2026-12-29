package com.subtitlemaker.app.export

import com.subtitlemaker.app.edit.CropRatio
import com.subtitlemaker.app.edit.VideoEdit
import com.subtitlemaker.app.model.SubtitleMode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 자막 입힌 동영상 만들기 대기열: 맡긴 순서대로 하나씩, 앱이 꺼졌다 켜져도 남아 있다. */
class BurnInQueueTest {
    private val file = File(Files.createTempDirectory("burnin").toFile(), "queue.txt").also { it.parentFile!!.deleteOnExit() }

    @Test fun add_keepsOrder_andIgnoresSameJobTwice() = runTest {
        val q = BurnInQueue(file)
        assertTrue(q.add(1, SubtitleMode.KOREAN))
        assertTrue(q.add(2, SubtitleMode.DUAL))
        assertFalse(q.add(1, SubtitleMode.SOURCE))
        assertEquals(listOf(BurnInRequest(1, SubtitleMode.KOREAN), BurnInRequest(2, SubtitleMode.DUAL)), q.requests.value)
        assertEquals(BurnInRequest(1, SubtitleMode.KOREAN), q.peek())
    }

    @Test fun remove_dropsOnlyThatJob() = runTest {
        val q = BurnInQueue(file)
        q.add(1, SubtitleMode.KOREAN)
        q.add(2, SubtitleMode.DUAL)
        q.remove(1)
        assertEquals(listOf(BurnInRequest(2, SubtitleMode.DUAL)), q.requests.value)
        q.remove(2)
        assertNull(q.peek())
    }

    @Test fun survivesRestart() = runTest {
        BurnInQueue(file).apply {
            add(7, SubtitleMode.SOURCE)
            add(3, SubtitleMode.KOREAN)
        }
        assertEquals(listOf(BurnInRequest(7, SubtitleMode.SOURCE), BurnInRequest(3, SubtitleMode.KOREAN)), BurnInQueue(file).requests.value)
    }

    @Test fun brokenLines_areSkipped() {
        file.writeText("5 KOREAN\nnot a line\n6 NOPE\n\n8 DUAL\n")
        assertEquals(listOf(BurnInRequest(5, SubtitleMode.KOREAN), BurnInRequest(8, SubtitleMode.DUAL)), BurnInQueue(file).requests.value)
    }

    @Test fun unwritableFile_stillUpdatesQueueInMemory() = runTest {
        // 저장 공간이 꽉 차는 등으로 파일에 못 써도, 끝난(또는 실패한) 동영상은 대기열에서 빠져야 다음으로 넘어간다.
        val notADirectory = File.createTempFile("burnin", ".blocker").also { it.deleteOnExit() }
        val q = BurnInQueue(File(notADirectory, "queue.txt"))
        assertTrue(q.add(1, SubtitleMode.KOREAN))
        assertEquals(listOf(BurnInRequest(1, SubtitleMode.KOREAN)), q.requests.value)
        q.remove(1)
        assertNull(q.peek())
    }

    @Test fun ahead_countsRequestsBeforeJob() = runTest {
        val q = BurnInQueue(file)
        q.add(1, SubtitleMode.KOREAN)
        q.add(2, SubtitleMode.KOREAN)
        assertEquals(0, q.ahead(1))
        assertEquals(1, q.ahead(2))
        assertNull(q.ahead(3))
    }

    @Test fun stateOf_running_waiting_orNotQueued() {
        val reqs = listOf(BurnInRequest(1, SubtitleMode.KOREAN), BurnInRequest(2, SubtitleMode.KOREAN), BurnInRequest(3, SubtitleMode.DUAL))
        assertEquals(BurnInState(running = true, progress = 0.4f, ahead = 0), BurnInQueue.stateOf(1, reqs, 1L to 0.4f))
        assertEquals(BurnInState(running = false, progress = 0f, ahead = 2), BurnInQueue.stateOf(3, reqs, 1L to 0.4f))
        assertEquals(BurnInState(running = false, progress = 0f, ahead = 0), BurnInQueue.stateOf(1, reqs, null))
        assertNull(BurnInQueue.stateOf(9, reqs, 1L to 0.4f))
    }

    @Test fun stateText() {
        assertEquals("자막 입힌 동영상 만드는 중 · 40%", BurnInState(running = true, progress = 0.4f, ahead = 0).text())
        assertEquals("자막 입힌 동영상: 곧 시작해요", BurnInState(running = false, progress = 0f, ahead = 0).text())
        assertEquals("자막 입힌 동영상: 앞의 2개를 만든 뒤 시작해요", BurnInState(running = false, progress = 0f, ahead = 2).text())
    }

    @Test fun editRequest_isSavedWithItsSettings_andRestored() = runTest {
        val edit = VideoEdit(startMs = 1_000, endMs = 9_000, crop = CropRatio.WIDE, speed = 1.5f, mute = true, subtitles = false)
        BurnInQueue(file).apply {
            add(4, SubtitleMode.KOREAN)
            assertTrue(add(5, SubtitleMode.DUAL, edit))
        }
        assertEquals(
            listOf(BurnInRequest(4, SubtitleMode.KOREAN), BurnInRequest(5, SubtitleMode.DUAL, edit)),
            BurnInQueue(file).requests.value,
        )
    }

    @Test fun oldQueueFile_withoutEditColumn_stillLoads() {
        file.writeText("5 KOREAN\n8 DUAL edit:s=2000;t=1\n9 SOURCE edit:\n")
        assertEquals(
            listOf(
                BurnInRequest(5, SubtitleMode.KOREAN),
                BurnInRequest(8, SubtitleMode.DUAL, VideoEdit(startMs = 2_000)),
                BurnInRequest(9, SubtitleMode.SOURCE, VideoEdit()),
            ),
            BurnInQueue(file).requests.value,
        )
    }

    @Test fun stateOf_marksEditRequests() {
        val reqs = listOf(BurnInRequest(1, SubtitleMode.KOREAN, VideoEdit()), BurnInRequest(2, SubtitleMode.KOREAN))
        assertEquals(BurnInState(running = true, progress = 0.4f, ahead = 0, edit = true), BurnInQueue.stateOf(1, reqs, 1L to 0.4f))
        assertEquals(BurnInState(running = false, progress = 0f, ahead = 1), BurnInQueue.stateOf(2, reqs, 1L to 0.4f))
    }

    @Test fun stateText_forEdits() {
        assertEquals("편집한 동영상 만드는 중 · 40%", BurnInState(running = true, progress = 0.4f, ahead = 0, edit = true).text())
        assertEquals("편집한 동영상: 곧 시작해요", BurnInState(running = false, progress = 0f, ahead = 0, edit = true).text())
        assertEquals("편집한 동영상: 앞의 2개를 만든 뒤 시작해요", BurnInState(running = false, progress = 0f, ahead = 2, edit = true).text())
    }
}
