package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.InMemoryJobStore
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JobRestartTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store = InMemoryJobStore()

    // 완료된 작업을 처음부터 다시 만들 때: 받아쓰기·번역 기록을 지우고 대기 상태로 돌린다. 동영상 사본은 있으면 그대로 쓴다.
    @Test fun restart_clearsTranscriptAndProgress_keepsVideoCopy() = runTest {
        val video = tmp.newFile("1.mp4")
        val id = store.create("v.mp4", "content://v")
        store.appendChunk(id, listOf(Segment(0, 3400, 5400, "Uh, pink honey.", "어, 핑크 허니.")), chunksDone = 1, chunkLanguage = "en")
        store.update(id) {
            it.copy(
                videoPath = video.absolutePath, durationMs = 6000, stage = Stage.DONE, progress = 1f,
                errorKind = ErrorKind.UNKNOWN, errorMessage = "x", language = "en", chunkCount = 1,
                inputTokens = 150, outputTokens = 17,
            )
        }

        JobRestart.restart(store, id)

        val j = store.get(id)!!
        assertEquals(Stage.QUEUED, j.stage)
        assertEquals(video.absolutePath, j.videoPath)
        assertEquals(0L, j.durationMs)
        assertEquals(0f, j.progress)
        assertNull(j.errorKind)
        assertNull(j.errorMessage)
        assertNull(j.language)
        assertEquals(0, j.chunkCount)
        assertEquals(0, j.chunksDone)
        assertEquals(emptyList<String>(), j.chunkLanguages)
        assertEquals(0L, j.inputTokens)
        assertEquals(0L, j.outputTokens)
        assertEquals(emptyList<Segment>(), store.segments(id))
    }

    // 동영상 사본이 정리돼 없으면 원본에서 다시 복사하게 한다.
    @Test fun restart_missingVideoCopy_isCopiedAgain() = runTest {
        val id = store.create("v.mp4", "content://v")
        store.update(id) { it.copy(videoPath = tmp.root.resolve("gone.mp4").absolutePath, stage = Stage.DONE) }
        JobRestart.restart(store, id)
        assertNull(store.get(id)!!.videoPath)
    }
}
